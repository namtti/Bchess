package com.bchess

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object Palette {
    val bg = 0xFF12151C.toInt()
    val card = 0xFF232936.toInt()
    val green = 0xFF4E9A51.toInt()
    val solved = 0xFF2F6B45.toInt()
    val blue = 0xFF3D6FB4.toInt()
    val red = 0xFFA8433F.toInt()
    val gold = 0xFFFFC857.toInt()
    val text = 0xFFF2F4F8.toInt()
    val dim = 0xFF9AA4B5.toInt()
}

fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()

fun Context.shape(color: Int, radius: Int = 14, stroke: Int = 0) = GradientDrawable().apply {
    setColor(color); cornerRadius = dp(radius).toFloat()
    if (stroke != 0) setStroke(dp(3), stroke)
}

fun Context.pressable(color: Int, radius: Int = 14, stroke: Int = 0) =
    RippleDrawable(ColorStateList.valueOf(0x55FFFFFF), shape(color, radius, stroke), null)

fun Context.button(label: String, color: Int = Palette.card, size: Float = 14f, action: () -> Unit) = Button(this).apply {
    text = label; isAllCaps = false; textSize = size; setTextColor(Palette.text)
    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    background = pressable(color); stateListAnimator = null
    minHeight = dp(52); minimumHeight = dp(52); setPadding(dp(6), dp(8), dp(6), dp(8))
    setOnClickListener { action() }
}

/** Buttons side by side with equal width. */
fun Context.row(vararg views: View) = LinearLayout(this).apply {
    for (v in views) addView(v, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
}

fun Context.label(value: String, size: Float = 15f, color: Int = Palette.text) = TextView(this).apply {
    text = value; textSize = size; setTextColor(color); setPadding(dp(4), dp(6), dp(4), dp(6))
}

fun Context.column() = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(dp(8), dp(10), dp(8), dp(16))
}

fun Context.page(content: View) = ScrollView(this).apply {
    setBackgroundColor(Palette.bg); isFillViewport = true; addView(content)
}

fun Context.header(title: String, back: () -> Unit, right: View? = null) = LinearLayout(this).apply {
    gravity = Gravity.CENTER_VERTICAL
    addView(button("←", Palette.bg, 22f, back), LinearLayout.LayoutParams(dp(56), -2))
    addView(label(title, 21f), LinearLayout.LayoutParams(0, -2, 1f))
    if (right != null) addView(right, LinearLayout.LayoutParams(-2, -2))
}
