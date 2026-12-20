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

/**
 * Modern light look (rounded white cards, dark gold header, soft gray background) shared by all screens.
 * The old constant names are kept so the older screens flip to the new look automatically:
 * GOLD = accent for titles/borders, GOLD_DARK = soft border gray, TEXT = main text, MUTED = secondary text.
 */
object Ui {
    const val BLACK = 0xFF000000.toInt()          // logo background and text on gold buttons
    const val BG = 0xFF070707.toInt()             // deep black page background
    const val PANEL = 0xFF151515.toInt()          // elevated charcoal cards
    const val BRAND = 0xFF030303.toInt()          // premium black header
    const val BRAND2 = 0xFF171717.toInt()
    const val GOLD = 0xFFC6A64B.toInt()           // restrained champagne-gold accent
    const val GOLD_BRIGHT = 0xFFE8CF83.toInt()    // luminous gold highlights
    const val GOLD_DARK = 0xFF39352A.toInt()      // dark gold field border
    const val LINE = 0xFF292929.toInt()
    const val TEXT = 0xFFF4F1E8.toInt()           // warm off-white text
    const val MUTED = 0xFF9B978D.toInt()
    const val ERROR = 0xFFD6403A.toInt()
    const val OK = 0xFF15966A.toInt()

    fun dp(ctx: Context, v: Int) = (v * ctx.resources.displayMetrics.density).toInt()

    fun rounded(ctx: Context, fill: Int, stroke: Int, radiusDp: Int = 18, strokeDp: Int = 2): GradientDrawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (stroke != 0) setStroke(dp(ctx, strokeDp), stroke)
        }

    /** White rounded card with a hairline border (tiles, list items). */
    fun card(ctx: Context): GradientDrawable = rounded(ctx, PANEL, LINE, 22, 1)

    /** Dark gold-tinted banner used behind the greeting / screen title. */
    fun banner(ctx: Context, bottomRadiusDp: Int = 28): GradientDrawable = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(BRAND, BRAND2)
    ).apply {
        val r = dp(ctx, bottomRadiusDp).toFloat()
        cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
    }

    fun circle(ctx: Context, color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    /** Round icon (emoji) used on the home tiles. */
    fun iconBadge(ctx: Context, emoji: String, bg: Int, sizeDp: Int = 54): TextView = TextView(ctx).apply {
        text = emoji
        textSize = 24f
        setTextColor(GOLD_BRIGHT)
        gravity = Gravity.CENTER
        background = circle(ctx, 0xFF24221D.toInt())
        layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp)).apply { gravity = Gravity.CENTER_HORIZONTAL }
    }

    fun goldButton(b: Button) {
        val c = b.context
        b.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFFF2D77B.toInt(), 0xFFB68A2E.toInt())
        ).apply { cornerRadius = dp(c, 14).toFloat() }
        b.setTextColor(BLACK)
        b.typeface = Typeface.DEFAULT_BOLD
        b.isAllCaps = false
        b.stateListAnimator = null
        val lp = b.layoutParams
        if (lp == null) b.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 8) }
    }

    fun outlineButton(b: Button) {
        val c = b.context
        b.background = rounded(c, 0xFF202020.toInt(), GOLD_DARK, 14, 1)
        b.setTextColor(TEXT)
        b.isAllCaps = false
        b.stateListAnimator = null
    }

    fun dangerButton(b: Button) {
        val c = b.context
        b.background = rounded(c, 0xFF2A1716.toInt(), 0xFF63302D.toInt(), 14, 1)
        b.setTextColor(ERROR)
        b.isAllCaps = false
        b.stateListAnimator = null
    }

    fun field(e: EditText) {
        val c = e.context
        e.background = rounded(c, 0xFF1D1D1D.toInt(), GOLD_DARK, 12, 1)
        e.setTextColor(TEXT)
        e.setHintTextColor(0xFF88847B.toInt())
        e.setPadding(dp(c, 14), dp(c, 10), dp(c, 14), dp(c, 10))
    }

    /**
     * Restyles an already built view tree: gold buttons (outline when it looks like a tab/secondary),
     * light input fields, dark text. Used for the older screens so they match the new look.
     */
    fun skin(v: View) {
        when (v) {
            is Button -> if (v.text.toString().let { it == "بازگشت" || it.startsWith("حذف") || it.startsWith("بروزرسانی") || it.startsWith("به‌روز") }) outlineButton(v) else goldButton(v)
            is EditText -> field(v)
            is TextView -> if (v.currentTextColor == 0xFF000000.toInt() || v.currentTextColor == 0xFF222222.toInt() || v.currentTextColor == 0xFFFFFFFF.toInt()) v.setTextColor(TEXT)
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) skin(v.getChildAt(i))
    }

    fun title(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text
        textSize = 22f
        setTextColor(TEXT)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(0, dp(ctx, 8), 0, dp(ctx, 12))
    }

    /** Dark banner with a back arrow and the screen title (for the screens that were rebuilt). */
    fun header(ctx: Context, title: String, onBack: () -> Unit): View {
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.layoutDirection = View.LAYOUT_DIRECTION_RTL
        row.background = banner(ctx, 24)
        row.setPadding(dp(ctx, 16), dp(ctx, 26), dp(ctx, 16), dp(ctx, 22))
        row.addView(TextView(ctx).apply {
            text = "‹"; textSize = 30f; setTextColor(GOLD_BRIGHT); setPadding(dp(ctx, 6), 0, dp(ctx, 14), dp(ctx, 4))
            setOnClickListener { onBack() }
        })
        row.addView(TextView(ctx).apply {
            text = title; textSize = 19f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        })
        return row
    }

    fun label(ctx: Context, text: String) = TextView(ctx).apply {
        this.text = text
        setTextColor(MUTED)
        textSize = 13f
        setPadding(dp(ctx, 4), dp(ctx, 12), 0, dp(ctx, 4))
    }
}
