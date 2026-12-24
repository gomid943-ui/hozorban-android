package com.hozorban.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class JalaliTest {
    @Test fun convertsKnownJalaliDateToGregorian() {
        assertArrayEquals(intArrayOf(2026, 12, 1), Jalali.toGregorian(1405, 9, 10))
        assertArrayEquals(intArrayOf(2026, 12, 24), Jalali.toGregorian(1405, 10, 3))
    }

    @Test fun gregorianAndJalaliConversionsRoundTrip() {
        val gregorian = Jalali.toGregorian(1405, 10, 3)
        assertArrayEquals(intArrayOf(1405, 10, 3), Jalali.fromGregorian(gregorian[0], gregorian[1], gregorian[2]))
    }

    @Test fun formatsIsoDatesWithPersianDigits() {
        assertEquals("۱۴۰۵/۱۰/۰۳", Jalali.isoToText("2026-12-24"))
        assertEquals("2026-12-24", Jalali.toIso(1405, 10, 3))
    }

    @Test fun convertsPersianAndArabicDigitsToLatin() {
        assertEquals("1405/10/03", Jalali.faDigitsToEn("۱۴۰۵/۱۰/۰۳"))
        assertEquals("2026-12-24", Jalali.faDigitsToEn("٢٠٢٦-١٢-٢٤"))
    }

    @Test fun handlesMissingIsoDate() {
        assertEquals("—", Jalali.isoToText(null))
        assertEquals("—", Jalali.isoToText(""))
    }
}
