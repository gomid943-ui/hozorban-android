package com.hozorban.app

import android.content.Context
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Day / month / year selectors for a Persian date. [iso] reads and writes a Gregorian "YYYY-MM-DD". */
class JalaliDatePicker(context: Context) : LinearLayout(context) {

    private val daySpinner = Spinner(context)
    private val monthSpinner = Spinner(context)
    private val yearSpinner = Spinner(context)
    private var years: List<Int> = emptyList()
    private var rebuilding = false

    init {
        orientation = HORIZONTAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        val lp = { LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f) }
        addView(daySpinner, lp())
        addView(monthSpinner, lp())
        addView(yearSpinner, lp())

        val tehranToday = ZonedDateTime.now(ZoneOffset.ofHoursMinutes(3, 30)).toLocalDate()
        val j = Jalali.fromGregorian(tehranToday.year, tehranToday.monthValue, tehranToday.dayOfMonth)

        years = (j[0] - 1..j[0] + 1).toList()
        yearSpinner.adapter = adapter(years.map { Jalali.faDigits(it.toString()) })
        monthSpinner.adapter = adapter(Jalali.monthNames.toList())

        yearSpinner.setSelection(years.indexOf(j[0]))
        monthSpinner.setSelection(j[1] - 1)
        rebuildDays(j[2])

        val onChange = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (!rebuilding) rebuildDays(null)
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        monthSpinner.onItemSelectedListener = onChange
        yearSpinner.onItemSelectedListener = onChange
    }

    private fun adapter(items: List<String>) =
        ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, items)

    private fun currentYear() = years[yearSpinner.selectedItemPosition.coerceAtLeast(0)]

    /** Month length changes with month and year, so the day list is rebuilt and the chosen day kept. */
    private fun rebuildDays(wantedDay: Int?) {
        rebuilding = true
        val count = Jalali.daysInMonth(currentYear(), monthSpinner.selectedItemPosition + 1)
        val keep = ((wantedDay ?: (daySpinner.selectedItemPosition + 1)).coerceIn(1, count))
        daySpinner.adapter = adapter((1..count).map { Jalali.faDigits(it.toString()) })
        daySpinner.setSelection(keep - 1)
        rebuilding = false
    }

    var iso: String
        get() = Jalali.toIso(
            currentYear(),
            monthSpinner.selectedItemPosition + 1,
            daySpinner.selectedItemPosition + 1
        )
        set(value) {
            val d = LocalDate.parse(value)
            val j = Jalali.fromGregorian(d.year, d.monthValue, d.dayOfMonth)
            if (j[0] !in years) return
            rebuilding = true
            yearSpinner.setSelection(years.indexOf(j[0]))
            monthSpinner.setSelection(j[1] - 1)
            rebuilding = false
            rebuildDays(j[2])
        }
}
