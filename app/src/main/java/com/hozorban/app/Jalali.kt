package com.hozorban.app

/** Persian (Jalali) <-> Gregorian conversion. The server keeps Gregorian dates. */
object Jalali {

    val monthNames = arrayOf(
        "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"
    )

    private fun isGregorianLeap(y: Int) = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0

    /** Returns [year, month, day] (Gregorian). */
    fun toGregorian(jyIn: Int, jm: Int, jd: Int): IntArray {
        val jy = jyIn + 1595
        var days = -355668 + 365 * jy + (jy / 33) * 8 + ((jy % 33) + 3) / 4 + jd +
            (if (jm < 7) (jm - 1) * 31 else (jm - 7) * 30 + 186)
        var gy = 400 * (days / 146097)
        days %= 146097
        if (days > 36524) {
            days--
            gy += 100 * (days / 36524)
            days %= 36524
            if (days >= 365) days++
        }
        gy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            gy += (days - 1) / 365
            days = (days - 1) % 365
        }
        var gd = days + 1
        val sal = intArrayOf(0, 31, if (isGregorianLeap(gy)) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        var gm = 0
        while (gm < 13 && gd > sal[gm]) {
            gd -= sal[gm]
            gm++
        }
        return intArrayOf(gy, gm, gd)
    }

    /** Returns [year, month, day] (Jalali). */
    fun fromGregorian(gy: Int, gm: Int, gd: Int): IntArray {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + 365 * gy + (gy2 + 3) / 4 - (gy2 + 99) / 100 + (gy2 + 399) / 400 + gd + gdm[gm - 1]
        var jy = -1595 + 33 * (days / 12053)
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        val jm: Int
        val jd: Int
        if (days < 186) {
            jm = 1 + days / 31
            jd = 1 + days % 31
        } else {
            jm = 7 + (days - 186) / 30
            jd = 1 + (days - 186) % 30
        }
        return intArrayOf(jy, jm, jd)
    }

    fun daysInMonth(jy: Int, jm: Int): Int = when {
        jm <= 6 -> 31
        jm <= 11 -> 30
        else -> {
            // Esfand has 30 days only in a leap year: day 30 must survive a round trip.
            val g = toGregorian(jy, 12, 30)
            val back = fromGregorian(g[0], g[1], g[2])
            if (back[0] == jy && back[1] == 12 && back[2] == 30) 30 else 29
        }
    }

    fun toIso(jy: Int, jm: Int, jd: Int): String {
        val g = toGregorian(jy, jm, jd)
        // Locale.US: with a Persian phone language plain format() would write Persian digits, which the database rejects
        return "%04d-%02d-%02d".format(java.util.Locale.US, g[0], g[1], g[2])
    }

    /** "2026-12-01" -> "۱۴۰۵/۰۹/۱۰" */
    fun isoToText(iso: String?): String {
        if (iso.isNullOrEmpty() || iso.length < 10) return "—"
        return try {
            val p = iso.substring(0, 10).split("-").map { it.toInt() }
            val j = fromGregorian(p[0], p[1], p[2])
            faDigits("%04d/%02d/%02d".format(j[0], j[1], j[2]))
        } catch (e: Exception) {
            iso
        }
    }

    fun faDigits(text: String): String {
        val sb = StringBuilder()
        for (ch in text) sb.append(if (ch in '0'..'9') ('۰' + (ch - '0')) else ch)
        return sb.toString()
    }

    /** Persian / Arabic digits -> Latin digits (for numbers typed by the user). */
    fun faDigitsToEn(text: String): String {
        val sb = StringBuilder()
        for (ch in text) {
            sb.append(when (ch) {
                in '۰'..'۹' -> '0' + (ch - '۰')
                in '٠'..'٩' -> '0' + (ch - '٠')
                else -> ch
            })
        }
        return sb.toString()
    }
}
