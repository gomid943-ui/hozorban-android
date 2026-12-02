package com.hozorban.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.util.Log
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
    }

    private lateinit var locationManager: LocationManager
    private var lastSentAt = 0L
    private var listening = false

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val now = System.currentTimeMillis()
            if (now - lastSentAt < MIN_SEND_GAP_MS) return
            lastSentAt = now
            sendLocation(location.latitude, location.longitude, location.accuracy)
        }

        override fun onProviderDisabled(provider: String) {
            // GPS (or all location) switched off while working: warn the manager.
            val gpsOff = provider == LocationManager.GPS_PROVIDER
            val allOff = !isEnabled(LocationManager.GPS_PROVIDER) && !isEnabled(LocationManager.NETWORK_PROVIDER)
            if (gpsOff || allOff) reportIssue("gps_off", "GPS یا موقعیت مکانی گوشی خاموش شد")
        }
        override fun onProviderEnabled(provider: String) {}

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

        startLocationUpdates()
        return START_NOT_STICKY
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
            .setContentText("موقعیت‌یابی در زمان کاری فعال است.")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .build()
    }

    private fun startLocationUpdates() {
        if (listening) return

        val fine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            reportIssue("permission_denied", "دسترسی موقعیت برنامه قطع شده است")
            stopSelf()
            return
        }

        try {
            // GPS needs the fine permission; the network provider works indoors and with coarse only.
            if (fine && locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, INTERVAL_MS, 0f, listener)
                listening = true
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, INTERVAL_MS, 0f, listener)
                listening = true
            }

            if (!listening) {
                Log.e(TAG, "No location provider is enabled")
                reportIssue("gps_off", "GPS یا موقعیت مکانی گوشی خاموش است")
                stopSelf()
                return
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

                // The shift is over (checked out elsewhere, or by the admin): stop the service.
                if (JSONObject(response).optString("reason") == "no_open_check_in") stopSelf()
            } catch (e: SupabaseApi.ApiException) {
                Log.e(TAG, "Upload failed (${e.code}): ${e.message}")
                if (e.code == 401 || e.code == 403) stopSelf()
            } catch (e: Exception) {
                Log.e(TAG, "Location error: ${e.message}")
            }
        }
    }

    override fun onDestroy() {
        try {
            locationManager.removeUpdates(listener)
        } catch (e: Exception) {
        }
        listening = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
