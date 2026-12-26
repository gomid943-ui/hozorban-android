package com.hozorban.app

import android.app.Application
import java.util.Locale

/**
 * Numbers and dates that go to the server must always use Latin digits. With a Persian phone language,
 * String.format("%02d") would write Persian digits and the database rejects them (leave / mission requests failed).
 * The screen still shows Persian digits: Jalali.faDigits() converts them for display only.
 */
class HozorbanApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Locale.setDefault(Locale.Category.FORMAT, Locale.US)

        // Shift reminders run independently from the GPS/location foreground service.
        ShiftReminderScheduler.schedule(this)
    }
}
