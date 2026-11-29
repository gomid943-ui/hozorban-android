package com.hozorban.app

import android.Manifest
import android.app.Activity
import android.os.Bundle
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.content.Context
import android.widget.*
import android.view.Gravity
import android.graphics.Color

class MainActivity : Activity() {

    private lateinit var locationManager: LocationManager
    private lateinit var locationText: TextView

    private val locationPermissionCode = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.gravity = Gravity.CENTER
        layout.setPadding(40, 40, 40, 40)
        layout.setBackgroundColor(Color.rgb(245, 247, 250))

        val title = TextView(this)
        title.text = "حضوربان"
        title.textSize = 30f
        title.setTextColor(Color.rgb(20, 90, 160))
        title.gravity = Gravity.CENTER

        val subtitle = TextView(this)
        subtitle.text = "سامانه حضور و غیاب کارکنان"
        subtitle.textSize = 18f
        subtitle.gravity = Gravity.CENTER
        subtitle.setPadding(0, 20, 0, 40)

        locationText = TextView(this)
        locationText.text = "موقعیت مکانی هنوز دریافت نشده"
        locationText.textSize = 16f
        locationText.gravity = Gravity.CENTER
        locationText.setPadding(0, 20, 0, 30)

        val locationButton = Button(this)
        locationButton.text = "دریافت موقعیت GPS"

        val checkInButton = Button(this)
        checkInButton.text = "ثبت ورود"

        val checkOutButton = Button(this)
        checkOutButton.text = "ثبت خروج"

        val statusText = TextView(this)
        statusText.text = "وضعیت: آماده"
        statusText.textSize = 18f
        statusText.gravity = Gravity.CENTER
        statusText.setPadding(0, 30, 0, 20)

        locationButton.setOnClickListener {
            requestLocation()
        }

        checkInButton.setOnClickListener {
            statusText.text = "برای ثبت ورود، ابتدا موقعیت GPS را دریافت کنید."
        }

        checkOutButton.setOnClickListener {
            statusText.text = "برای ثبت خروج، ابتدا موقعیت GPS را دریافت کنید."
        }

        layout.addView(title)
        layout.addView(subtitle)
        layout.addView(locationText)
        layout.addView(locationButton)
        layout.addView(checkInButton)
        layout.addView(checkOutButton)
        layout.addView(statusText)

        setContentView(layout)
    }

    private fun requestLocation() {
        if (
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                locationPermissionCode
            )
            return
        }

        try {
            val provider = LocationManager.GPS_PROVIDER

            locationManager.requestSingleUpdate(
                provider,
                object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        locationText.text =
                            "عرض جغرافیایی: ${location.latitude}\n" +
                            "طول جغرافیایی: ${location.longitude}"
                    }

                    override fun onProviderDisabled(provider: String) {
                        locationText.text = "GPS خاموش است."
                    }

                    override fun onProviderEnabled(provider: String) {}

                    @Deprecated("Deprecated")
                    override fun onStatusChanged(
                        provider: String?,
                        status: Int,
                        extras: android.os.Bundle?
                    ) {}
                },
                mainLooper
            )

            locationText.text = "در حال دریافت موقعیت..."

        } catch (e: Exception) {
            locationText.text = "دریافت موقعیت ناموفق بود."
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == locationPermissionCode) {
            if (grantResults.isNotEmpty() &&
                grantResults.any {
                    it == PackageManager.PERMISSION_GRANTED
                }) {
                requestLocation()
            } else {
                locationText.text = "اجازه دسترسی به موقعیت داده نشد."
            }
        }
    }
}