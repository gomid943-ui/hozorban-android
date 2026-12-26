package com.hozorban.app

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import kotlin.concurrent.thread

class AttendanceActivity : Activity() {

    private val locationPermissionCode = 1001

    private lateinit var checkInButton: Button
    private lateinit var checkOutButton: Button
    private lateinit var statusText: TextView
    private lateinit var locationText: TextView
    private lateinit var locationManager: LocationManager

    private val handler = Handler(Looper.getMainLooper())
    private val activeListeners = mutableListOf<LocationListener>()
    private var pendingEvent: String? = null
    private var busy = false

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.gravity = Gravity.CENTER_HORIZONTAL
        layout.layoutDirection = View.LAYOUT_DIRECTION_RTL
        layout.setPadding(dp(20), dp(28), dp(20), dp(28))

        layout.addView(Ui.title(this, "ثبت ورود و خروج"))

        checkInButton = Button(this).apply { text = "ثبت ورود"; textSize = 20f }
        checkOutButton = Button(this).apply { text = "ثبت خروج"; textSize = 20f }
        val lp = { LinearLayout.LayoutParams(-1, dp(72)).apply { topMargin = dp(14) } }
        layout.addView(checkInButton, lp())
        layout.addView(checkOutButton, lp())

        locationText = TextView(this)
        locationText.gravity = Gravity.CENTER
        locationText.setTextColor(Ui.MUTED)
        locationText.setPadding(0, dp(18), 0, dp(4))

        statusText = TextView(this)
        statusText.gravity = Gravity.CENTER
        statusText.setTextColor(Ui.TEXT)
        statusText.setPadding(0, dp(8), 0, dp(8))

        val back = Button(this).apply { text = "بازگشت" }
        back.setOnClickListener { finish() }

        layout.addView(locationText)
        layout.addView(statusText)
        layout.addView(back)

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(layout)
        setContentView(scroll)
        Ui.skin(scroll)
        Ui.outlineButton(checkOutButton)

        checkInButton.setOnClickListener { recordAttendance("check_in") }
        checkOutButton.setOnClickListener { recordAttendance("check_out") }

        statusText.text = "وارد شده‌اید: ${SupabaseApi.savedUsername(this) ?: ""}"
        if (SupabaseApi.hasSession(this)) resumeSession()
    }

    override fun onDestroy() {
        stopLocationWait()
        super.onDestroy()
    }

    private fun loggedIn() = SupabaseApi.hasSession(this)

    private fun updateUi() {
        checkInButton.isEnabled = !busy
        checkOutButton.isEnabled = !busy
    }

    private fun setBusy(value: Boolean) {
        busy = value
        checkInButton.isEnabled = !value
        checkOutButton.isEnabled = !value
    }

    /** Continue tracking if a check-in is still open. */
    private fun resumeSession() {
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: return@thread
                val response = SupabaseApi.request("/rest/v1/rpc/my_open_check_in", "{}", token)
                val open = response.isNotBlank() && response != "null" && JSONObject(response).optBoolean("open", false)
                runOnUiThread {
                    if (open) {
                        statusText.text = "ورود شما ثبت شده است."
                        startTracking()
                        checkOvertime(token)
                    }
                }
            } catch (e: Exception) {
            }
        }
    }

    /** Shift over and still checked in: ask whether the employee stays for overtime. */
    private fun checkOvertime(token: String) {
        thread {
            try {
                val st = JSONObject(SupabaseApi.request("/rest/v1/rpc/my_shift_status", "{}", token))
                if ((st.optBoolean("prompt_due", false) || st.optBoolean("shift_over", false)) && st.isNull("plan_hours")) {
                    val ended = st.optBoolean("shift_over", false)
                    val title = if (ended) "تصمیم پایان شیفت لازم است" else "پایان شیفت نزدیک است"
                    val message = if (ended)
                        "شیفت شما تمام شده اما تصمیمی درباره اضافه‌کاری ثبت نشده است. برای ثبت خروج یا اضافه‌کاری روی اعلان بزنید."
                    else
                        "شیفت شما تا ۱۵ دقیقه دیگر تمام می‌شود. برای ثبت اضافه‌کاری یا خروج در پایان شیفت تصمیم بگیرید."
                    showOvertimeNotification(title, message)
                }
            } catch (e: Exception) {
            }
        }
    }

    /** Post a real Android notification; tapping it opens the overtime decision screen. */
    private fun showOvertimeNotification(title: String, message: String) {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            val channelId = "hozorban_alerts"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(NotificationChannel(channelId, "هشدارهای حضوربان", NotificationManager.IMPORTANCE_HIGH))
            }
            val pending = PendingIntent.getActivity(this, 7, Intent(this, OvertimeActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, channelId) else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            manager.notify(2003, builder.setContentTitle(title).setContentText(message)
                .setStyle(Notification.BigTextStyle().bigText(message))
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentIntent(pending).setAutoCancel(true).build())
        } catch (e: Exception) {
            statusText.text = "نمایش اعلان پایان شیفت ناموفق بود: " + e.message
        }
    }

    // ---------------------------------------------------------------- location

    private fun hasLocationPermission(): Boolean =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun stopLocationWait() {
        handler.removeCallbacksAndMessages(null)
        for (l in activeListeners) {
            try { locationManager.removeUpdates(l) } catch (e: Exception) {}
        }
        activeListeners.clear()
    }

    /** One fresh fix from GPS and/or the network provider (whichever answers first), with a timeout. */
    @Suppress("DEPRECATION", "MissingPermission")
    private fun fetchLocation(onResult: (Location?) -> Unit) {
        stopLocationWait()

        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter {
                try { locationManager.isProviderEnabled(it) } catch (e: Exception) { false }
            }

        if (providers.isEmpty()) {
            onResult(null)
            return
        }

        var done = false
        fun deliver(location: Location?) {
            if (done) return
            done = true
            stopLocationWait()
            onResult(location)
        }

        locationText.text = "در حال دریافت موقعیت..."

        for (provider in providers) {
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) = deliver(location)
                override fun onProviderDisabled(provider: String) {}
                override fun onProviderEnabled(provider: String) {}
                @Deprecated("Deprecated in API 29")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            }
            activeListeners.add(listener)
            try {
                locationManager.requestSingleUpdate(provider, listener, Looper.getMainLooper())
            } catch (e: Exception) {
                // this provider is not usable (e.g. GPS without the fine permission); the other may be
            }
        }

        // After 20 s fall back to a recent cached position instead of waiting for ever (indoors GPS can stall).
        handler.postDelayed({
            val cached = providers
                .mapNotNull { p -> try { locationManager.getLastKnownLocation(p) } catch (e: Exception) { null } }
                .filter { System.currentTimeMillis() - it.time < 2 * 60 * 1000L }
                .minByOrNull { it.accuracy }
            deliver(cached)
        }, 20_000L)
    }

    // ---------------------------------------------------------------- tracking service

    private fun startTracking() {
        // Start the service for shift reminders even when this employee has continuous GPS disabled.
        // The service fetches the per-employee policy before registering any location listener.
        // Without the notification permission the foreground service still runs (the notification is just hidden).
        val intent = Intent(this, LocationTrackingService::class.java)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
        } catch (e: Exception) {
            statusText.text = "شروع موقعیت‌یابی ناموفق بود: ${e.message}"
        }
    }

    private fun stopTracking() {
        stopService(Intent(this, LocationTrackingService::class.java))
    }

    // ---------------------------------------------------------------- attendance

    private fun recordAttendance(eventType: String) {
        if (busy) return
        if (!loggedIn()) {
            statusText.text = "ابتدا وارد سامانه شوید."
            return
        }

        if (!hasLocationPermission()) {
            pendingEvent = eventType
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                locationPermissionCode
            )
            return
        }

        setBusy(true)
        statusText.text = "در حال دریافت موقعیت..."

        fetchLocation { location ->
            if (location == null) {
                locationText.text = "موقعیت مکانی دریافت نشد."
                statusText.text = "GPS را روشن کنید (ترجیحاً در فضای باز) و دوباره تلاش کنید."
                setBusy(false)
                return@fetchLocation
            }

            locationText.text = "عرض: ${"%.6f".format(java.util.Locale.US, location.latitude)}\n" +
                "طول: ${"%.6f".format(java.util.Locale.US, location.longitude)}"
            statusText.text = "در حال ثبت تردد..."
            sendAttendance(eventType, location)
        }
    }

    private fun sendAttendance(eventType: String, location: Location) {
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext)
                    ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")

                val body = JSONObject()
                    .put("p_event_type", eventType)
                    .put("p_latitude", location.latitude)
                    .put("p_longitude", location.longitude)

                val response = SupabaseApi.request("/rest/v1/rpc/record_attendance", body.toString(), token)

                // Same check as the web app: the server must answer { "success": true }.
                val ok = try { JSONObject(response).optBoolean("success", false) } catch (e: Exception) { false }
                if (!ok) throw Exception("پاسخ ثبت تردد معتبر نیست.")

                runOnUiThread {
                    if (eventType == "check_in") {
                        statusText.text = "ورود ثبت شد. موقعیت‌یابی تا ثبت خروج فعال است."
                        startTracking()
                    } else {
                        stopTracking()
                        statusText.text = "خروج ثبت شد. موقعیت‌یابی متوقف شد."
                    }
                    setBusy(false)
                    updateUi()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "خطا در ثبت تردد: ${e.message}"
                    setBusy(false)
                    updateUi()
                }
            }
        }
    }

    // ---------------------------------------------------------------- misc

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == locationPermissionCode) {
            val event = pendingEvent
            pendingEvent = null
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) {
                if (event != null) recordAttendance(event)
            } else {
                locationText.text = "اجازه دسترسی به موقعیت داده نشد."
                statusText.text = "برای ثبت تردد، دسترسی موقعیت را در تنظیمات برنامه فعال کنید."
            }
        }
    }
}
