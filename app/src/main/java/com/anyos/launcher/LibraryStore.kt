package com.anyos.launcher

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import java.io.File
import java.util.UUID

/**
 * Persistent local library backed by SharedPreferences + cached extracted artwork.
 * Recognizes single-file ROMs and console folder dumps (PS5 sce_sys/param.json,
 * PS4 sce_sys/param.sfo, Switch 2 exefs/romfs, iOS .ipa/.app, Xbox default.xex, PC .exe).
 */
class LibraryStore(private val context: Context) {

    private val prefs = context.getSharedPreferences("anyos", Context.MODE_PRIVATE)
    private val resolver get() = context.contentResolver

    var games: MutableList<Game> = load()
        private set

    fun setupDone(): Boolean = prefs.getBoolean("setupDone", false)

    fun markSetupDone() {
        prefs.edit().putBoolean("setupDone", true).apply()
    }

    fun addFolder(treeUri: Uri): Int {
        runCatching {
            resolver.takePersistableUriPermission(
                treeUri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }.onFailure {
            runCatching {
                resolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        val found = mutableListOf<Game>()
        val realRoot = resolveTreeUriToFile(treeUri)
        if (realRoot != null && realRoot.exists() && realRoot.canRead()) {
            walkFile(realRoot, 0, found)
        } else {
            val docRoot = DocumentFile.fromTreeUri(context, treeUri) ?: return 0
            walkDocument(docRoot, 0, found)
        }

        val knownKeys = games.flatMap { listOfNotNull(it.uri, it.realPath) }.toMutableSet()
        var added = 0
        for (game in found) {
            val dup = game.uri in knownKeys || (game.realPath != null && game.realPath in knownKeys)
            if (!dup) {
                games.add(game)
                knownKeys.add(game.uri)
                game.realPath?.let { knownKeys.add(it) }
                added++
            }
        }
        if (added > 0) persist()
        return added
    }

    fun addSingleFile(uri: Uri): Game? {
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val realFile = resolveDocumentUriToFile(uri)
        val name = realFile?.name ?: queryDisplayName(uri) ?: uri.lastPathSegment ?: return null
        val ext = name.substringAfterLast('.', "").lowercase()
        val pathHint = (realFile?.absolutePath ?: uri.toString()).lowercase()
        val platformId = inferPlatformForExtension(ext, pathHint) ?: "pc"
        val id = UUID.randomUUID().toString()
        val size = realFile?.length() ?: querySize(uri)
        val meta = IconExtractor.extractFromGameFile(context, id, platformId, ext, uri, realFile)
        val sidecarIcon = realFile?.parentFile?.let { findSidecarIconFile(it, name.substringBeforeLast('.')) }
        val sidecarHero = realFile?.parentFile?.let { findSidecarHeroFile(it, name.substringBeforeLast('.')) }

        val game = Game(
            id = id,
            title = meta.title ?: cleanTitle(name.substringBeforeLast('.')),
            platformId = platformId,
            uri = uri.toString(),
            realPath = realFile?.absolutePath,
            sizeBytes = size,
            iconUri = meta.iconUri ?: sidecarIcon?.let { Uri.fromFile(it).toString() },
            heroUri = meta.heroUri ?: sidecarHero?.let { Uri.fromFile(it).toString() },
            titleId = meta.titleId,
            isDirectory = false
        )
        val existingIdx = games.indexOfFirst {
            it.uri == game.uri || (game.realPath != null && it.realPath == game.realPath)
        }
        if (existingIdx >= 0) {
            games[existingIdx] = game.copy(id = games[existingIdx].id)
            persist()
            return games[existingIdx]
        }
        games.add(0, game)
        persist()
        return game
    }

    fun setPlatform(gameId: String, platformId: String) {
        val index = games.indexOfFirst { it.id == gameId }
        if (index < 0) return
        games[index] = games[index].copy(platformId = platformId)
        persist()
    }

    fun setCustomArtwork(gameId: String, sourceUri: Uri, isHero: Boolean): Boolean {
        val index = games.indexOfFirst { it.id == gameId }
        if (index < 0) return false
        val saved = IconExtractor.saveCustomImage(
            context,
            gameId,
            sourceUri,
            if (isHero) "hero" else "icon"
        ) ?: return false
        games[index] = if (isHero) {
            games[index].copy(heroUri = saved)
        } else {
            games[index].copy(iconUri = saved)
        }
        persist()
        return true
    }

    fun setLocalGameId(gameId: String, localId: String?) {
        val index = games.indexOfFirst { it.id == gameId }
        if (index < 0) return
        games[index] = games[index].copy(localGameId = localId?.trim()?.takeIf { it.isNotEmpty() })
        persist()
    }

    fun markPlayed(gameId: String) {
        val index = games.indexOfFirst { it.id == gameId }
        if (index < 0) return
        val updated = games[index].copy(lastPlayedMs = System.currentTimeMillis())
        games.removeAt(index)
        games.add(0, updated)
        persist()
    }

    fun removeGame(gameId: String) {
        games.removeAll { it.id == gameId }
        persist()
    }

    /** Re-runs embedded & sidecar icon discovery for games currently missing artwork. */
    fun refreshMissingIcons(): Int {
        var updatedCount = 0
        for (i in games.indices) {
            val g = games[i]
            if (!g.iconUri.isNullOrBlank()) continue
            val real = g.realPath?.let { File(it) }
            val ext = (real?.name ?: g.uri).substringAfterLast('.', "").lowercase()
            val meta = IconExtractor.extractFromGameFile(context, g.id, g.platformId, ext, Uri.parse(g.uri), real)
            val sidecar = real?.let { if (it.isDirectory) findSidecarIconFile(it, it.name) else it.parentFile?.let { p -> findSidecarIconFile(p, it.nameWithoutExtension) } }
            val newIcon = meta.iconUri ?: sidecar?.let { Uri.fromFile(it).toString() }
            if (newIcon != null) {
                games[i] = g.copy(
                    title = meta.title ?: g.title,
                    iconUri = newIcon,
                    titleId = meta.titleId ?: g.titleId
                )
                updatedCount++
            }
        }
        if (updatedCount > 0) persist()
        return updatedCount
    }

    // --------------------------------------------------------- Fast File walker

    private fun walkFile(dir: File, depth: Int, out: MutableList<Game>) {
        if (depth > 6) return
        val name = dir.name

        // 1. iOS .app bundle directory
        if (depth > 0 && name.endsWith(".app", ignoreCase = true)) {
            out.add(buildIosAppFolderGame(dir))
            return
        }

        // 2. PS5 / PS4 dump directory (contains sce_sys/param.json or sce_sys/param.sfo)
        val sceSys = File(dir, "sce_sys")
        val paramJson = File(sceSys, "param.json")
        val paramSfo = File(sceSys, "param.sfo")
        if (paramJson.isFile) {
            out.add(buildPlayStationFolderGame(dir, "ps5", paramJson, true))
            return
        }
        if (paramSfo.isFile) {
            out.add(buildPlayStationFolderGame(dir, "ps4", paramSfo, false))
            return
        }

        // 3. Switch 2 / Switch loose ExeFS directory (contains exefs/main or exefs/main.npdm)
        val exefsDir = File(dir, "exefs")
        if (exefsDir.isDirectory && (File(exefsDir, "main").isFile || File(exefsDir, "main.npdm").isFile)) {
            out.add(buildSwitchExefsFolderGame(dir))
            return
        }

        // 4. Xbox 360 extracted game directory (contains default.xex)
        val defaultXex = dir.listFiles()?.firstOrNull { it.isFile && it.name.equals("default.xex", ignoreCase = true) }
        if (defaultXex != null) {
            val id = UUID.randomUUID().toString()
            val iconFile = findSidecarIconFile(dir, dir.name)
            val heroFile = findSidecarHeroFile(dir, dir.name)
            val meta = if (iconFile == null) {
                IconExtractor.extractFromGameFile(context, id, "xbox", "xex", Uri.fromFile(defaultXex), defaultXex)
            } else IconExtractor.ExtractedMeta()
            out.add(
                Game(
                    id = id,
                    title = cleanTitle(dir.name),
                    platformId = "xbox",
                    uri = AnyOSFileProvider.uriForFile(context, defaultXex).toString(),
                    realPath = defaultXex.absolutePath,
                    sizeBytes = quickDirSize(dir),
                    iconUri = iconFile?.let { Uri.fromFile(it).toString() } ?: meta.iconUri,
                    heroUri = heroFile?.let { Uri.fromFile(it).toString() },
                    isDirectory = false
                )
            )
            return
        }

        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.name.startsWith(".")) continue
            if (child.isDirectory) {
                if (child.name.lowercase() in IGNORED_DIR_NAMES) continue
                walkFile(child, depth + 1, out)
            } else {
                val ext = child.extension.lowercase()
                if (ext == "exe" && isIgnoredPcHelperExe(child.name)) continue
                val platformId = inferPlatformForExtension(ext, child.absolutePath.lowercase()) ?: continue
                val id = UUID.randomUUID().toString()
                val stem = child.nameWithoutExtension
                val sidecarIcon = findSidecarIconFile(dir, stem)
                val sidecarHero = findSidecarHeroFile(dir, stem)
                val fileUri = AnyOSFileProvider.uriForFile(context, child)
                val meta = if (sidecarIcon == null || ext in setOf("ipa", "pkg")) {
                    IconExtractor.extractFromGameFile(context, id, platformId, ext, fileUri, child)
                } else IconExtractor.ExtractedMeta()

                out.add(
                    Game(
                        id = id,
                        title = meta.title ?: cleanTitle(stem),
                        platformId = platformId,
                        uri = fileUri.toString(),
                        realPath = child.absolutePath,
                        sizeBytes = child.length(),
                        iconUri = sidecarIcon?.let { Uri.fromFile(it).toString() } ?: meta.iconUri,
                        heroUri = sidecarHero?.let { Uri.fromFile(it).toString() } ?: meta.heroUri,
                        titleId = meta.titleId,
                        isDirectory = false
                    )
                )
            }
        }
    }

    private fun buildIosAppFolderGame(appDir: File): Game {
        val id = UUID.randomUUID().toString()
        val plist = File(appDir, "Info.plist")
        val title = if (plist.isFile) {
            IconExtractor.parsePlistDisplayName(runCatching { plist.readBytes() }.getOrDefault(ByteArray(0)))
        } else null

        // Pick largest PNG icon in .app root (decoding Apple CgBI PNGs into cache)
        var bestBmp: android.graphics.Bitmap? = null
        var bestArea = 0
        appDir.listFiles()?.forEach { f ->
            if (f.isFile && f.extension.equals("png", ignoreCase = true) &&
                f.name.lowercase().let { it.contains("icon") || it.startsWith("appicon") }) {
                val bmp = runCatching { IconExtractor.decodeBitmapSmart(f.readBytes(), 512) }.getOrNull()
                if (bmp != null && bmp.width * bmp.height > bestArea) {
                    bestArea = bmp.width * bmp.height
                    bestBmp = bmp
                }
            }
        }
        val cachedIcon = bestBmp?.let { IconExtractor.saveCachedPng(context, id, it) }
        val rawTitle = appDir.name.removeSuffix(".app").removeSuffix(".APP")
        return Game(
            id = id,
            title = title ?: cleanTitle(rawTitle),
            platformId = "ios",
            uri = Uri.fromFile(appDir).toString(),
            realPath = appDir.absolutePath,
            sizeBytes = quickDirSize(appDir),
            iconUri = cachedIcon,
            isDirectory = true
        )
    }

    private fun buildPlayStationFolderGame(dir: File, platformId: String, paramFile: File, isJson: Boolean): Game {
        val id = UUID.randomUUID().toString()
        val bytes = runCatching { paramFile.readBytes() }.getOrDefault(ByteArray(0))
        val (parsedTitle, parsedId) = if (isJson) {
            IconExtractor.parseParamJsonBytes(bytes)
        } else {
            IconExtractor.parseParamSfoBytes(bytes)
        }
        val sceSys = File(dir, "sce_sys")
        val icon = listOf("icon0.png", "icon0.jpg", "icon.png")
            .map { File(sceSys, it) }
            .firstOrNull { it.isFile }
            ?: findSidecarIconFile(dir, dir.name)
        val hero = listOf("pic1.png", "pic0.png", "pic1.jpg", "pic0.jpg")
            .map { File(sceSys, it) }
            .firstOrNull { it.isFile }
            ?: findSidecarHeroFile(dir, dir.name)

        return Game(
            id = id,
            title = parsedTitle ?: cleanTitle(dir.name),
            platformId = platformId,
            uri = Uri.fromFile(dir).toString(),
            realPath = dir.absolutePath,
            sizeBytes = quickDirSize(dir),
            iconUri = icon?.let { Uri.fromFile(it).toString() },
            heroUri = hero?.let { Uri.fromFile(it).toString() },
            titleId = parsedId,
            isDirectory = true
        )
    }

    private fun buildSwitchExefsFolderGame(dir: File): Game {
        val id = UUID.randomUUID().toString()
        val controlDir = File(dir, "control")
        val controlIcon = controlDir.takeIf { it.isDirectory }
            ?.listFiles()
            ?.firstOrNull { it.isFile && it.name.startsWith("icon_", ignoreCase = true) }
        val iconUri = if (controlIcon != null) {
            val bmp = runCatching { IconExtractor.decodeBitmapSmart(controlIcon.readBytes(), 512) }.getOrNull()
            bmp?.let { IconExtractor.saveCachedPng(context, id, it) }
        } else {
            findSidecarIconFile(dir, dir.name)?.let { Uri.fromFile(it).toString() }
        }
        val hero = findSidecarHeroFile(dir, dir.name)
        return Game(
            id = id,
            title = cleanTitle(dir.name),
            platformId = "switch",
            uri = Uri.fromFile(dir).toString(),
            realPath = dir.absolutePath,
            sizeBytes = quickDirSize(dir),
            iconUri = iconUri,
            heroUri = hero?.let { Uri.fromFile(it).toString() },
            isDirectory = true
        )
    }

    // --------------------------------------------------------- SAF fallback walker

    private fun walkDocument(dir: DocumentFile, depth: Int, out: MutableList<Game>) {
        if (depth > 5) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        val byLower = children.associateBy { it.name?.lowercase().orEmpty() }

        // Check PS5 / PS4 sce_sys inside SAF folder
        val sceSys = byLower["sce_sys"]?.takeIf { it.isDirectory }
        if (sceSys != null) {
            val sysMap = runCatching { sceSys.listFiles() }.getOrNull()?.associateBy { it.name?.lowercase().orEmpty() }.orEmpty()
            val pJson = sysMap["param.json"]
            val pSfo = sysMap["param.sfo"]
            if (pJson != null || pSfo != null) {
                val id = UUID.randomUUID().toString()
                val isPs5 = pJson != null
                val targetParam = (pJson ?: pSfo)!!
                val paramBytes = runCatching {
                    resolver.openInputStream(targetParam.uri)?.use { it.readBytes() }
                }.getOrNull() ?: ByteArray(0)
                val (title, titleId) = if (isPs5) {
                    IconExtractor.parseParamJsonBytes(paramBytes)
                } else {
                    IconExtractor.parseParamSfoBytes(paramBytes)
                }
                val iconDoc = sysMap["icon0.png"] ?: sysMap["icon0.jpg"]
                val heroDoc = sysMap["pic1.png"] ?: sysMap["pic0.png"]
                out.add(
                    Game(
                        id = id,
                        title = title ?: cleanTitle(dir.name ?: "PlayStation Game"),
                        platformId = if (isPs5) "ps5" else "ps4",
                        uri = dir.uri.toString(),
                        realPath = resolveDocumentUriToFile(dir.uri)?.absolutePath,
                        sizeBytes = 0L,
                        iconUri = iconDoc?.uri?.toString(),
                        heroUri = heroDoc?.uri?.toString(),
                        titleId = titleId,
                        isDirectory = true
                    )
                )
                return
            }
        }

        // Check Switch 2 exefs folder
        val exefs = byLower["exefs"]?.takeIf { it.isDirectory }
        if (exefs != null) {
            out.add(
                Game(
                    id = UUID.randomUUID().toString(),
                    title = cleanTitle(dir.name ?: "Switch Game"),
                    platformId = "switch",
                    uri = dir.uri.toString(),
                    realPath = resolveDocumentUriToFile(dir.uri)?.absolutePath,
                    sizeBytes = 0L,
                    iconUri = findDocIcon(byLower, dir.name ?: ""),
                    isDirectory = true
                )
            )
            return
        }

        for (child in children) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue
            if (child.isDirectory) {
                if (name.endsWith(".app", ignoreCase = true)) {
                    val subMap = runCatching { child.listFiles() }.getOrNull()?.associateBy { it.name?.lowercase().orEmpty() }.orEmpty()
                    out.add(
                        Game(
                            id = UUID.randomUUID().toString(),
                            title = cleanTitle(name.substring(0, name.length - 4)),
                            platformId = "ios",
                            uri = child.uri.toString(),
                            realPath = resolveDocumentUriToFile(child.uri)?.absolutePath,
                            sizeBytes = 0L,
                            iconUri = findDocIcon(subMap, name),
                            isDirectory = true
                        )
                    )
                } else if (name.lowercase() !in IGNORED_DIR_NAMES) {
                    walkDocument(child, depth + 1, out)
                }
            } else {
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext == "exe" && isIgnoredPcHelperExe(name)) continue
                val platformId = inferPlatformForExtension(ext, child.uri.toString().lowercase()) ?: continue
                val id = UUID.randomUUID().toString()
                val stem = name.substringBeforeLast('.')
                val realFile = resolveDocumentUriToFile(child.uri)
                val sidecar = findDocIcon(byLower, stem)
                val meta = if (sidecar == null || ext in setOf("ipa", "pkg")) {
                    IconExtractor.extractFromGameFile(context, id, platformId, ext, child.uri, realFile)
                } else IconExtractor.ExtractedMeta()
                out.add(
                    Game(
                        id = id,
                        title = meta.title ?: cleanTitle(stem),
                        platformId = platformId,
                        uri = child.uri.toString(),
                        realPath = realFile?.absolutePath,
                        sizeBytes = child.length(),
                        iconUri = sidecar ?: meta.iconUri,
                        heroUri = meta.heroUri,
                        titleId = meta.titleId,
                        isDirectory = false
                    )
                )
            }
        }
    }

    private fun findDocIcon(siblingsByLower: Map<String, DocumentFile>, stem: String): String? {
        val stemLow = stem.lowercase()
        for (ext in IMAGE_EXTS) {
            siblingsByLower["$stemLow.$ext"]?.let { return it.uri.toString() }
        }
        for (name in ICON_NAMES) {
            siblingsByLower[name]?.let { return it.uri.toString() }
        }
        return null
    }

    // --------------------------------------------------------- Sidecar & URI helpers

    private fun findSidecarIconFile(dir: File, stem: String): File? {
        val files = dir.listFiles() ?: return null
        val byLower = files.filter { it.isFile }.associateBy { it.name.lowercase() }
        val stemLow = stem.lowercase()
        for (ext in IMAGE_EXTS) {
            byLower["$stemLow.$ext"]?.let { return it }
            byLower["${stemLow}_icon.$ext"]?.let { return it }
            byLower["${stemLow}-cover.$ext"]?.let { return it }
        }
        for (name in ICON_NAMES) {
            byLower[name]?.let { return it }
        }
        for (subName in listOf("sce_sys", "covers", "icons", "images", "media")) {
            val sub = File(dir, subName)
            if (sub.isDirectory) {
                val subMap = sub.listFiles()?.filter { it.isFile }?.associateBy { it.name.lowercase() }.orEmpty()
                for (ext in IMAGE_EXTS) subMap["$stemLow.$ext"]?.let { return it }
                for (name in ICON_NAMES) subMap[name]?.let { return it }
            }
        }
        return null
    }

    private fun findSidecarHeroFile(dir: File, stem: String): File? {
        val files = dir.listFiles() ?: return null
        val byLower = files.filter { it.isFile }.associateBy { it.name.lowercase() }
        val stemLow = stem.lowercase()
        for (ext in IMAGE_EXTS) {
            byLower["${stemLow}_hero.$ext"]?.let { return it }
            byLower["${stemLow}-fanart.$ext"]?.let { return it }
        }
        for (name in HERO_NAMES) {
            byLower[name]?.let { return it }
        }
        val sceSys = File(dir, "sce_sys")
        if (sceSys.isDirectory) {
            for (name in listOf("pic1.png", "pic0.png", "pic1.jpg", "pic0.jpg")) {
                File(sceSys, name).takeIf { it.isFile }?.let { return it }
            }
        }
        return null
    }

    private fun inferPlatformForExtension(ext: String, pathHintLower: String): String? {
        if (ext.isEmpty()) return null
        if (ext == "zar") {
            return if ("ps5" in pathHintLower || "ppsa" in pathHintLower) "ps5" else "xbox"
        }
        if (ext in setOf("pkg", "elf", "self")) {
            return if ("ps4" in pathHintLower || "cusa" in pathHintLower || "bachata" in pathHintLower) "ps4" else "ps5"
        }
        return PLATFORM_BY_EXTENSION[ext]
    }

    private fun isIgnoredPcHelperExe(fileName: String): Boolean {
        val lower = fileName.lowercase()
        return IGNORED_EXE_PREFIXES.any { lower.startsWith(it) } ||
            IGNORED_EXE_SUBSTRINGS.any { lower.contains(it) }
    }

    private fun quickDirSize(dir: File, depth: Int = 0): Long {
        if (depth > 3) return 0L
        val files = dir.listFiles() ?: return 0L
        var sum = 0L
        for (f in files) {
            sum += if (f.isDirectory) quickDirSize(f, depth + 1) else f.length()
        }
        return sum
    }

    fun resolveTreeUriToFile(treeUri: Uri): File? = runCatching {
        if (treeUri.scheme == "file") return treeUri.path?.let { File(it) }
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        docIdToFile(docId)
    }.getOrNull()

    fun resolveDocumentUriToFile(uri: Uri): File? = runCatching {
        if (uri.scheme == "file") return uri.path?.let { File(it) }
        val docId = when {
            DocumentsContract.isDocumentUri(context, uri) -> DocumentsContract.getDocumentId(uri)
            DocumentsContract.isTreeUri(uri) -> DocumentsContract.getTreeDocumentId(uri)
            else -> return null
        }
        docIdToFile(docId)
    }.getOrNull()

    private fun docIdToFile(docId: String): File? {
        if (docId.startsWith("raw:")) return File(docId.removePrefix("raw:"))
        val parts = docId.split(":", limit = 2)
        if (parts.size != 2) return null
        val volume = parts[0]
        val rel = parts[1]
        val base = if (volume.equals("primary", ignoreCase = true)) {
            Environment.getExternalStorageDirectory()
        } else {
            File("/storage/$volume")
        }
        return if (rel.isEmpty()) base else File(base, rel)
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun querySize(uri: Uri): Long = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        } ?: 0L
    }.getOrDefault(0L)

    private fun cleanTitle(raw: String): String {
        val stripped = raw
            .replace(Regex("\\[[^\\]]*]"), " ")
            .replace(Regex("\\([^)]*\\)"), " ")
            .replace('_', ' ')
            .replace('.', ' ')
            .trim()
        val words = stripped.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return raw.ifBlank { "Untitled Game" }
        return words.joinToString(" ") { w ->
            if (w.uppercase() in ROMAN_OR_ACRONYMS) w.uppercase()
            else w.replaceFirstChar { ch -> ch.uppercaseChar() }
        }
    }

    private fun load(): MutableList<Game> {
        val raw = prefs.getString("games", "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            MutableList(array.length()) { Game.fromJson(array.getJSONObject(it)) }
        }.getOrElse { mutableListOf() }
    }

    private fun persist() {
        val array = JSONArray()
        games.forEach { array.put(it.toJson()) }
        prefs.edit().putString("games", array.toString()).apply()
    }

    companion object {
        private val IMAGE_EXTS = listOf("png", "jpg", "jpeg", "webp")

        private val ICON_NAMES = listOf(
            "icon0.png", "icon.png", "icon.jpg", "cover.png", "cover.jpg",
            "boxart.png", "boxart.jpg", "folder.jpg", "folder.png", "thumb.jpg"
        )

        private val HERO_NAMES = listOf(
            "pic1.png", "pic0.png", "fanart.jpg", "fanart.png",
            "background.jpg", "background.png", "hero.png", "hero.jpg", "backdrop.jpg"
        )

        private val IGNORED_DIR_NAMES = setOf(
            "sce_sys", "sce_module", "exefs", "romfs", "_commonredist",
            "redist", "directx", "vcredist", "__macosx", "shadercache"
        )

        private val IGNORED_EXE_PREFIXES = listOf(
            "unins", "vc_redist", "vcredist", "dxsetup", "dxwebsetup", "dotnetfx", "ue4prereq", "ueprereq"
        )

        private val IGNORED_EXE_SUBSTRINGS = listOf(
            "crashhandler", "crashreporter", "uninstall", "redist", "setup_helper"
        )

        private val ROMAN_OR_ACRONYMS = setOf(
            "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X", "XI", "XII",
            "GTA", "FC", "EA", "NFS", "COD", "HD", "DX", "GOTY"
        )

        private val PLATFORM_BY_EXTENSION = mapOf(
            "iso" to "xbox",
            "xiso" to "xbox",
            "xex" to "xbox",
            "zar" to "xbox",
            "nsp" to "switch",
            "xci" to "switch",
            "nup" to "switch",
            "nca" to "switch",
            "nro" to "switch",
            "nsz" to "switch",
            "xcz" to "switch",
            "ipa" to "ios",
            "app" to "ios",
            "exfat" to "ps5",
            "pkg" to "ps5",
            "elf" to "ps5",
            "prx" to "ps4",
            "self" to "ps4",
            "exe" to "pc",
            "msi" to "pc",
            "bat" to "pc"
        )
    }
}
