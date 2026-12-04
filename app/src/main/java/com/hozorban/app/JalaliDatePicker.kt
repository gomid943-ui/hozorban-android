package com.hozorban.app

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Persian (Shamsi) date field: a button that shows the date and opens a month calendar.
 * [iso] reads and writes a Gregorian "YYYY-MM-DD", so the rest of the code is unchanged.
 */
class JalaliDatePicker(context: Context) : LinearLayout(context) {

    private val button = Button(context)
    private var jy = 0
    private var jm = 0
    private var jd = 0
    private val todayJ: IntArray

    init {
        orientation = VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        val t = ZonedDateTime.now(ZoneOffset.ofHoursMinutes(3, 30)).toLocalDate()
        todayJ = Jalali.fromGregorian(t.year, t.monthValue, t.dayOfMonth)
        jy = todayJ[0]; jm = todayJ[1]; jd = todayJ[2]
        Ui.outlineButton(button)
        button.isAllCaps = false
        button.textSize = 15f
        button.setOnClickListener { showCalendar() }
        addView(button, LayoutParams(LayoutParams.MATCH_PARENT, Ui.dp(context, 48)))
        refresh()
    }

    private fun refresh() {
        button.text = "📅  " + Jalali.faDigits("%d".format(jd)) + " " + Jalali.monthNames[jm - 1] + " " + Jalali.faDigits(jy.toString())
    }

    var iso: String
        get() = Jalali.toIso(jy, jm, jd)
        set(value) {
            val d = LocalDate.parse(value)
            val j = Jalali.fromGregorian(d.year, d.monthValue, d.dayOfMonth)
            jy = j[0]; jm = j[1]; jd = j[2]
            refresh()
        }

    private fun showCalendar() {
        val ctx = context
        var vy = jy
        var vm = jm
        val root = LinearLayout(ctx)
        root.orientation = VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 4))
        val dialog = AlertDialog.Builder(ctx).setView(root).create()

        val head = LinearLayout(ctx)
        head.orientation = HORIZONTAL
        head.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(ctx).apply {
            textSize = 17f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD; setTextColor(Ui.TEXT)
        }
        val prev = TextView(ctx).apply { text = "›"; textSize = 30f; gravity = Gravity.CENTER; setTextColor(Ui.GOLD) }
        val next = TextView(ctx).apply { text = "‹"; textSize = 30f; gravity = Gravity.CENTER; setTextColor(Ui.GOLD) }
        head.addView(prev, LayoutParams(Ui.dp(ctx, 48), Ui.dp(ctx, 44)))
        head.addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        head.addView(next, LayoutParams(Ui.dp(ctx, 48), Ui.dp(ctx, 44)))
        root.addView(head)

        val names = listOf("ش", "ی", "د", "س", "چ", "پ", "ج")
        val wd = LinearLayout(ctx)
        wd.orientation = HORIZONTAL
        names.forEachIndexed { i, n ->
            wd.addView(TextView(ctx).apply {
                text = n; gravity = Gravity.CENTER; textSize = 12f
                setTextColor(if (i == 6) Ui.ERROR else Ui.MUTED)
            }, LayoutParams(0, Ui.dp(ctx, 28), 1f))
        }
        root.addView(wd)

        val grid = LinearLayout(ctx)
        grid.orientation = VERTICAL
        root.addView(grid)

        fun draw() {
            title.text = Jalali.monthNames[vm - 1] + " " + Jalali.faDigits(vy.toString())
            grid.removeAllViews()
            val count = Jalali.daysInMonth(vy, vm)
            val firstDow = LocalDate.parse(Jalali.toIso(vy, vm, 1)).dayOfWeek.value
            val lead = (firstDow + 1) % 7   // Saturday = 0
            var day = 1
            var cell = 0
            while (day <= count) {
                val row = LinearLayout(ctx)
                row.orientation = HORIZONTAL
                for (col in 0 until 7) {
                    val d = if (cell >= lead && day <= count) day++ else 0
                    cell++
                    val tv = TextView(ctx).apply {
                        gravity = Gravity.CENTER; textSize = 15f
                        if (d > 0) {
                            text = Jalali.faDigits(d.toString())
                            setTextColor(if (col == 6) Ui.ERROR else Ui.TEXT)
                            val selected = vy == jy && vm == jm && d == jd
                            val today = vy == todayJ[0] && vm == todayJ[1] && d == todayJ[2]
                            if (selected) {
                                background = Ui.circle(ctx, 0xFFF0C24A.toInt()); setTextColor(Ui.BLACK); typeface = Typeface.DEFAULT_BOLD
                            } else if (today) {
                                background = Ui.rounded(ctx, 0, Ui.GOLD, 20, 2)
                            }
                            setOnClickListener {
                                jy = vy; jm = vm; jd = d
                                refresh()
                                dialog.dismiss()
                                onChange?.invoke()
                            }
                        }
                    }
                    row.addView(tv, LayoutParams(0, Ui.dp(ctx, 42), 1f))
                }
                grid.addView(row)
            }
        }
        prev.setOnClickListener { vm--; if (vm < 1) { vm = 12; vy-- }; draw() }
        next.setOnClickListener { vm++; if (vm > 12) { vm = 1; vy++ }; draw() }
        draw()

        val foot = LinearLayout(ctx)
        foot.orientation = HORIZONTAL
        foot.gravity = Gravity.CENTER
        val todayBtn = Button(ctx).apply { text = "امروز" }
        Ui.outlineButton(todayBtn)
        todayBtn.setOnClickListener {
            jy = todayJ[0]; jm = todayJ[1]; jd = todayJ[2]
            refresh(); dialog.dismiss(); onChange?.invoke()
        }
        foot.addView(todayBtn, LayoutParams(0, Ui.dp(ctx, 44), 1f).apply { topMargin = Ui.dp(ctx, 8) })
        root.addView(foot)
        dialog.show()
    }

    /** Optional callback after the user picked a date. */
    var onChange: (() -> Unit)? = null
}
