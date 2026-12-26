package com.hozorban.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import kotlin.concurrent.thread

class LocationTrackingService : Service() {

    companion object {
        private const val TAG = "Hozorban"
        private const val CHANNEL_ID = "hozorban_location"
        private const val NOTIFICATION_ID = 1001
        private const val INTERVAL_MS = 5 * 60 * 1000L
        // GPS and network listeners are both registered: ignore a fix that arrives too soon after a sent one.
        private const val MIN_SEND_GAP_MS = 4 * 60 * 1000L
        private const val FRESH_LAST_KNOWN_MS = 2 * 60 * 1000L
        private const val ALERT_CHANNEL = "hozorban_alerts_sound_v2"
        // GPS switched off by the employee for this long -> the server records an exit
        private const val MAINTENANCE_MS = 5 * 60 * 1000L
        private const val OVERTIME_PROMPT_GAP_MS = 30 * 60 * 1000L
    }

    private lateinit var locationManager: LocationManager
    private var lastSentAt = 0L
    private var listening = false
    // Defaults to enabled if the server preference cannot be reached (fail-safe).
    private var locationTrackingEnabled = true
    private val handler = Handler(Looper.getMainLooper())
    private var lastUploadFailureNoticeAt = 0L
    private val gpsOffRecoveryLoop = object : Runnable {
        override fun run() {
            if (!isEnabled(LocationManager.GPS_PROVIDER)) checkGpsOffAutoCheckout()
            handler.postDelayed(this, 60_000L)
        }
    }

    private val maintenanceLoop = object : Runnable {
        override fun run() {
            maintenance()
            handler.postDelayed(this, MAINTENANCE_MS)
        }
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            if (!locationTrackingEnabled) return
            val now = System.currentTimeMillis()
            if (now - lastSentAt < MIN_SEND_GAP_MS) return
            lastSentAt = now
            sendLocation(location.latitude, location.longitude, location.accuracy)
        }

        override fun onProviderDisabled(provider: String) {
            // GPS (or all location) switched off while working: warn the manager.
            val gpsOff = provider == LocationManager.GPS_PROVIDER
            val allOff = !isEnabled(LocationManager.GPS_PROVIDER) && !isEnabled(LocationManager.NETWORK_PROVIDER)
            if (gpsOff || allOff) {
                reportIssue("gps_off", "GPS یا موقعیت مکانی گوشی خاموش شد")

            }
        }

        override fun onProviderEnabled(provider: String) {
            // GPS is back: cancel the 10-minute countdown and send a position right away (it also re-enters if an exit was recorded)
            if (locationTrackingEnabled && (isEnabled(LocationManager.GPS_PROVIDER) || isEnabled(LocationManager.NETWORK_PROVIDER))) {
                sendBestKnownLocation()
            }
        }

        @Deprecated("Deprecated in API 29")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private var lastIssueAt = 0L

    private fun isEnabled(provider: String): Boolean =
        try { locationManager.isProviderEnabled(provider) } catch (e: Exception) { false }

    /** Tells the server (-> manager's alert list) that tracking has a problem. At most once per 10 minutes. */
    private fun reportIssue(kind: String, message: String) {
        val now = System.currentTimeMillis()
        if (now - lastIssueAt < 10 * 60 * 1000L) return
        lastIssueAt = now
        val ctx = applicationContext
        thread {
            try {
                val token = SupabaseApi.validToken(ctx) ?: return@thread
                val body = JSONObject().put("p_kind", kind).put("p_message", message)
                SupabaseApi.request("/rest/v1/rpc/report_gps_issue", body.toString(), token)
            } catch (e: Exception) {
                Log.e(TAG, "Could not report issue: ${e.message}")
            }
        }
    }

    private fun checkGpsOffAutoCheckout() {
        val ctx = applicationContext
        thread {
            try {
                val token = SupabaseApi.validToken(ctx) ?: return@thread
                val res = JSONObject(SupabaseApi.request("/rest/v1/rpc/gps_off_auto_checkout", "{}", token))
                if (res.optBoolean("success", false)) {
                    notifyUser(2001, "خروج ثبت شد", "GPS بیش از ۱۰ دقیقه خاموش بود. با روشن‌شدن GPS ورود مجدد ثبت می‌شود.", null)
                }
            } catch (e: Exception) {
                Log.e(TAG, "gps_off_auto_checkout failed: ${e.message}")
            }
        }
    }

    private fun sendBestKnownLocation() {
        if (!locationTrackingEnabled) return
        val last = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { p ->
                try { locationManager.getLastKnownLocation(p) } catch (e: Exception) { null }
            }
            .minByOrNull { it.accuracy }
        if (last != null) {
            lastSentAt = System.currentTimeMillis()
            sendLocation(last.latitude, last.longitude, last.accuracy)
        }
    }

    private fun notifyUser(id: Int, title: String, text: String, intent: PendingIntent?) {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val channel = NotificationChannel(
                    ALERT_CHANNEL, "هشدارهای صوتی حضوربان", NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    setSound(sound, audioAttributes)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 400, 200, 400)
                }
                nm.createNotificationChannel(channel)
            }
            val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, ALERT_CHANNEL)
            else {
                @Suppress("DEPRECATION")
                Notification.Builder(this)
            }
            b.setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.ic_dialog_info).setAutoCancel(true)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                b.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))
                b.setVibrate(longArrayOf(0, 400, 200, 400))
            }
            if (intent != null) b.setContentIntent(intent)
            nm.notify(id, b.build())
        } catch (e: Exception) {
            Log.e(TAG, "notify failed: ${e.message}")
        }
    }

    /**
     * Every 5 minutes: (1) forgotten check-out -> ask about overtime, planned overtime over -> exit,
     * (2) task deadline warnings, (3) new in-app messages -> system notification.
     */
    private fun maintenance() {
        val ctx = applicationContext
        thread {
            try {
                val token = SupabaseApi.validToken(ctx) ?: return@thread
                try {
                    val st = JSONObject(SupabaseApi.request("/rest/v1/rpc/my_shift_status", "{}", token))
                    if (st.optBoolean("open", false)) {
                        if (st.optBoolean("plan_over", false)) {
                            val r = JSONObject(SupabaseApi.request("/rest/v1/rpc/overtime_auto_checkout", "{}", token))
                            if (r.optBoolean("success", false)) {
                                val hours = st.optDouble("plan_hours", 0.0)
                                val message = if (hours > 0.0)
                                    "مدت اضافه‌کاری تمام شد و خروج شما ثبت شد."
                                else
                                    "طبق درخواست شما، خروج در پایان شیفت ثبت شد."
                                notifyUser(2002, "خروج ثبت شد", message, null)
                                stopSelf()
                                return@thread
                            }
                        } else if ((st.optBoolean("prompt_due", false) || st.optBoolean("shift_over", false)) &&
                            st.isNull("plan_hours") &&
                            System.currentTimeMillis() - ctx.getSharedPreferences("hozorban_notif", Context.MODE_PRIVATE)
                                .getLong("last_overtime_prompt_at", 0L) > OVERTIME_PROMPT_GAP_MS) {
                            // Never create a checkout when the employee has not made a decision.
                            // If the app missed the pre-shift reminder, ask again after shift end.
                            ctx.getSharedPreferences("hozorban_notif", Context.MODE_PRIVATE).edit()
                                .putLong("last_overtime_prompt_at", System.currentTimeMillis()).apply()
                            val pi = PendingIntent.getActivity(
                                ctx, 7, Intent(ctx, OvertimeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                            )
                            val ended = st.optBoolean("shift_over", false)
                            val title = if (ended) "تصمیم پایان شیفت لازم است" else "پایان شیفت نزدیک است"
                            val text = if (ended)
                                "شیفت شما تمام شده اما تصمیمی درباره اضافه‌کاری ثبت نشده است. برای ثبت خروج یا اضافه‌کاری وارد شوید."
                            else
                                "شیفت شما تا ۱۵ دقیقه دیگر تمام می‌شود. برای ثبت اضافه‌کاری یا خروج در پایان شیفت تصمیم بگیرید."
                            notifyUser(2003, title, text, pi)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Overtime reminder check failed", e)
                }

                try { SupabaseApi.request("/rest/v1/rpc/process_task_deadlines", "{}", token) } catch (e: Exception) { }

                try {
                    val prefs = ctx.getSharedPreferences("hozorban_notif", Context.MODE_PRIVATE)
                    val seen = prefs.getLong("last_id", -1L)
                    val arr = JSONArray(SupabaseApi.request(
                        "/rest/v1/app_notifications?select=id,title,body&order=id.desc&limit=5", null, token, "GET"))
                    var maxId = seen
                    for (i in 0 until arr.length()) {
                        val o = arr.getJSONObject(i)
                        val id = o.optLong("id")
                        if (id > maxId) maxId = id
                        if (seen >= 0 && id > seen) notifyUser(3000 + (id % 900).toInt(), o.optString("title"), o.optString("body"), null)
                    }
                    if (maxId != seen) prefs.edit().putLong("last_id", maxId).apply()
                } catch (e: Exception) { }
            } catch (e: Exception) {
                Log.e(TAG, "maintenance error: ${e.message}")
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The session (access + refresh token) lives in SupabaseApi's private storage, so the
        // token never expires in the middle of a long shift and is not passed around in Intents.
        if (!SupabaseApi.hasSession(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val notification = createNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed: ${e.message}")
            stopSelf()
            return START_NOT_STICKY
        }

        handler.removeCallbacks(maintenanceLoop)
        // Check the shift immediately; waiting for the first tick can miss a nearby shift end.
        maintenance()
        handler.postDelayed(maintenanceLoop, MAINTENANCE_MS)
        configureLocationTracking()
        return START_STICKY
    }

    /** Fetch the per-employee policy. If the network is unavailable, keep the existing tracking behavior. */
    private fun configureLocationTracking() {
        thread {
            var enabled = true
            try {
                val token = SupabaseApi.validToken(applicationContext)
                if (token != null) {
                    val response = SupabaseApi.request(
                        "/rest/v1/rpc/my_location_tracking_enabled", "{}", token
                    )
                    enabled = response.trim().trim('"').equals("true", ignoreCase = true)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not load location tracking policy; keeping default: ${e.message}")
            }

            handler.post {
                locationTrackingEnabled = enabled
                if (enabled) {
                    startLocationUpdates()
                    handler.removeCallbacks(gpsOffRecoveryLoop)
                    handler.postDelayed(gpsOffRecoveryLoop, 60_000L)
                } else {
                    try { locationManager.removeUpdates(listener) } catch (e: Exception) {}
                    listening = false
                    handler.removeCallbacks(gpsOffRecoveryLoop)
                }
                try {
                    getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, createNotification())
                } catch (e: Exception) {
                    Log.w(TAG, "Could not refresh service notification: ${e.message}")
                }
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "موقعیت‌یابی حضوربان", NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("حضوربان")
            .setContentText(if (locationTrackingEnabled) "موقعیت‌یابی در زمان کاری فعال است." else "یادآورها فعال‌اند؛ موقعیت فقط هنگام ثبت ورود و خروج دریافت می‌شود.")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
    }

    private fun startLocationUpdates() {
        if (!locationTrackingEnabled || listening) return

        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            reportIssue("permission_denied", "دسترسی موقعیت برنامه قطع شده است")
            stopSelf()
            return
        }

        try {
            // Both providers are registered even when one is switched off: the listener starts working again
            // as soon as the employee switches GPS back on (and we are told by onProviderEnabled).
            if (fine) {
                try { locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, INTERVAL_MS, 0f, listener); listening = true } catch (e: Exception) { }
            }
            try { locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, INTERVAL_MS, 0f, listener); listening = true } catch (e: Exception) { }

            if (!listening) {
                Log.e(TAG, "No location provider could be used")
                reportIssue("gps_off", "GPS یا موقعیت مکانی گوشی خاموش است")
                stopSelf()
                return
            }
            if (!isEnabled(LocationManager.GPS_PROVIDER)) {
                reportIssue("gps_off", "GPS گوشی خاموش است")

            }

            // Send something right away instead of waiting a full interval for the first fix.
            val last = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
                .mapNotNull { p ->
                    try { locationManager.getLastKnownLocation(p) } catch (e: SecurityException) { null }
                }
                .filter { System.currentTimeMillis() - it.time < FRESH_LAST_KNOWN_MS }
                .minByOrNull { it.accuracy }
            if (last != null) {
                lastSentAt = System.currentTimeMillis()
                sendLocation(last.latitude, last.longitude, last.accuracy)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Location updates error: ${e.message}")
            stopSelf()
        }
    }

    private fun sendLocation(latitude: Double, longitude: Double, accuracy: Float) {
        thread {
            try {
                // validToken() refreshes the access token when it is close to expiry.
                val token = SupabaseApi.validToken(applicationContext)
                if (token == null) {
                    if (!SupabaseApi.hasSession(applicationContext)) stopSelf() // session revoked / account disabled
                    return@thread
                }

                val body = JSONObject()
                    .put("p_latitude", latitude)
                    .put("p_longitude", longitude)
                    .put("p_accuracy", accuracy.toDouble())

                val response = SupabaseApi.request("/rest/v1/rpc/record_location_ping", body.toString(), token)
                Log.i(TAG, "Location uploaded")

                val res = JSONObject(response)
                when {
                    // left the zone by more than the boundary: the server recorded an exit; keep watching for the return
                    res.optBoolean("auto_exit", false) ->
                        notifyUser(2004, "هشدار خروج از محدوده", "از محدودهٔ کاری خارج شدید و خروج شما ثبت شد. با بازگشت به محدوده، ورود مجدد ثبت می‌شود.", null)
                    res.optBoolean("reentered", false) ->
                        notifyUser(2005, "ورود مجدد ثبت شد", "ورود مجدد شما در برنامهٔ ماهانه ثبت شد.", null)
                    res.optString("reason") == "auto_exited" -> { /* waiting for the employee to come back */ }
                    // The shift is over (checked out elsewhere, or by the admin): stop the service.
                    res.optString("reason") == "no_open_check_in" -> stopSelf()
                }
            } catch (e: SupabaseApi.ApiException) {
                Log.e(TAG, "Upload failed (${e.code}): ${e.message}")
                lastSentAt = 0L
                showUploadFailureIfNeeded(e.message ?: "خطای ارتباط با سرور")
                if (e.code == 401 || e.code == 403) stopSelf()
            } catch (e: Exception) {
                Log.e(TAG, "Location error: ${e.message}")
                lastSentAt = 0L
                showUploadFailureIfNeeded(e.message ?: "خطای نامشخص")
            }
        }
    }

    /** Show a rate-limited warning when a location upload fails. */
    @Synchronized
    private fun showUploadFailureIfNeeded(message: String) {
        val now = System.currentTimeMillis()
        if (now - lastUploadFailureNoticeAt < 15 * 60 * 1000L) return
        lastUploadFailureNoticeAt = now
        notifyUser(
            2006,
            "ثبت موقعیت ناموفق بود",
            "ارسال موقعیت به سرور انجام نشد. اینترنت و دسترسی موقعیت‌یابی را بررسی کنید. جزئیات: $message",
            null
        )
    }

    override fun onDestroy() {

        handler.removeCallbacks(maintenanceLoop)
        try {
            locationManager.removeUpdates(listener)
        } catch (e: Exception) {
        }
        listening = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
