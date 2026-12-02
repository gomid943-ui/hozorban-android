package com.hozorban.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Black & gold look shared by all screens. */
object Ui {
    const val BLACK = 0xFF000000.toInt()
    const val PANEL = 0xFF14110A.toInt()
    const val GOLD = 0xFFFFC400.toInt()
    const val GOLD_DARK = 0xFF9A6B00.toInt()
    const val TEXT = 0xFFFFFFFF.toInt()
    const val MUTED = 0xFFB8B0A0.toInt()
    const val ERROR = 0xFFFF6B6B.toInt()
    const val OK = 0xFF7CE07C.toInt()

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun rounded(ctx: Context, fill: Int, stroke: Int, radiusDp: Int = 18, strokeDp: Int = 2): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (stroke != 0) setStroke(dp(ctx, strokeDp), stroke)
        }

    /** Dark panel with glowing gold border (tiles, cards). */
    fun card(ctx: Context): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF2A2210.toInt(), 0xFF0B0904.toInt())
    ).apply {
        cornerRadius = dp(ctx, 18).toFloat()
        setStroke(dp(ctx, 2), GOLD)
    }

    fun goldButton(b: Button) {
        val c = b.context
        b.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFFFD84D.toInt(), 0xFFE0A000.toInt())
        ).apply { cornerRadius = dp(c, 14).toFloat() }
        b.setTextColor(Color.BLACK)
        b.typeface = Typeface.DEFAULT_BOLD
        b.isAllCaps = false
        b.stateListAnimator = null
        val lp = b.layoutParams
        if (lp == null) b.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 8) }
    }

    fun outlineButton(b: Button) {
        val c = b.context
        b.background = rounded(c, 0xFF14110A.toInt(), GOLD, 14, 1)
        b.setTextColor(GOLD)
        b.isAllCaps = false
        b.stateListAnimator = null
    }

    fun field(e: EditText) {
        val c = e.context
        e.background = rounded(c, 0xFF14110A.toInt(), GOLD_DARK, 12, 1)
        e.setTextColor(TEXT)
        e.setHintTextColor(0xFF8A8270.toInt())
        e.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10))
    }

    /**
     * Restyles an already built view tree: gold buttons (outline when it looks like a tab/secondary),
     * dark input fields, light text. Used for the older screens so they match the new look.
     */
    fun skin(v: View) {
        when (v) {
            is Button -> if (v.text.toString().let { it == "بازگشت" || it.startsWith("حذف") || it.startsWith("بروزرسانی") || it.startsWith("به‌روز") }) outlineButton(v) else goldButton(v)
            is EditText -> field(v)
            is TextView -> if (v.currentTextColor == 0xFF000000.toInt() || v.currentTextColor == 0xFF222222.toInt()) v.setTextColor(TEXT)
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) skin(v.getChildAt(i))
    }

    fun title(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text
        textSize = 22f
        setTextColor(GOLD)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(0, dp(ctx, 8), 0, dp(ctx, 12))
    }
}
