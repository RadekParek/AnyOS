package com.anyos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

object Palette {
    const val BG = 0xFF050814.toInt()
    const val GLASS = 0xB80E1629.toInt()
    const val GLASS_SOLID = 0xFF10192E.toInt()
    const val GLASS_SOFT = 0x881A2744.toInt()
    const val STROKE = 0x33FFFFFF
    const val STROKE_STRONG = 0xEEFFFFFF.toInt()
    const val TEXT = 0xFFF7FAFF.toInt()
    const val SUBTEXT = 0xCCDAE4F7.toInt()
    const val MUTED = 0xFF8B9EC0.toInt()
    const val PS5_BLUE = 0xFF2D7BFF.toInt()
    const val PS5_ICE = 0xFF9AC5FF.toInt()
    const val PILL_WHITE = 0xFFF2F6FF.toInt()
    const val PILL_DARK_TEXT = 0xFF080D1A.toInt()
    const val GOOD = 0xFF4ADE80.toInt()
    const val WARN = 0xFFFBBF24.toInt()
    const val BAD = 0xFFF87171.toInt()
}

fun withAlpha(color: Int, alpha: Int): Int =
    (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

fun blendColor(fg: Int, bg: Int, ratio: Float): Int {
    val t = ratio.coerceIn(0f, 1f)
    val inv = 1f - t
    val r = (Color.red(fg) * t + Color.red(bg) * inv).toInt().coerceIn(0, 255)
    val g = (Color.green(fg) * t + Color.green(bg) * inv).toInt().coerceIn(0, 255)
    val b = (Color.blue(fg) * t + Color.blue(bg) * inv).toInt().coerceIn(0, 255)
    return Color.argb(255, r, g, b)
}

fun Context.dpi(value: Int): Int = (value * resources.displayMetrics.density).toInt()
fun Context.dpf(value: Float): Float = value * resources.displayMetrics.density

fun Context.rounded(
    color: Int,
    radiusDp: Int = 18,
    strokeColor: Int = 0,
    strokeWidthDp: Float = 1f
): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dpf(radiusDp.toFloat())
    if (strokeColor != 0) {
        setStroke(dpf(strokeWidthDp).toInt().coerceAtLeast(1), strokeColor)
    }
}

/** PS5 double-ring glowing selection frame around the active game tile. */
fun Context.ps5FocusFrame(radiusDp: Int, glowColor: Int): LayerDrawable {
    val outerGlow = GradientDrawable().apply {
        setColor(Color.TRANSPARENT)
        cornerRadius = dpf((radiusDp + 4).toFloat())
        setStroke(dpi(3), withAlpha(glowColor, 150))
    }
    val crispRing = GradientDrawable().apply {
        setColor(Color.TRANSPARENT)
        cornerRadius = dpf((radiusDp + 2).toFloat())
        setStroke(dpf(2.4f).toInt().coerceAtLeast(2), Color.WHITE)
    }
    return LayerDrawable(arrayOf(outerGlow, crispRing)).apply {
        setLayerInset(1, dpi(2), dpi(2), dpi(2), dpi(2))
    }
}

fun View.clipRounded(radiusDp: Int) {
    val r = context.dpf(radiusDp.toFloat())
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, r)
        }
    }
    clipToOutline = true
}

fun Context.text(
    value: String,
    size: Float,
    color: Int = Palette.TEXT,
    bold: Boolean = false,
    shadow: Boolean = false
): TextView = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
    includeFontPadding = false
    setLineSpacing(dpf(3f), 1f)
    if (shadow) {
        setShadowLayer(dpf(8f), 0f, dpf(2f), withAlpha(Color.BLACK, 180))
    }
}

/** Iconic PS5 primary white pill ("Play Game") or secondary frosted-glass pill. */
fun Context.ps5PillButton(
    label: String,
    primaryWhite: Boolean = true,
    accentOverride: Int? = null,
    onClick: () -> Unit
): TextView = TextView(this).apply {
    text = label
    textSize = 14f
    gravity = Gravity.CENTER
    typeface = Typeface.create("sans-serif", Typeface.BOLD)
    val fill = when {
        accentOverride != null -> accentOverride
        primaryWhite -> Palette.PILL_WHITE
        else -> Palette.GLASS_SOFT
    }
    val fg = when {
        accentOverride != null -> Color.WHITE
        primaryWhite -> Palette.PILL_DARK_TEXT
        else -> Palette.TEXT
    }
    setTextColor(fg)
    background = rounded(
        color = fill,
        radiusDp = 999,
        strokeColor = if (primaryWhite && accentOverride == null) 0 else Palette.STROKE,
        strokeWidthDp = 1f
    )
    setPadding(dpi(24), dpi(12), dpi(24), dpi(12))
    isClickable = true
    isFocusable = true
    setOnClickListener { onClick() }
}

fun Context.glassCard(radiusDp: Int = 20, padDp: Int = 16): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rounded(Palette.GLASS, radiusDp, Palette.STROKE, 1f)
    setPadding(dpi(padDp), dpi(padDp), dpi(padDp), dpi(padDp))
}

/**
 * Full-bleed PlayStation 5 atmospheric backdrop view.
 * Renders cosmos gradient, ambient platform/icon glow, PS5 light wave arc,
 * hero/cover artwork wash, and smooth cinema vignettes for crisp foreground text.
 */
class Ps5BackdropView(context: Context) : View(context) {

    private var heroBitmap: Bitmap? = null
    private var accentColor: Int = Palette.PS5_BLUE
    private var glowColor: Int = 0xFF163B88.toInt()

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val srcRect = Rect()
    private val dstRect = RectF()
    private val wavePath = Path()

    fun updateScene(hero: Bitmap?, accent: Int, glow: Int) {
        heroBitmap = hero
        accentColor = accent
        glowColor = glow
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 1. Deep PS5 midnight cosmos base
        val basePaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(
                    0xFF040712.toInt(),
                    blendColor(glowColor, 0xFF070D1F.toInt(), 0.42f),
                    0xFF03050C.toInt()
                ),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, basePaint)

        // 2. Hero artwork full-bleed / right-stage bleed (if available)
        val bmp = heroBitmap
        if (bmp != null && !bmp.isRecycled && bmp.width > 0 && bmp.height > 0) {
            srcRect.set(0, 0, bmp.width, bmp.height)
            // Center-crop into right/upper stage
            val scale = maxOf(w / bmp.width, h / bmp.height)
            val dw = bmp.width * scale
            val dh = bmp.height * scale
            val left = (w - dw) * 0.65f
            val top = (h - dh) * 0.25f
            dstRect.set(left, top, left + dw, top + dh)
            bitmapPaint.alpha = 135
            canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
        }

        // 3. PS5 ambient light aura top-right & subtle curved ribbon
        val auraPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.78f, h * 0.16f, maxOf(w, h) * 0.65f,
                intArrayOf(
                    withAlpha(accentColor, if (bmp != null) 70 else 115),
                    withAlpha(glowColor, 40),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, auraPaint)

        wavePath.reset()
        wavePath.moveTo(w * 0.25f, 0f)
        wavePath.cubicTo(w * 0.55f, h * 0.12f, w * 0.72f, h * 0.34f, w, h * 0.22f)
        wavePath.lineTo(w, 0f)
        wavePath.close()
        wavePaint.shader = LinearGradient(
            w * 0.3f, 0f, w, h * 0.3f,
            withAlpha(Palette.PS5_ICE, 24),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(wavePath, wavePaint)

        // 4. Left & bottom cinema vignettes so PS5 rail & hero text pop cleanly
        val leftScrim = Paint().apply {
            shader = LinearGradient(
                0f, 0f, w * 0.72f, 0f,
                intArrayOf(
                    withAlpha(Palette.BG, 235),
                    withAlpha(Palette.BG, 165),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, leftScrim)

        val bottomScrim = Paint().apply {
            shader = LinearGradient(
                0f, h * 0.32f, 0f, h,
                intArrayOf(
                    Color.TRANSPARENT,
                    withAlpha(Palette.BG, 185),
                    withAlpha(Palette.BG, 248)
                ),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, bottomScrim)

        val topScrim = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, h * 0.24f,
                withAlpha(Palette.BG, 175),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h * 0.24f, topScrim)
    }
}

/** Custom-drawn iconic PS5 3x3 "Game Library" grid icon for the end of the game rail. */
class LibraryGridIconView(context: Context) : View(context) {
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT
        style = Paint.Style.FILL
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val s = minOf(width, height).toFloat()
        if (s <= 0f) return
        val pad = s * 0.26f
        val span = s - pad * 2f
        val cell = span / 3f
        val box = cell * 0.66f
        val r = box * 0.25f
        for (row in 0..2) {
            for (col in 0..2) {
                val left = pad + col * cell + (cell - box) / 2f
                val top = pad + row * cell + (cell - box) / 2f
                dotPaint.alpha = if (row == 2 && col == 2) 150 else 235
                canvas.drawRoundRect(left, top, left + box, top + box, r, r, dotPaint)
            }
        }
    }
}

/** Helper to bind a Game's icon (or generated console art fallback) cleanly to an ImageView. */
fun ImageView.bindGameIcon(game: Game, platform: Platform, targetPx: Int = 384) {
    val real = IconExtractor.loadCachedOrDecode(context, game.iconUri, targetPx)
    if (real != null) {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setImageBitmap(real)
    } else {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setImageBitmap(IconExtractor.buildFallbackArtwork(game, platform, targetPx))
    }
}

/**
 * PS5-quality artwork presentation for library cards, rail tiles and detail views.
 *
 * Renders two layers inside [this] FrameLayout:
 *  1. an ambient platform-tinted bleed of the artwork (never cropped logos, just glow), and
 *  2. the crisp, uncropped logo itself using FIT_CENTER so square/skewed game icons and
 *     transparent PNG logos are framed sharply instead of being cut off by CENTER_CROP.
 */
fun FrameLayout.bindGameIconLayered(game: Game, platform: Platform, targetPx: Int = 512) {
    removeAllViews()
    val bmp = IconExtractor.loadCachedOrDecode(context, game.iconUri, targetPx)
        ?: IconExtractor.loadCachedOrDecode(context, game.heroUri, targetPx)
        ?: IconExtractor.buildFallbackArtwork(game, platform, targetPx)

    // Ambient glow bleed so wide/tall card areas stay PS5-cinematic.
    val ambient = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setImageBitmap(bmp)
        alpha = 0.30f
        setColorFilter(withAlpha(platform.glowColor, 235))
    }
    addView(
        ambient,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    )

    val scrim = View(context).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(withAlpha(platform.accent, 40), withAlpha(Palette.BG, 120))
        )
    }
    addView(
        scrim,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
    )

    val logo = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setImageBitmap(bmp)
        setPadding(context.dpi(6), context.dpi(6), context.dpi(6), context.dpi(6))
    }
    addView(
        logo,
        FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER
        )
    )
}

/** Single-ImageView variant of [bindGameIconLayered] for detail screens. */
fun ImageView.bindGameArtwork(game: Game, platform: Platform, targetPx: Int = 512, crisp: Boolean = false) {
    val bmp = IconExtractor.loadCachedOrDecode(context, game.iconUri, targetPx)
        ?: IconExtractor.loadCachedOrDecode(context, game.heroUri, targetPx)
        ?: IconExtractor.buildFallbackArtwork(game, platform, targetPx)
    scaleType = if (crisp) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
    setImageBitmap(bmp)
    if (crisp) setPadding(context.dpi(6), context.dpi(6), context.dpi(6), context.dpi(6))
}
