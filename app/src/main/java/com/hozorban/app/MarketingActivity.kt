package com.hozorban.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.concurrent.thread

/**
 * بازاریابی: the employee registers buildings that are under construction with owner name, address and the GPS position,
 * so the sales team can follow them up. Entries are visible to the manager in the Windows panel.
 */
class MarketingActivity : Activity() {

    private lateinit var name: EditText
    private lateinit var owner: EditText
    private lateinit var phone: EditText
    private lateinit var address: EditText
    private lateinit var floors: EditText
    private lateinit var stage: EditText
    private lateinit var notes: EditText
    private lateinit var gpsText: TextView
    private lateinit var gpsButton: Button
    private lateinit var saveButton: Button
    private lateinit var message: TextView
    private lateinit var list: LinearLayout

    private var lat: Double? = null
    private var lng: Double? = null
    private val handler = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<LocationListener>()
    private val permCode = 3001

    private fun dp(v: Int) = Ui.dp(this, v)

    private fun input(hint: String, type: Int = InputType.TYPE_CLASS_TEXT, lines: Int = 1): EditText {
        val e = EditText(this)
        e.hint = hint
        e.inputType = type or (if (lines > 1) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
        if (lines > 1) e.minLines = lines else e.setSingleLine()
        Ui.field(e)
        return e
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.addView(Ui.header(this, "بازاریابی — ساختمان در حال ساخت") { finish() })

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(16), dp(12), dp(16), dp(28))

        val form = LinearLayout(this)
        form.orientation = LinearLayout.VERTICAL
        form.background = Ui.card(this)
        form.setPadding(dp(14), dp(8), dp(14), dp(14))

        name = input("نام ساختمان / پروژه")
        owner = input("نام مالک *")
        phone = input("شماره تماس مالک", InputType.TYPE_CLASS_PHONE)
        address = input("آدرس ساختمان", InputType.TYPE_CLASS_TEXT, 2)
        floors = input("تعداد طبقات", InputType.TYPE_CLASS_NUMBER)
        stage = input("مرحلهٔ ساخت (فونداسیون، اسکلت، نازک‌کاری ...)")
        notes = input("توضیحات", InputType.TYPE_CLASS_TEXT, 2)
        for ((label, v) in listOf("نام ساختمان" to name, "مالک" to owner, "تلفن" to phone, "آدرس" to address, "طبقات" to floors, "مرحله" to stage, "توضیحات" to notes)) {
            form.addView(Ui.label(this, label))
            form.addView(v, LinearLayout.LayoutParams(-1, -2))
        }

        gpsButton = Button(this).apply { text = "📍 ثبت موقعیت GPS ساختمان (همین‌جا)" }
        Ui.goldButton(gpsButton)
        gpsButton.setOnClickListener { captureLocation() }
        gpsText = TextView(this).apply { gravity = Gravity.CENTER; setTextColor(Ui.MUTED); setPadding(0, dp(6), 0, 0); text = "موقعیت هنوز ثبت نشده است." }
        form.addView(gpsButton, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(12) })
        form.addView(gpsText)

        saveButton = Button(this).apply { text = "ذخیرهٔ ساختمان" }
        Ui.goldButton(saveButton)
        saveButton.setOnClickListener { save() }
        form.addView(saveButton, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(12) })
        message = TextView(this).apply { gravity = Gravity.CENTER; setTextColor(Ui.MUTED); setPadding(0, dp(8), 0, 0) }
        form.addView(message)
        body.addView(form, LinearLayout.LayoutParams(-1, -2))

        body.addView(TextView(this).apply {
            text = "ساختمان‌های ثبت‌شدهٔ من"; textSize = 17f; setTextColor(Ui.TEXT)
            typeface = android.graphics.Typeface.DEFAULT_BOLD; setPadding(dp(4), dp(20), 0, dp(8))
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(list)
        root.addView(body)

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)
        loadList()
    }

    override fun onDestroy() {
        stopLocationWait()
        super.onDestroy()
    }

    private fun say(text: String, error: Boolean = false) {
        message.setTextColor(if (error) Ui.ERROR else Ui.OK)
        message.text = text
    }

    // ---------------------------------------------------------------- GPS of the building
    private fun hasPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun stopLocationWait() {
        handler.removeCallbacksAndMessages(null)
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        for (l in listeners) {
            try { lm.removeUpdates(l) } catch (e: Exception) { }
        }
        listeners.clear()
    }

    @Suppress("DEPRECATION", "MissingPermission")
    private fun captureLocation() {
        if (!hasPermission()) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), permCode)
            return
        }
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { try { lm.isProviderEnabled(it) } catch (e: Exception) { false } }
        if (providers.isEmpty()) {
            gpsText.setTextColor(Ui.ERROR)
            gpsText.text = "GPS گوشی خاموش است؛ آن را روشن کنید."
            return
        }
        stopLocationWait()
        gpsButton.isEnabled = false
        gpsText.setTextColor(Ui.MUTED)
        gpsText.text = "در حال دریافت موقعیت..."
        var done = false
        fun deliver(l: Location?) {
            if (done) return
            done = true
            stopLocationWait()
            gpsButton.isEnabled = true
            if (l == null) {
                gpsText.setTextColor(Ui.ERROR)
                gpsText.text = "موقعیت دریافت نشد؛ در فضای باز دوباره تلاش کنید."
            } else {
                lat = l.latitude; lng = l.longitude
                gpsText.setTextColor(Ui.OK)
                gpsText.text = "✔ موقعیت ثبت شد: " + String.format(Locale.US, "%.6f, %.6f", l.latitude, l.longitude)
            }
        }
        for (p in providers) {
            val l = object : LocationListener {
                override fun onLocationChanged(location: Location) = deliver(location)
                override fun onProviderDisabled(provider: String) {}
                override fun onProviderEnabled(provider: String) {}
                @Deprecated("Deprecated in API 29")
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
            }
            listeners.add(l)
            try { lm.requestSingleUpdate(p, l, Looper.getMainLooper()) } catch (e: Exception) { }
        }
        handler.postDelayed({
            val cached = providers
                .mapNotNull { p -> try { lm.getLastKnownLocation(p) } catch (e: Exception) { null } }
                .filter { System.currentTimeMillis() - it.time < 2 * 60 * 1000L }
                .minByOrNull { it.accuracy }
            deliver(cached)
        }, 20_000L)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == permCode && grantResults.any { it == PackageManager.PERMISSION_GRANTED }) captureLocation()
        else if (requestCode == permCode) {
            gpsText.setTextColor(Ui.ERROR)
            gpsText.text = "اجازهٔ دسترسی به موقعیت داده نشد."
        }
    }

    // ---------------------------------------------------------------- save + list
    private fun save() {
        val ownerName = owner.text.toString().trim()
        if (ownerName.isEmpty()) { say("نام مالک را وارد کنید.", true); return }
        if (lat == null || lng == null) { say("موقعیت GPS ساختمان را ثبت کنید.", true); return }
        val row = JSONObject()
            .put("owner_name", ownerName)
            .put("building_name", name.text.toString().trim().ifEmpty { JSONObject.NULL })
            .put("owner_phone", phone.text.toString().trim().ifEmpty { JSONObject.NULL })
            .put("address", address.text.toString().trim().ifEmpty { JSONObject.NULL })
            .put("stage", stage.text.toString().trim().ifEmpty { JSONObject.NULL })
            .put("notes", notes.text.toString().trim().ifEmpty { JSONObject.NULL })
            .put("latitude", lat)
            .put("longitude", lng)
        val f = Jalali.faDigitsToEn(floors.text.toString()).trim().toIntOrNull()
        if (f != null) row.put("floors", f)
        saveButton.isEnabled = false
        message.setTextColor(Ui.MUTED); message.text = "در حال ذخیره..."
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                SupabaseApi.request("/rest/v1/marketing_sites", row.toString(), token, "POST", mapOf("Prefer" to "return=minimal"))
                runOnUiThread {
                    saveButton.isEnabled = true
                    for (e in listOf(name, owner, phone, address, floors, stage, notes)) e.setText("")
                    lat = null; lng = null
                    gpsText.setTextColor(Ui.MUTED); gpsText.text = "موقعیت هنوز ثبت نشده است."
                    say("ساختمان ثبت شد.")
                    loadList()
                }
            } catch (e: Exception) {
                runOnUiThread { saveButton.isEnabled = true; say("ذخیره ناموفق بود: ${e.message}", true) }
            }
        }
    }

    private fun loadList() {
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: return@thread
                val arr = JSONArray(SupabaseApi.request(
                    "/rest/v1/marketing_sites?select=*&order=created_at.desc&limit=50", null, token, "GET"))
                runOnUiThread { renderList(arr) }
            } catch (e: Exception) {
                runOnUiThread { list.removeAllViews(); list.addView(TextView(this).apply { text = "دریافت فهرست ناموفق بود."; setTextColor(Ui.MUTED) }) }
            }
        }
    }

    private val statusNames = mapOf("new" to "جدید", "contacted" to "تماس گرفته شد", "quoted" to "قیمت داده شد", "won" to "قرارداد شد", "lost" to "از دست رفت")

    private fun renderList(arr: JSONArray) {
        list.removeAllViews()
        if (arr.length() == 0) {
            list.addView(TextView(this).apply { text = "هنوز ساختمانی ثبت نکرده‌اید."; setTextColor(Ui.MUTED) })
            return
        }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val c = LinearLayout(this)
            c.orientation = LinearLayout.VERTICAL
            c.background = Ui.card(this)
            c.setPadding(dp(14), dp(12), dp(14), dp(12))
            val title = o.optString("building_name").ifBlank { "ساختمان" } + " — " + o.optString("owner_name")
            c.addView(TextView(this).apply { text = title; textSize = 16f; setTextColor(Ui.TEXT); typeface = android.graphics.Typeface.DEFAULT_BOLD })
            if (!o.isNull("address") && o.optString("address").isNotBlank())
                c.addView(TextView(this).apply { text = o.optString("address"); setTextColor(Ui.MUTED); setPadding(0, dp(4), 0, 0) })
            val extra = mutableListOf<String>()
            if (!o.isNull("owner_phone")) extra.add("📞 " + Jalali.faDigits(o.optString("owner_phone")))
            if (!o.isNull("floors")) extra.add(Jalali.faDigits(o.optInt("floors").toString()) + " طبقه")
            if (!o.isNull("stage")) extra.add(o.optString("stage"))
            extra.add("وضعیت: " + (statusNames[o.optString("follow_status")] ?: o.optString("follow_status")))
            c.addView(TextView(this).apply { text = extra.joinToString("  •  "); setTextColor(Ui.MUTED); setPadding(0, dp(4), 0, 0) })
            if (!o.isNull("latitude") && !o.isNull("longitude")) {
                val ll = String.format(Locale.US, "%.6f,%.6f", o.optDouble("latitude"), o.optDouble("longitude"))
                val map = Button(this).apply { text = "📍 نمایش روی نقشه" }
                Ui.outlineButton(map)
                map.setOnClickListener {
                    try {
                        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("geo:$ll?q=$ll")))
                    } catch (e: Exception) {
                        AlertDialog.Builder(this).setMessage(ll).setPositiveButton("باشه", null).show()
                    }
                }
                c.addView(map, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })
            }
            list.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }
}
