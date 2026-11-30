package com.hozorban.app

import android.Manifest
import android.app.Activity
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
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val locationPermissionCode = 1001
    private val notificationPermissionCode = 1002

    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var loginButton: Button
    private lateinit var logoutButton: Button
    private lateinit var requestsButton: Button
    private lateinit var reportButton: Button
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
        layout.setPadding(dp(20), dp(32), dp(20), dp(32))

        val title = TextView(this)
        title.text = "حضوربان"
        title.textSize = 30f
        title.gravity = Gravity.CENTER

        usernameInput = EditText(this)
        usernameInput.hint = "نام کاربری"
        usernameInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        usernameInput.setSingleLine()

        passwordInput = EditText(this)
        passwordInput.hint = "رمز عبور"
        passwordInput.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        passwordInput.setSingleLine()

        loginButton = Button(this)
        loginButton.text = "ورود به سامانه"

        requestsButton = Button(this)
        requestsButton.text = "مرخصی و مأموریت"

        reportButton = Button(this)
        reportButton.text = "گزارش پایان روز"

        logoutButton = Button(this)
        logoutButton.text = "خروج از حساب"

        checkInButton = Button(this)
        checkInButton.text = "ثبت ورود"

        checkOutButton = Button(this)
        checkOutButton.text = "ثبت خروج"

        locationText = TextView(this)
        locationText.gravity = Gravity.CENTER
        locationText.setPadding(0, dp(12), 0, dp(4))

        statusText = TextView(this)
        statusText.gravity = Gravity.CENTER
        statusText.setPadding(0, dp(8), 0, dp(8))

        layout.addView(title)
        layout.addView(usernameInput)
        layout.addView(passwordInput)
        layout.addView(loginButton)
        layout.addView(checkInButton)
        layout.addView(checkOutButton)
        layout.addView(requestsButton)
        layout.addView(reportButton)
        layout.addView(locationText)
        layout.addView(statusText)
        layout.addView(logoutButton)

        // Scrollable, so the form stays usable in landscape and with the keyboard open.
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(layout)
        setContentView(scroll)

        loginButton.setOnClickListener { login() }
        logoutButton.setOnClickListener { logout() }
        reportButton.setOnClickListener { startActivity(Intent(this, DailyReportActivity::class.java)) }
        requestsButton.setOnClickListener { startActivity(Intent(this, RequestsActivity::class.java)) }
        checkInButton.setOnClickListener { recordAttendance("check_in") }
        checkOutButton.setOnClickListener { recordAttendance("check_out") }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), notificationPermissionCode)
        }

        updateUi()
        if (SupabaseApi.hasSession(this)) resumeSession()
    }

    override fun onDestroy() {
        stopLocationWait()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- UI state

    private fun loggedIn() = SupabaseApi.hasSession(this)

    private fun updateUi() {
        val on = loggedIn()
        usernameInput.visibility = if (on) View.GONE else View.VISIBLE
        passwordInput.visibility = if (on) View.GONE else View.VISIBLE
        loginButton.visibility = if (on) View.GONE else View.VISIBLE
        checkInButton.visibility = if (on) View.VISIBLE else View.GONE
        checkOutButton.visibility = if (on) View.VISIBLE else View.GONE
        requestsButton.visibility = if (on) View.VISIBLE else View.GONE
        reportButton.visibility = if (on) View.VISIBLE else View.GONE
        logoutButton.visibility = if (on) View.VISIBLE else View.GONE
        locationText.visibility = if (on) View.VISIBLE else View.GONE

        if (on) {
            if (statusText.text.isNullOrEmpty()) {
                statusText.text = "وارد شده‌اید: ${SupabaseApi.savedUsername(this) ?: ""}"
            }
        } else {
            statusText.text = "ابتدا وارد سامانه شوید"
            locationText.text = ""
        }
        loginButton.isEnabled = !busy
        checkInButton.isEnabled = !busy
        checkOutButton.isEnabled = !busy
    }

    private fun setBusy(value: Boolean) {
        busy = value
        loginButton.isEnabled = !value
        checkInButton.isEnabled = !value
        checkOutButton.isEnabled = !value
    }

    private fun say(text: String) = runOnUiThread { statusText.text = text }

    // ---------------------------------------------------------------- login / session

    private fun login() {
        val username = usernameInput.text.toString().trim().lowercase()
        val password = passwordInput.text.toString()

        if (username.isEmpty() || password.isEmpty()) {
            statusText.text = "نام کاربری و رمز عبور را وارد کنید."
            return
        }

        hideKeyboard()
        statusText.text = "در حال بررسی اطلاعات..."
        setBusy(true)

        thread {
            try {
                val body = JSONObject()
                    .put("email", "$username@hozorban-login.invalid")
                    .put("password", password)

                val response = SupabaseApi.request("/auth/v1/token?grant_type=password", body.toString(), null)
                val json = JSONObject(response)
                if (json.optString("access_token").isEmpty()) throw Exception("ورود ناموفق بود.")

                SupabaseApi.saveSession(applicationContext, json, username)

                runOnUiThread {
                    passwordInput.setText("")
                    statusText.text = "ورود موفق بود."
                    setBusy(false)
                    updateUi()
                }
                resumeSession()
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "خطا: ${e.message}"
                    setBusy(false)
                }
            }
        }
    }

    private fun logout() {
        stopTracking()
        SupabaseApi.clearSession(this)
        statusText.text = ""
        updateUi()
    }

    /** After login or app start: continue tracking if a check-in is still open. */
    private fun resumeSession() {
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext)
                if (token == null) {
                    // Only a real "session rejected" clears the session; a network error keeps it.
                    runOnUiThread {
                        if (!SupabaseApi.hasSession(this)) {
                            statusText.text = "نشست شما منقضی شده است؛ دوباره وارد شوید."
                        }
                        updateUi()
                    }
                    return@thread
                }

                val response = SupabaseApi.request("/rest/v1/rpc/my_open_check_in", "{}", token)
                val open = response.isNotBlank() && response != "null" && JSONObject(response).optBoolean("open", false)

                runOnUiThread {
                    if (open) {
                        statusText.text = "ورود شما ثبت شده است."
                        startTracking()
                    }
                }
            } catch (e: Exception) {
                // no connection or the SQL function is missing: nothing to resume
            }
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
        if (!hasLocationPermission()) return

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

    private fun hideKeyboard() {
        val manager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        manager.hideSoftInputFromWindow(passwordInput.windowToken, 0)
    }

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