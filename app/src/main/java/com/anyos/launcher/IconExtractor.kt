package com.anyos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.util.LruCache
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater
import java.util.zip.ZipInputStream
import kotlin.math.abs

/**
 * Multi-format game icon, hero background, and title metadata extractor.
 * Supports:
 *  - iOS .ipa archives & .app bundles (including Apple CgBI PNG un-swizzling)
 *  - PS4 / PS5 sce_sys/icon0.png, pic1.png, param.sfo, param.json, and .pkg embedded PNGs
 *  - Switch .nro ASET JPEG icons and extracted control icons
 *  - Windows PC .exe PE32/PE32+ RT_ICON resources (PNG and 32/24-bit DIB)
 *  - Xbox 360 STFS (CON /LIVE/PIRS) embedded PNG thumbnails
 *  - Memory LruCache + persistent disk cache in filesDir/icons/
 */
object IconExtractor {

    data class ExtractedMeta(
        val title: String? = null,
        val titleId: String? = null,
        val iconUri: String? = null,
        val heroUri: String? = null
    )

    private val memoryCache = object : LruCache<String, Bitmap>(24 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    fun clearCacheFor(uriOrKey: String) {
        memoryCache.remove(uriOrKey)
    }

    fun loadCachedOrDecode(context: Context, uriString: String?, maxDimPx: Int = 512): Bitmap? {
        if (uriString.isNullOrBlank()) return null
        val cacheKey = "$uriString@$maxDimPx"
        memoryCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val bytes = runCatching {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file" && uri.path != null) {
                File(uri.path!!).takeIf { it.isFile }?.readBytes()
            } else {
                context.contentResolver.openInputStream(uri)?.use { it.readBytesLimit(12 * 1024 * 1024) }
            }
        }.getOrNull() ?: return null

        val decoded = decodeBitmapSmart(bytes, maxDimPx) ?: return null
        memoryCache.put(cacheKey, decoded)
        return decoded
    }

    /** Generates a rich console-styled fallback tile when a dump has no embedded/sidecar art. */
    fun buildFallbackArtwork(game: Game, platform: Platform, sizePx: Int = 384): Bitmap {
        val cacheKey = "fallback:${game.id}:${platform.id}:${game.title}:$sizePx"
        memoryCache.get(cacheKey)?.let { if (!it.isRecycled) return it }

        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val f = sizePx.toFloat()

        // Deep gradient base
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, f, f,
                intArrayOf(
                    blendColor(platform.glowColor, 0xFF070B16.toInt(), 0.35f),
                    0xFF090F1E.toInt(),
                    blendColor(platform.accent, 0xFF050811.toInt(), 0.72f)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, f, f, bgPaint)

        // Radial glow orb
        val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                f * 0.78f, f * 0.22f, f * 0.7f,
                withAlpha(platform.accent, 115),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, f, f, orbPaint)

        // Subtle concentric disc rings
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = f * 0.008f
            color = withAlpha(Color.WHITE, 22)
        }
        canvas.drawCircle(f * 0.5f, f * 0.46f, f * 0.30f, ringPaint)
        canvas.drawCircle(f * 0.5f, f * 0.46f, f * 0.19f, ringPaint)

        // Platform badge pill top-left
        val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(platform.accent, 215)
        }
        val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = f * 0.085f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val badge = platform.shortBadge
        val bw = badgeTextPaint.measureText(badge)
        val padX = f * 0.055f
        val padY = f * 0.032f
        val rect = RectF(f * 0.08f, f * 0.08f, f * 0.08f + bw + padX * 2, f * 0.08f + f * 0.11f + padY)
        canvas.drawRoundRect(rect, rect.height() / 2f, rect.height() / 2f, pillPaint)
        canvas.drawText(
            badge,
            rect.left + padX,
            rect.centerY() - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f,
            badgeTextPaint
        )

        // Clean monogram in center
        val initials = game.title
            .split(" ")
            .filter { it.isNotBlank() && it[0].isLetterOrDigit() }
            .take(2)
            .joinToString("") { it.take(1).uppercase() }
            .ifEmpty { platform.shortBadge.take(2) }

        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = f * 0.27f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setShadowLayer(f * 0.04f, 0f, f * 0.015f, withAlpha(Color.BLACK, 140))
        }
        canvas.drawText(
            initials,
            f * 0.5f,
            f * 0.50f - (monoPaint.descent() + monoPaint.ascent()) / 2f,
            monoPaint
        )

        // Bottom title strip
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(Color.WHITE, 220)
            textSize = f * 0.075f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val clippedTitle = if (game.title.length > 20) game.title.take(19).trim() + "…" else game.title
        canvas.drawText(clippedTitle, f * 0.5f, f * 0.87f, subPaint)

        memoryCache.put(cacheKey, bmp)
        return bmp
    }

    /** Copies a user-picked image URI into AnyOS's persistent icon/hero cache. */
    fun saveCustomImage(context: Context, gameId: String, sourceUri: Uri, kind: String = "icon"): String? {
        val bytes = runCatching {
            context.contentResolver.openInputStream(sourceUri)?.use { it.readBytesLimit(16 * 1024 * 1024) }
        }.getOrNull() ?: return null
        val maxDim = if (kind == "hero") 1920 else 512
        val bmp = decodeBitmapSmart(bytes, maxDim) ?: return null
        return saveCachedPng(context, "${gameId}_$kind", bmp)
    }

    /** Extracts embedded icon & title metadata from a single ROM/package file. */
    fun extractFromGameFile(
        context: Context,
        gameId: String,
        platformId: String,
        ext: String,
        uri: Uri,
        realFile: File?
    ): ExtractedMeta {
        return runCatching {
            when {
                ext == "ipa" -> extractFromIpa(context, gameId, uri, realFile)
                ext == "nro" -> extractFromNro(context, gameId, uri, realFile)
                ext == "exe" && realFile != null && realFile.isFile -> extractFromPeExe(context, gameId, realFile)
                ext == "exe" -> {
                    // Copy first 4 MB or temp-inspect if via SAF
                    val tmp = File(context.cacheDir, "pe_probe_$gameId.tmp")
                    try {
                        openStream(context, uri, realFile)?.use { input ->
                            FileOutputStream(tmp).use { out -> input.copyLimitTo(out, 12L * 1024 * 1024) }
                        }
                        if (tmp.isFile && tmp.length() > 128) extractFromPeExe(context, gameId, tmp)
                        else ExtractedMeta()
                    } finally {
                        tmp.delete()
                    }
                }
                ext == "pkg" -> extractEmbeddedPngFromBinary(context, gameId, uri, realFile, 24 * 1024 * 1024)
                platformId == "xbox" && ext in setOf("xex", "zar", "") ->
                    extractEmbeddedPngFromBinary(context, gameId, uri, realFile, 4 * 1024 * 1024)
                else -> ExtractedMeta()
            }
        }.getOrDefault(ExtractedMeta())
    }

    // --------------------------------------------------------- PS4 / PS5 metadata

    fun parseParamJsonBytes(bytes: ByteArray): Pair<String?, String?> = runCatching {
        val json = JSONObject(String(bytes, Charsets.UTF_8))
        val titleId = json.optString("titleId").takeIf { it.isNotBlank() }
        var title: String? = null
        val loc = json.optJSONObject("localizedParameters")
        if (loc != null) {
            val defLang = loc.optString("defaultLanguage", "en-US")
            title = loc.optJSONObject(defLang)?.optString("titleName")?.takeIf { it.isNotBlank() }
                ?: loc.optJSONObject("en-US")?.optString("titleName")?.takeIf { it.isNotBlank() }
                ?: loc.optJSONObject("en-GB")?.optString("titleName")?.takeIf { it.isNotBlank() }
            if (title == null) {
                val keys = loc.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val candidate = loc.optJSONObject(k)?.optString("titleName")?.takeIf { it.isNotBlank() }
                    if (candidate != null) {
                        title = candidate
                        break
                    }
                }
            }
        }
        Pair(title, titleId)
    }.getOrDefault(Pair(null, null))

    /** Parses binary PlayStation param.sfo (\x00PSF) to extract TITLE and TITLE_ID. */
    fun parseParamSfoBytes(bytes: ByteArray): Pair<String?, String?> = runCatching {
        if (bytes.size < 20) return Pair(null, null)
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.getInt(0)
        if (magic != 0x46535000) return Pair(null, null) // "\x00PSF"
        val keyTableStart = buf.getInt(8)
        val dataTableStart = buf.getInt(12)
        val count = buf.getInt(16)
        if (count !in 1..512) return Pair(null, null)

        var title: String? = null
        var titleId: String? = null
        for (i in 0 until count) {
            val entryOff = 20 + i * 16
            if (entryOff + 16 > bytes.size) break
            val keyOff = buf.getShort(entryOff).toInt() and 0xFFFF
            val fmt = buf.getShort(entryOff + 2).toInt() and 0xFFFF
            val dataLen = buf.getInt(entryOff + 4)
            val dataOff = buf.getInt(entryOff + 12)

            val kPos = keyTableStart + keyOff
            if (kPos >= bytes.size) continue
            var kEnd = kPos
            while (kEnd < bytes.size && bytes[kEnd] != 0.toByte()) kEnd++
            val key = String(bytes, kPos, kEnd - kPos, Charsets.UTF_8)

            if (fmt == 0x0204 || fmt == 0x0004) {
                val dPos = dataTableStart + dataOff
                if (dPos >= 0 && dPos < bytes.size && dataLen > 0) {
                    val maxEnd = (dPos + dataLen).coerceAtMost(bytes.size)
                    var dEnd = dPos
                    while (dEnd < maxEnd && bytes[dEnd] != 0.toByte()) dEnd++
                    val value = String(bytes, dPos, dEnd - dPos, Charsets.UTF_8).trim()
                    if (key == "TITLE" && value.isNotEmpty()) title = value
                    if (key == "TITLE_ID" && value.isNotEmpty()) titleId = value
                }
            }
        }
        Pair(title, titleId)
    }.getOrDefault(Pair(null, null))

    // --------------------------------------------------------- iOS .ipa + CgBI PNG

    private fun extractFromIpa(
        context: Context,
        gameId: String,
        uri: Uri,
        realFile: File?
    ): ExtractedMeta {
        var bestBitmap: Bitmap? = null
        var bestArea = 0
        var plistTitle: String? = null

        openStream(context, uri, realFile)?.use { rawIn ->
            ZipInputStream(rawIn).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val name = entry.name
                        val lower = name.lowercase()
                        val isRootArtwork = lower == "itunesartwork" || lower == "itunesartwork@2x"
                        val inAppRoot = lower.startsWith("payload/") &&
                            lower.indexOf(".app/") > 0 &&
                            lower.substringAfter(".app/").count { it == '/' } == 0
                        val leaf = lower.substringAfterLast('/')

                        if (inAppRoot && leaf == "info.plist") {
                            val plistBytes = zis.readBytesLimit(512 * 1024)
                            plistTitle = parsePlistDisplayName(plistBytes) ?: plistTitle
                        } else if (isRootArtwork || (inAppRoot && leaf.endsWith(".png") &&
                                (leaf.contains("icon") || leaf.startsWith("appicon")))) {
                            val imgBytes = zis.readBytesLimit(6 * 1024 * 1024)
                            val bmp = decodeBitmapSmart(imgBytes, 512)
                            if (bmp != null) {
                                val area = bmp.width * bmp.height
                                // Prefer iTunesArtwork (usually 512x512) or largest AppIcon
                                val bonus = if (isRootArtwork) 4 else 1
                                if (area * bonus > bestArea) {
                                    bestArea = area * bonus
                                    bestBitmap = bmp
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }

        val savedUri = bestBitmap?.let { saveCachedPng(context, gameId, it) }
        return ExtractedMeta(title = plistTitle, iconUri = savedUri)
    }

    fun parsePlistDisplayName(bytes: ByteArray): String? = runCatching {
        val text = String(bytes, Charsets.UTF_8)
        if (text.contains("<plist")) {
            for (key in listOf("CFBundleDisplayName", "CFBundleName")) {
                val regex = Regex("<key>\\s*$key\\s*</key>\\s*<string>([^<]+)</string>")
                val match = regex.find(text)?.groupValues?.getOrNull(1)?.trim()
                if (!match.isNullOrBlank() && !match.startsWith("$(")) return match
            }
        }
        null
    }.getOrNull()

    /**
     * Decodes standard PNG/JPEG/WebP AND Apple's proprietary CgBI-swizzled PNGs
     * found inside iOS .ipa / .app bundles.
     */
    fun decodeBitmapSmart(bytes: ByteArray, maxDimPx: Int = 512): Bitmap? {
        if (bytes.size < 16) return null

        // Check for Apple CgBI chunk right after PNG signature
        if (isAppleCgbiPng(bytes)) {
            decodeCgbiPng(bytes)?.let { return scaleDown(it, maxDimPx) }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            var sample = 1
            while (bounds.outWidth / sample > maxDimPx * 2 || bounds.outHeight / sample > maxDimPx * 2) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)?.let {
                return scaleDown(it, maxDimPx)
            }
        }
        return null
    }

    private fun isAppleCgbiPng(bytes: ByteArray): Boolean {
        if (bytes.size < 32) return false
        val pngSig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        for (i in pngSig.indices) if (bytes[i] != pngSig[i]) return false
        return bytes[12] == 'C'.code.toByte() &&
            bytes[13] == 'g'.code.toByte() &&
            bytes[14] == 'B'.code.toByte() &&
            bytes[15] == 'I'.code.toByte()
    }

    private fun decodeCgbiPng(bytes: ByteArray): Bitmap? = runCatching {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        var pos = 8
        var width = 0
        var height = 0
        var bitDepth = 0
        var colorType = 0
        var interlace = 0
        val idatOut = ByteArrayOutputStream()

        while (pos + 12 <= bytes.size) {
            val len = buf.getInt(pos)
            if (len < 0 || pos + 12 + len > bytes.size) break
            val type = String(bytes, pos + 4, 4, Charsets.US_ASCII)
            val dataStart = pos + 8
            when (type) {
                "IHDR" -> {
                    width = buf.getInt(dataStart)
                    height = buf.getInt(dataStart + 4)
                    bitDepth = bytes[dataStart + 8].toInt() and 0xFF
                    colorType = bytes[dataStart + 9].toInt() and 0xFF
                    interlace = bytes[dataStart + 12].toInt() and 0xFF
                }
                "IDAT" -> idatOut.write(bytes, dataStart, len)
                "IEND" -> break
            }
            pos += 12 + len
        }

        if (width !in 1..2048 || height !in 1..2048 || bitDepth != 8 || interlace != 0) return null
        val bpp = when (colorType) {
            6 -> 4 // BGRA
            2 -> 3 // BGR
            else -> return null
        }

        val compressed = idatOut.toByteArray()
        val expectedRaw = height * (1 + width * bpp)
        val raw = ByteArray(expectedRaw)
        val inflater = Inflater(true) // CgBI uses raw deflate (no zlib header)
        inflater.setInput(compressed)
        var offset = 0
        while (offset < expectedRaw && !inflater.finished()) {
            val n = inflater.inflate(raw, offset, expectedRaw - offset)
            if (n <= 0) break
            offset += n
        }
        inflater.end()
        if (offset < expectedRaw) return null

        val rowBytes = width * bpp
        val prevRow = ByteArray(rowBytes)
        val currRow = ByteArray(rowBytes)
        val pixels = IntArray(width * height)

        for (y in 0 until height) {
            val rowStart = y * (1 + rowBytes)
            val filter = raw[rowStart].toInt() and 0xFF
            for (x in 0 until rowBytes) {
                val r = raw[rowStart + 1 + x].toInt() and 0xFF
                val a = if (x >= bpp) currRow[x - bpp].toInt() and 0xFF else 0
                val b = prevRow[x].toInt() and 0xFF
                val c = if (x >= bpp) prevRow[x - bpp].toInt() and 0xFF else 0
                val recon = when (filter) {
                    0 -> r
                    1 -> (r + a) and 0xFF
                    2 -> (r + b) and 0xFF
                    3 -> (r + ((a + b) ushr 1)) and 0xFF
                    4 -> (r + paeth(a, b, c)) and 0xFF
                    else -> r
                }
                currRow[x] = recon.toByte()
            }
            for (px in 0 until width) {
                val p = px * bpp
                val blue = currRow[p].toInt() and 0xFF
                val green = currRow[p + 1].toInt() and 0xFF
                val red = currRow[p + 2].toInt() and 0xFF
                val alpha = if (bpp == 4) currRow[p + 3].toInt() and 0xFF else 255
                // Undo Apple alpha premultiplication
                val ur = if (alpha in 1..254) (red * 255 / alpha).coerceIn(0, 255) else red
                val ug = if (alpha in 1..254) (green * 255 / alpha).coerceIn(0, 255) else green
                val ub = if (alpha in 1..254) (blue * 255 / alpha).coerceIn(0, 255) else blue
                pixels[y * width + px] = Color.argb(alpha, ur, ug, ub)
            }
            System.arraycopy(currRow, 0, prevRow, 0, rowBytes)
        }

        Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }.getOrNull()

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = abs(p - a)
        val pb = abs(p - b)
        val pc = abs(p - c)
        return when {
            pa <= pb && pa <= pc -> a
            pb <= pc -> b
            else -> c
        }
    }

    // --------------------------------------------------------- Switch .nro ASET

    private fun extractFromNro(
        context: Context,
        gameId: String,
        uri: Uri,
        realFile: File?
    ): ExtractedMeta {
        if (realFile != null && realFile.isFile) {
            RandomAccessFile(realFile, "r").use { raf ->
                if (raf.length() < 0x80) return ExtractedMeta()
                val hdr = ByteArray(0x20)
                raf.readFully(hdr)
                if (String(hdr, 0x10, 4, Charsets.US_ASCII) != "NRO0") return ExtractedMeta()
                val nroSize = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN).getInt(0x18).toLong() and 0xFFFFFFFFL
                if (nroSize + 0x38 > raf.length()) return ExtractedMeta()
                raf.seek(nroSize)
                val aset = ByteArray(0x38)
                raf.readFully(aset)
                if (String(aset, 0, 4, Charsets.US_ASCII) != "ASET") return ExtractedMeta()
                val ab = ByteBuffer.wrap(aset).order(ByteOrder.LITTLE_ENDIAN)
                val iconOff = ab.getLong(8)
                val iconSize = ab.getLong(16)
                if (iconSize in 64..(4 * 1024 * 1024) && nroSize + iconOff + iconSize <= raf.length()) {
                    raf.seek(nroSize + iconOff)
                    val jpg = ByteArray(iconSize.toInt())
                    raf.readFully(jpg)
                    val bmp = decodeBitmapSmart(jpg, 512) ?: return ExtractedMeta()
                    return ExtractedMeta(iconUri = saveCachedPng(context, gameId, bmp))
                }
            }
        } else {
            openStream(context, uri, null)?.use { input ->
                val head = input.readBytesLimit(0x20)
                if (head.size < 0x20 || String(head, 0x10, 4, Charsets.US_ASCII) != "NRO0") return ExtractedMeta()
                val nroSize = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getInt(0x18).toLong() and 0xFFFFFFFFL
                input.skipFully(nroSize - 0x20)
                val aset = input.readBytesLimit(0x38)
                if (aset.size < 0x38 || String(aset, 0, 4, Charsets.US_ASCII) != "ASET") return ExtractedMeta()
                val ab = ByteBuffer.wrap(aset).order(ByteOrder.LITTLE_ENDIAN)
                val iconOff = ab.getLong(8)
                val iconSize = ab.getLong(16)
                if (iconOff >= 0x38 && iconSize in 64..(4 * 1024 * 1024)) {
                    input.skipFully(iconOff - 0x38)
                    val jpg = input.readBytesLimit(iconSize.toInt())
                    val bmp = decodeBitmapSmart(jpg, 512) ?: return ExtractedMeta()
                    return ExtractedMeta(iconUri = saveCachedPng(context, gameId, bmp))
                }
            }
        }
        return ExtractedMeta()
    }

    // --------------------------------------------------------- Windows PE .exe RT_ICON

    private fun extractFromPeExe(context: Context, gameId: String, exeFile: File): ExtractedMeta {
        RandomAccessFile(exeFile, "r").use { raf ->
            if (raf.length() < 0x100) return ExtractedMeta()
            val dos = ByteArray(64)
            raf.readFully(dos)
            if (dos[0] != 'M'.code.toByte() || dos[1] != 'Z'.code.toByte()) return ExtractedMeta()
            val peOff = ByteBuffer.wrap(dos).order(ByteOrder.LITTLE_ENDIAN).getInt(0x3C).toLong() and 0xFFFFFFFFL
            if (peOff + 264 > raf.length()) return ExtractedMeta()

            raf.seek(peOff)
            val peHdr = ByteArray(264)
            raf.readFully(peHdr)
            val pb = ByteBuffer.wrap(peHdr).order(ByteOrder.LITTLE_ENDIAN)
            if (pb.getInt(0) != 0x00004550) return ExtractedMeta() // "PE\0\0"
            val numSections = pb.getShort(6).toInt() and 0xFFFF
            val optHdrSize = pb.getShort(20).toInt() and 0xFFFF
            val optMagic = pb.getShort(24).toInt() and 0xFFFF
            val dataDirOff = when (optMagic) {
                0x10B -> 24 + 96   // PE32
                0x20B -> 24 + 112  // PE32+
                else -> return ExtractedMeta()
            }
            // Resource Table is DataDirectory[2]
            val rsrcRva = pb.getInt(dataDirOff + 16)
            val rsrcSize = pb.getInt(dataDirOff + 20)
            if (rsrcRva <= 0 || rsrcSize <= 0) return ExtractedMeta()

            val secTableOff = peOff + 24 + optHdrSize
            if (secTableOff + numSections * 40L > raf.length()) return ExtractedMeta()
            raf.seek(secTableOff)
            val secBytes = ByteArray(numSections * 40)
            raf.readFully(secBytes)
            val sb = ByteBuffer.wrap(secBytes).order(ByteOrder.LITTLE_ENDIAN)

            data class PeSec(val va: Long, val vsize: Long, val rawPtr: Long, val rawSize: Long)
            val sections = (0 until numSections).map { idx ->
                val b = idx * 40
                val vsize = sb.getInt(b + 8).toLong() and 0xFFFFFFFFL
                val va = sb.getInt(b + 12).toLong() and 0xFFFFFFFFL
                val rsize = sb.getInt(b + 16).toLong() and 0xFFFFFFFFL
                val rptr = sb.getInt(b + 20).toLong() and 0xFFFFFFFFL
                PeSec(va, maxOf(vsize, rsize), rptr, rsize)
            }

            fun rvaToFile(rva: Long): Long? {
                val sec = sections.firstOrNull { rva >= it.va && rva < it.va + it.vsize } ?: return null
                val off = sec.rawPtr + (rva - sec.va)
                return off.takeIf { it in 0 until raf.length() }
            }

            val rsrcFileBase = rvaToFile(rsrcRva.toLong() and 0xFFFFFFFFL) ?: return ExtractedMeta()

            fun readDirEntries(dirFileOff: Long): List<Pair<Int, Int>> {
                if (dirFileOff + 16 > raf.length()) return emptyList()
                raf.seek(dirFileOff)
                val dh = ByteArray(16)
                raf.readFully(dh)
                val db = ByteBuffer.wrap(dh).order(ByteOrder.LITTLE_ENDIAN)
                val named = db.getShort(12).toInt() and 0xFFFF
                val idCount = db.getShort(14).toInt() and 0xFFFF
                val total = (named + idCount).coerceAtMost(256)
                if (dirFileOff + 16 + total * 8L > raf.length()) return emptyList()
                val eb = ByteArray(total * 8)
                raf.readFully(eb)
                val ebb = ByteBuffer.wrap(eb).order(ByteOrder.LITTLE_ENDIAN)
                return (0 until total).map { i ->
                    Pair(ebb.getInt(i * 8), ebb.getInt(i * 8 + 4))
                }
            }

            var bestBmp: Bitmap? = null
            var bestPixels = 0

            // Level 1: look for RT_ICON (id == 3)
            for ((typeId, lvl2Ptr) in readDirEntries(rsrcFileBase)) {
                if (typeId != 3 || (lvl2Ptr and 0x80000000.toInt()) == 0) continue
                val lvl2Off = rsrcFileBase + (lvl2Ptr and 0x7FFFFFFF)
                for ((_, lvl3Ptr) in readDirEntries(lvl2Off)) {
                    if ((lvl3Ptr and 0x80000000.toInt()) == 0) continue
                    val lvl3Off = rsrcFileBase + (lvl3Ptr and 0x7FFFFFFF)
                    for ((_, dataEntryOffRel) in readDirEntries(lvl3Off)) {
                        if ((dataEntryOffRel and 0x80000000.toInt()) != 0) continue
                        val deOff = rsrcFileBase + dataEntryOffRel
                        if (deOff + 16 > raf.length()) continue
                        raf.seek(deOff)
                        val de = ByteArray(16)
                        raf.readFully(de)
                        val deb = ByteBuffer.wrap(de).order(ByteOrder.LITTLE_ENDIAN)
                        val dataRva = deb.getInt(0).toLong() and 0xFFFFFFFFL
                        val size = deb.getInt(4)
                        if (size !in 40..(2 * 1024 * 1024)) continue
                        val iconOff = rvaToFile(dataRva) ?: continue
                        if (iconOff + size > raf.length()) continue
                        raf.seek(iconOff)
                        val rawIcon = ByteArray(size)
                        raf.readFully(rawIcon)
                        val decoded = decodePeIconResource(rawIcon)
                        if (decoded != null) {
                            val area = decoded.width * decoded.height
                            if (area > bestPixels) {
                                bestPixels = area
                                bestBmp = decoded
                            }
                        }
                    }
                }
            }

            val uri = bestBmp?.let { saveCachedPng(context, gameId, scaleDown(it, 512)) }
            return ExtractedMeta(iconUri = uri)
        }
    }

    private fun decodePeIconResource(data: ByteArray): Bitmap? = runCatching {
        // Case 1: PNG-compressed Vista+ icon
        if (data.size > 8 && data[0] == 0x89.toByte() && data[1] == 0x50.toByte() && data[2] == 0x4E.toByte()) {
            return BitmapFactory.decodeByteArray(data, 0, data.size)
        }
        // Case 2: 32-bit or 24-bit BITMAPINFOHEADER DIB
        if (data.size < 40) return null
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val headerSize = b.getInt(0)
        if (headerSize < 40 || headerSize > data.size) return null
        val width = b.getInt(4)
        val heightDoubled = b.getInt(8)
        val height = abs(heightDoubled) / 2
        val bitCount = b.getShort(14).toInt() and 0xFFFF
        val compression = b.getInt(16)
        if (width !in 16..512 || height !in 16..512 || compression != 0) return null
        if (bitCount != 32 && bitCount != 24) return null

        val bytesPerPixel = bitCount / 8
        val rowStride = ((width * bitCount + 31) / 32) * 4
        if (headerSize + rowStride * height > data.size) return null

        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val srcY = height - 1 - y // Bottom-up DIB
            val rowOff = headerSize + srcY * rowStride
            for (x in 0 until width) {
                val p = rowOff + x * bytesPerPixel
                val blue = data[p].toInt() and 0xFF
                val green = data[p + 1].toInt() and 0xFF
                val red = data[p + 2].toInt() and 0xFF
                val alpha = if (bitCount == 32) data[p + 3].toInt() and 0xFF else 255
                pixels[y * width + x] = Color.argb(if (alpha == 0 && bitCount == 24) 255 else alpha, red, green, blue)
            }
        }
        Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }.getOrNull()

    // --------------------------------------------------------- Embedded PNG scanner (.pkg / STFS)

    private fun extractEmbeddedPngFromBinary(
        context: Context,
        gameId: String,
        uri: Uri,
        realFile: File?,
        maxScanBytes: Int
    ): ExtractedMeta {
        val buf = openStream(context, uri, realFile)?.use { it.readBytesLimit(maxScanBytes) }
            ?: return ExtractedMeta()
        val pngStart = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val pngEnd = byteArrayOf(0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(), 0x42, 0x60, 0x82.toByte())

        var best: Bitmap? = null
        var bestArea = 0
        var idx = indexOfSubArray(buf, pngStart, 0)
        var attempts = 0
        while (idx >= 0 && attempts < 8) {
            attempts++
            val end = indexOfSubArray(buf, pngEnd, idx + 8)
            if (end < 0) break
            val sliceLen = (end + pngEnd.size) - idx
            if (sliceLen in 64..(4 * 1024 * 1024)) {
                val slice = buf.copyOfRange(idx, idx + sliceLen)
                val bmp = decodeBitmapSmart(slice, 512)
                if (bmp != null && bmp.width * bmp.height > bestArea) {
                    bestArea = bmp.width * bmp.height
                    best = bmp
                }
            }
            idx = indexOfSubArray(buf, pngStart, end + pngEnd.size)
        }
        val saved = best?.let { saveCachedPng(context, gameId, it) }
        return ExtractedMeta(iconUri = saved)
    }

    private fun indexOfSubArray(haystack: ByteArray, needle: ByteArray, fromIndex: Int): Int {
        val max = haystack.size - needle.size
        if (fromIndex > max) return -1
        val first = needle[0]
        var i = fromIndex
        while (i <= max) {
            if (haystack[i] == first) {
                var match = true
                for (j in 1 until needle.size) {
                    if (haystack[i + j] != needle[j]) {
                        match = false
                        break
                    }
                }
                if (match) return i
            }
            i++
        }
        return -1
    }

    // --------------------------------------------------------- Helpers

    fun saveCachedPng(context: Context, key: String, bitmap: Bitmap): String? = runCatching {
        val dir = File(context.filesDir, "icons")
        if (!dir.exists()) dir.mkdirs()
        val safeName = key.replace(Regex("[^a-zA-Z0-9_-]"), "_") + ".png"
        val outFile = File(dir, safeName)
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 92, fos)
        }
        Uri.fromFile(outFile).toString()
    }.getOrNull()

    private fun openStream(context: Context, uri: Uri, realFile: File?): InputStream? {
        if (realFile != null && realFile.isFile && realFile.canRead()) {
            return runCatching { FileInputStream(realFile) }.getOrNull()
        }
        return runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
    }

    private fun scaleDown(bmp: Bitmap, maxDim: Int): Bitmap {
        if (bmp.width <= maxDim && bmp.height <= maxDim) return bmp
        val ratio = minOf(maxDim.toFloat() / bmp.width, maxDim.toFloat() / bmp.height)
        val w = (bmp.width * ratio).toInt().coerceAtLeast(1)
        val h = (bmp.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, w, h, true)
    }

    private fun InputStream.readBytesLimit(maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        var total = 0
        while (total < maxBytes) {
            val toRead = minOf(buf.size, maxBytes - total)
            val n = read(buf, 0, toRead)
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }

    private fun InputStream.copyLimitTo(out: FileOutputStream, maxBytes: Long) {
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (total < maxBytes) {
            val toRead = minOf(buf.size.toLong(), maxBytes - total).toInt()
            val n = read(buf, 0, toRead)
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
    }

    private fun InputStream.skipFully(count: Long) {
        var rem = count
        val scratch = ByteArray(16 * 1024)
        while (rem > 0) {
            val skipped = skip(rem)
            if (skipped > 0) {
                rem -= skipped
            } else {
                val n = read(scratch, 0, minOf(scratch.size.toLong(), rem).toInt())
                if (n <= 0) break
                rem -= n
            }
        }
    }
}
