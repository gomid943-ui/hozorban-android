package com.hozorban.app

import android.app.Service
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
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
import android.Manifest
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject
import kotlin.concurrent.thread

class LocationTrackingService : Service() {

    private val supabaseUrl =
        "https://uvwymekwjcuvfdnestnp.supabase.co"

    private val supabaseKey =
        "sb_publishable_QT-QJeev0Y7uXCyrPY7Zbw_-CrRsgew"

    private val channelId = "hozorban_location"
    private val notificationId = 1001

    private lateinit var locationManager: LocationManager

    private var accessToken = ""

    private val listener = object : LocationListener {

        override fun onLocationChanged(location: Location) {
            sendLocation(
                location.latitude,
                location.longitude,
                location.accuracy
            )
        }

        override fun onProviderDisabled(provider: String) {}

        override fun onProviderEnabled(provider: String) {}

        @Deprecated("Deprecated")
        override fun onStatusChanged(
            provider: String?,
            status: Int,
            extras: Bundle?
        ) {}
    }

    override fun onCreate() {
        super.onCreate()

        locationManager =
            getSystemService(Context.LOCATION_SERVICE) as LocationManager

        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        accessToken = intent?.getStringExtra("access_token") ?: ""

        if (accessToken.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = createNotification()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(notificationId, notification)
        }

        startLocationUpdates()

        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "موقعیت‌یابی حضوربان",
                NotificationManager.IMPORTANCE_LOW
            )

            val manager =
                getSystemService(NotificationManager::class.java)

            manager.createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setContentTitle("حضوربان")
                .setContentText("موقعیت‌یابی در زمان کاری فعال است.")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("حضوربان")
                .setContentText("موقعیت‌یابی در زمان کاری فعال است.")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .build()
        }
    }

    private fun startLocationUpdates() {

        val fineGranted =
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

        val coarseGranted =
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

        if (!fineGranted && !coarseGranted) {
            stopSelf()
            return
        }

        try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                300000L,
                0f,
                listener
            )
        } catch (e: Exception) {
            android.util.Log.e(
                "Hozorban",
                "GPS error: ${e.message}"
            )
            stopSelf()
        }
    }

    private fun sendLocation(
        latitude: Double,
        longitude: Double,
        accuracy: Float
    ) {

        thread {

            var connection: HttpURLConnection? = null

            try {

                val body = JSONObject()
                body.put("p_latitude", latitude)
                body.put("p_longitude", longitude)
                body.put("p_accuracy", accuracy.toDouble())

                connection =
                    URL("$supabaseUrl/rest/v1/rpc/record_location_ping")
                        .openConnection() as HttpURLConnection

                connection.requestMethod = "POST"
                connection.connectTimeout = 15000
                connection.readTimeout = 15000

                connection.setRequestProperty(
                    "apikey",
                    supabaseKey
                )

                connection.setRequestProperty(
                    "Authorization",
                    "Bearer $accessToken"
                )

                connection.setRequestProperty(
                    "Content-Type",
                    "application/json"
                )

                connection.doOutput = true

                connection.outputStream.use {
                    it.write(
                        body.toString().toByteArray(Charsets.UTF_8)
                    )
                }

                val responseCode = connection.responseCode

                android.util.Log.i(
                    "Hozorban",
                    "Location upload response: $responseCode"
                )

                if (responseCode !in 200..299) {
                    android.util.Log.e(
                        "Hozorban",
                        "Upload failed: $responseCode"
                    )
                }

            } catch (e: Exception) {

                android.util.Log.e(
                    "Hozorban",
                    "Location error: ${e.message}"
                )

            } finally {
                connection?.disconnect()
            }
        }
    }

    override fun onDestroy() {
        try {
            locationManager.removeUpdates(listener)
        } catch (e: Exception) {
        }

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}