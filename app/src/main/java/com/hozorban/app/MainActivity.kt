package com.hozorban.app

import android.Manifest
import android.app.Activity
import android.os.Bundle
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.graphics.Color
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.*
import android.text.InputType
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val supabaseUrl = "https://uvwymekwjcuvfdnestnp.supabase.co"
    private val supabaseKey = "sb_publishable_QT-QJeev0Y7uXCyrPY7Zbw_-CrRsgew"

    private var accessToken = ""
    private var currentLocation: Location? = null

    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var statusText: TextView
    private lateinit var locationText: TextView
    private lateinit var locationManager: LocationManager

    private val permissionCode = 1001

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        locationManager =
            getSystemService(Context.LOCATION_SERVICE) as LocationManager

        val layout = LinearLayout(this)
        layout.orientation = LinearLayout.VERTICAL
        layout.gravity = Gravity.CENTER
        layout.setPadding(35, 35, 35, 35)
        layout.setBackgroundColor(Color.rgb(245, 247, 250))

        val title = TextView(this)
        title.text = "حضوربان"
        title.textSize = 30f
        title.setTextColor(Color.rgb(20, 90, 160))
        title.gravity = Gravity.CENTER

        usernameInput = EditText(this)
        usernameInput.hint = "نام کاربری"
        usernameInput.textSize = 16f

        passwordInput = EditText(this)
        passwordInput.hint = "رمز عبور"
        passwordInput.inputType =
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD

        val loginButton = Button(this)
        loginButton.text = "ورود به سامانه"

        val locationButton = Button(this)
        locationButton.text = "دریافت موقعیت GPS"

        val checkInButton = Button(this)
        checkInButton.text = "ثبت ورود"

        val checkOutButton = Button(this)
        checkOutButton.text = "ثبت خروج"

        locationText = TextView(this)
        locationText.text = "موقعیت مکانی دریافت نشده"
        locationText.textSize = 15f
        locationText.gravity = Gravity.CENTER
        locationText.setPadding(0, 20, 0, 20)

        statusText = TextView(this)
        statusText.text = "وضعیت: ابتدا وارد سامانه شوید"
        statusText.textSize = 16f
        statusText.gravity = Gravity.CENTER
        statusText.setPadding(0, 20, 0, 20)

        layout.addView(title)
        layout.addView(usernameInput)
        layout.addView(passwordInput)
        layout.addView(loginButton)
        layout.addView(locationText)
        layout.addView(locationButton)
        layout.addView(checkInButton)
        layout.addView(checkOutButton)
        layout.addView(statusText)

        setContentView(layout)

        loginButton.setOnClickListener {
            login()
        }

        locationButton.setOnClickListener {
            requestLocation()
        }

        checkInButton.setOnClickListener {
            recordAttendance("check_in")
        }

        checkOutButton.setOnClickListener {
            recordAttendance("check_out")
        }
    }

    private fun login() {
        val username = usernameInput.text.toString().trim()
        val password = passwordInput.text.toString()

        if (username.isEmpty() || password.isEmpty()) {
            statusText.text = "نام کاربری و رمز عبور را وارد کنید."
            return
        }

        hideKeyboard()
        statusText.text = "در حال بررسی اطلاعات ورود..."

        thread {
            try {
                val body = JSONObject()
                body.put("email", "$username@hozorban-login.invalid")
                body.put("password", password)

                val response = sendRequest(
                    "$supabaseUrl/auth/v1/token?grant_type=password",
                    "POST",
                    body.toString(),
                    null
                )

                val token = JSONObject(response).optString("access_token")

                if (token.isEmpty()) {
                    throw Exception("ورود ناموفق بود. اطلاعات را بررسی کنید.")
                }

                accessToken = token

                runOnUiThread {
                    statusText.text = "ورود موفق بود. می‌توانید حضور خود را ثبت کنید."
                }

            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "خطا: ${e.message}"
                }
            }
        }
    }

    private fun requestLocation() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                permissionCode
            )
            return
        }

        try {
            locationText.text = "در حال دریافت موقعیت..."

            locationManager.requestSingleUpdate(
                LocationManager.GPS_PROVIDER,
                object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        currentLocation = location
                        locationText.text =
                            "عرض: ${location.latitude}\nطول: ${location.longitude}"
                    }

                    override fun onProviderDisabled(provider: String) {
                        locationText.text = "لطفاً GPS گوشی را روشن کنید."
                    }

                    override fun onProviderEnabled(provider: String) {}

                    @Deprecated("Deprecated")
                    override fun onStatusChanged(
                        provider: String?,
                        status: Int,
                        extras: Bundle?
                    ) {}
                },
                mainLooper
            )

        } catch (e: Exception) {
            locationText.text = "دریافت موقعیت ناموفق بود."
        }
    }

    private fun recordAttendance(eventType: String) {
        if (accessToken.isEmpty()) {
            statusText.text = "ابتدا وارد سامانه شوید."
            return
        }

        val location = currentLocation

        if (location == null) {
            statusText.text = "ابتدا موقعیت GPS را دریافت کنید."
            return
        }

        statusText.text = "در حال ثبت حضور..."

        thread {
            try {
                val body = JSONObject()
                body.put("p_event_type", eventType)
                body.put("p_latitude", location.latitude)
                body.put("p_longitude", location.longitude)

                sendRequest(
                    "$supabaseUrl/rest/v1/rpc/record_attendance",
                    "POST",
                    body.toString(),
                    accessToken
                )

                runOnUiThread {
                    statusText.text =
                        if (eventType == "check_in") {
                            "ثبت ورود با موفقیت انجام شد."
                        } else {
                            "ثبت خروج با موفقیت انجام شد."
                        }
                }

            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "خطا در ثبت حضور: ${e.message}"
                }
            }
        }
    }

    private fun sendRequest(
        address: String,
        method: String,
        body: String,
        token: String?
    ): String {

        val connection =
            URL(address).openConnection() as HttpURLConnection

        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.setRequestProperty("apikey", supabaseKey)
            connection.setRequestProperty("Content-Type", "application/json")

            connection.setRequestProperty(
                "Authorization",
                "Bearer ${token ?: supabaseKey}"
            )

            connection.doOutput = true
            connection.outputStream.use {
                it.write(body.toByteArray(Charsets.UTF_8))
            }

            val responseCode = connection.responseCode

            val stream =
                if (responseCode in 200..299) {
                    connection.inputStream
                } else {
                    connection.errorStream
                }

            val response = stream?.bufferedReader()?.use {
                it.readText()
            } ?: ""

            if (responseCode !in 200..299) {
                throw Exception(response)
            }

            return response

        } finally {
            connection.disconnect()
        }
    }

    private fun hideKeyboard() {
        val manager =
            getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        manager.hideSoftInputFromWindow(
            passwordInput.windowToken,
            0
        )
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode,
            permissions,
            grantResults
        )

        if (requestCode == permissionCode &&
            grantResults.any { it == PackageManager.PERMISSION_GRANTED }
        ) {
            requestLocation()
        } else if (requestCode == permissionCode) {
            locationText.text = "اجازه دسترسی به موقعیت داده نشد."
        }
    }
}