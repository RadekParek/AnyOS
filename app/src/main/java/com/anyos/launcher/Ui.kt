package com.anyos.launcher

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView

object Palette {
    const val BG = 0xFF0B0F1A.toInt()
    const val CARD = 0xFF131C30.toInt()
    const val CARD_SOFT = 0xFF1A2540.toInt()
    const val STROKE = 0xFF23314F.toInt()
    const val TEXT = 0xFFF3F7FF.toInt()
    const val MUTED = 0xFF8DA2C6.toInt()
    const val ACCENT = 0xFF4C8DFF.toInt()
    const val GOOD = 0xFF4ADE80.toInt()
    const val BAD = 0xFFF87171.toInt()
}

fun Context.dpi(value: Int): Int = (value * resources.displayMetrics.density).toInt()

fun Context.rounded(color: Int, radius: Int = 18, stroke: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dpi(radius).toFloat()
        if (stroke != 0) setStroke(dpi(1), stroke)
    }

fun Context.text(
    value: String,
    size: Float,
    color: Int = Palette.TEXT,
    bold: Boolean = false
): TextView = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    if (bold) setTypeface(typeface, Typeface.BOLD) else setTypeface(typeface, Typeface.NORMAL)
    includeFontPadding = false
    setLineSpacing(dpi(4).toFloat(), 1f)
}

fun Context.actionButton(label: String, filled: Boolean = true, onClick: () -> Unit): TextView =
    TextView(this).apply {
        text = label
        textSize = 13f
        gravity = Gravity.CENTER
        setTextColor(if (filled) Color.WHITE else Palette.TEXT)
        setTypeface(typeface, Typeface.BOLD)
        background = rounded(if (filled) Palette.ACCENT else Palette.CARD_SOFT, 999, if (filled) 0 else Palette.STROKE)
        setPadding(dpi(18), dpi(11), dpi(18), dpi(11))
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

fun Context.cardColumn(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rounded(Palette.CARD, 18, Palette.STROKE)
    setPadding(dpi(16), dpi(16), dpi(16), dpi(16))
}
