package com.hozorban.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.graphics.BitmapFactory
import android.util.Log
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Login screen + home hub (tiles and bottom navigation). Attendance itself lives in AttendanceActivity. */
class MainActivity : Activity() {

    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var loginButton: Button
    private lateinit var resendButton: Button
    private lateinit var statusText: TextView
    private lateinit var loginBox: View
    private lateinit var homeBox: View
    private var busy = false
    private var otpRequested = false
    private var pendingPhone = ""
    private var pendingUsername = ""
    private var tasksLabel: TextView? = null
    @Volatile private var reminderServiceStartRequested = false

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setBackgroundColor(Ui.BG)
        loginBox = buildLogin()
        homeBox = buildHome()
        root.addView(loginBox)
        root.addView(homeBox)
        setContentView(root)

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1002)
        }
        updateUi()
    }

    override fun onResume() {
        super.onResume()
        UpdateManager.check(this)
        updateUi()
        if (loggedIn()) {
            refreshEmployeeProfile()
            refreshTaskCount()
            refreshBell()
            ensureReminderServiceForOpenShift()
        }
    }

    /**
     * Start the reminder foreground service directly from the logged-in home screen.
     * Do not gate this on an RPC: the attendance screen already starts the same service,
     * and a failed/slow open-check-in lookup must never suppress shift reminders.
     * The service itself checks the authenticated employee's open shift before prompting.
     */
    private fun ensureReminderServiceForOpenShift() {
        if (reminderServiceStartRequested || !loggedIn()) return
        reminderServiceStartRequested = true
        try {
            val intent = Intent(this, LocationTrackingService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (e: Exception) {
            reminderServiceStartRequested = false
            Log.e("Hozorban", "Could not start shift reminder service from home", e)
            Toast.makeText(
                this,
                "راه‌اندازی یادآور پایان شیفت ناموفق بود.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    /** Shows how many tasks are waiting for this employee on the "وظیفه محوله" tile. */
    private fun refreshTaskCount() {
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: return@thread
                val arr = org.json.JSONArray(SupabaseApi.request(
                    "/rest/v1/assigned_tasks?select=id&status=eq.pending", null, token, "GET"))
                val n = arr.length()
                runOnUiThread {
                    tasksLabel?.text = if (n > 0) "وظیفه محوله (${Jalali.faDigits(n.toString())})" else "وظیفه محوله"
                }
            } catch (e: Exception) {
                // table not installed yet or no network: keep the plain label
            }
        }
    }

    private var bellBadge: TextView? = null
    private lateinit var supCard: LinearLayout
    private var greeting: TextView? = null
    private var profilePhoto: ImageView? = null

    private fun logoView(heightDp: Int) = ImageView(this).apply {
        setImageResource(R.drawable.logo)
        adjustViewBounds = true
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(-2, dp(heightDp)).apply { gravity = Gravity.CENTER_HORIZONTAL }
    }

    /** Unread in-app messages -> red number on the bell. */
    private fun refreshBell() {
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: return@thread
                val arr = org.json.JSONArray(SupabaseApi.request(
                    "/rest/v1/app_notifications?select=id&read_at=is.null&limit=99", null, token, "GET"))
                val role = try { SupabaseApi.request("/rest/v1/rpc/my_staff_role", "{}", token).trim('"') } catch (e: Exception) { "employee" }
                runOnUiThread { supCard.visibility = if (role == "supervisor" || role == "technical") View.VISIBLE else View.GONE }
                val n = arr.length()
                runOnUiThread {
                    bellBadge?.text = Jalali.faDigits(n.toString())
                    bellBadge?.visibility = if (n > 0) View.VISIBLE else View.GONE
                }
            } catch (e: Exception) {
            }
        }
    }

    // ---------------------------------------------------------------- login

    private fun buildLogin(): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL

        // dark banner with the logo (the logo image has a black background)
        val banner = FrameLayout(this)
        banner.background = Ui.rounded(this, Ui.BLACK, 0, 0, 0).apply {
            val r = dp(32).toFloat(); cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r)
        }
        banner.addView(logoView(250), FrameLayout.LayoutParams(-2, dp(250), Gravity.CENTER).apply { topMargin = dp(24); bottomMargin = dp(28) })
        col.addView(banner, LinearLayout.LayoutParams(-1, -2))

        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.background = Ui.card(this)
        card.setPadding(dp(20), dp(18), dp(20), dp(20))

        card.addView(TextView(this).apply {
            text = "ورود به سامانه"; textSize = 20f; setTextColor(Ui.TEXT)
            typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        })
        card.addView(TextView(this).apply {
            text = "شرکت برج ایمن رو اختر"; textSize = 13f; setTextColor(Ui.MUTED); gravity = Gravity.CENTER; setPadding(0, dp(2), 0, dp(8))
        })

        usernameInput = EditText(this).apply {
            hint = "نام کاربری"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine()
        }
        passwordInput = EditText(this).apply {
            hint = "رمز عبور"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        loginButton = Button(this).apply { text = "ورود و دریافت کد"; textSize = 18f }
        resendButton = Button(this).apply {
            text = "ارسال مجدد کد"
            textSize = 13f
            visibility = View.GONE
        }
        statusText = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Ui.MUTED)
            setPadding(0, dp(12), 0, 0)
        }
        val lp = { LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(10) } }
        card.addView(usernameInput, lp())
        card.addView(passwordInput, lp())
        card.addView(loginButton, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(16) })
        card.addView(resendButton, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(4) })
        card.addView(statusText)

        Ui.field(usernameInput); Ui.field(passwordInput); Ui.goldButton(loginButton)
        loginButton.setOnClickListener { login() }
        resendButton.setOnClickListener { requestOtp(pendingPhone) }
        col.addView(card, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(20), dp(-22), dp(20), dp(24)) })

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(col)
        return scroll
    }

    // ---------------------------------------------------------------- home (bank-app style: banner + tile grid + bottom bar)

    private fun tile(icon: String, label: String, bg: Int, onClick: () -> Unit): View = tile(icon, label, bg, false, onClick)

    private fun tile(icon: String, label: String, bg: Int, keepLabel: Boolean, onClick: () -> Unit): View {
        val t = LinearLayout(this)
        t.orientation = LinearLayout.VERTICAL
        t.gravity = Gravity.CENTER
        t.background = Ui.card(this)
        t.setPadding(dp(4), dp(14), dp(4), dp(12))
        t.addView(Ui.iconBadge(this, icon, bg, 52))
        val labelView = TextView(this).apply {
            text = label; textSize = 12.5f; gravity = Gravity.CENTER
            setTextColor(Ui.TEXT); typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, dp(8), 0, 0)
        }
        if (keepLabel) tasksLabel = labelView
        t.addView(labelView)
        t.isClickable = true
        t.setOnClickListener { onClick() }
        return t
    }

    private fun row3(a: View, b: View, c: View): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        val lp = { LinearLayout.LayoutParams(0, dp(116), 1f).apply { setMargins(dp(5), dp(5), dp(5), dp(5)) } }
        r.addView(a, lp()); r.addView(b, lp()); r.addView(c, lp())
        return r
    }

    private fun navItem(icon: String, label: String, active: Boolean, onClick: () -> Unit): View {
        val v = LinearLayout(this)
        v.orientation = LinearLayout.VERTICAL
        v.gravity = Gravity.CENTER
        v.setPadding(0, dp(8), 0, dp(8))
        v.addView(TextView(this).apply { text = icon; textSize = 20f; gravity = Gravity.CENTER })
        v.addView(TextView(this).apply {
            text = label; textSize = 12f; gravity = Gravity.CENTER
            setTextColor(if (active) Ui.GOLD else Ui.MUTED)
            if (active) typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        v.setOnClickListener { onClick() }
        return v
    }

    private fun buildHome(): View {
        val outer = LinearLayout(this)
        outer.orientation = LinearLayout.VERTICAL

        // dark banner: menu, greeting + company name, bell
        val banner = LinearLayout(this)
        banner.orientation = LinearLayout.VERTICAL
        banner.background = Ui.banner(this, 30)
        banner.setPadding(dp(18), dp(22), dp(18), dp(26))
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(TextView(this).apply { text = "☰"; textSize = 26f; setTextColor(Ui.GOLD_BRIGHT); setOnClickListener { showSettings() } })
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        val bellBox = FrameLayout(this)
        bellBox.addView(TextView(this).apply {
            text = "🔔"; textSize = 24f
            setPadding(dp(8), dp(2), dp(8), dp(2))
            setOnClickListener { startActivity(Intent(this@MainActivity, NotificationsActivity::class.java)) }
        })
        bellBadge = TextView(this).apply {
            textSize = 10f; setTextColor(android.graphics.Color.WHITE); gravity = Gravity.CENTER
            background = Ui.circle(this@MainActivity, Ui.ERROR); visibility = View.GONE
        }
        bellBox.addView(bellBadge, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.START))
        top.addView(bellBox)
        banner.addView(top)
        val profileRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(12), 0, 0)
        }
        profilePhoto = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.circle(this@MainActivity, Ui.GOLD)
            clipToOutline = true
            setImageResource(android.R.drawable.ic_menu_myplaces)
            contentDescription = "عکس پروفایل کارمند"
        }
        profileRow.addView(profilePhoto, LinearLayout.LayoutParams(dp(56), dp(56)))
        greeting = TextView(this).apply {
            text = "سلام 👋"; textSize = 21f; setTextColor(android.graphics.Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(12), 0, 0, 0)
        }
        profileRow.addView(greeting, LinearLayout.LayoutParams(0, -2, 1f))
        banner.addView(profileRow)
        banner.addView(TextView(this).apply {
            text = "شرکت برج ایمن رو اختر"; textSize = 14f; setTextColor(Ui.GOLD_BRIGHT); setPadding(0, dp(2), 0, 0)
        })
        outer.addView(banner)

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(12), dp(14), dp(12), dp(8))

        // main action
        val main = LinearLayout(this)
        main.orientation = LinearLayout.HORIZONTAL
        main.gravity = Gravity.CENTER_VERTICAL
        main.background = Ui.rounded(this, 0xFFFFF6DC.toInt(), 0xFFF0D98A.toInt(), 20, 1)
        main.setPadding(dp(16), dp(14), dp(16), dp(14))
        main.addView(Ui.iconBadge(this, "🕘", 0xFFF6CF58.toInt(), 52))
        val mainText = LinearLayout(this)
        mainText.orientation = LinearLayout.VERTICAL
        mainText.addView(TextView(this).apply { text = "ثبت ورود و خروج"; textSize = 17f; setTextColor(Ui.TEXT); typeface = android.graphics.Typeface.DEFAULT_BOLD })
        mainText.addView(TextView(this).apply { text = "ثبت تردد با موقعیت مکانی"; textSize = 12f; setTextColor(Ui.MUTED) })
        main.addView(mainText, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(12), 0, dp(12), 0) })
        main.addView(TextView(this).apply { text = "‹"; textSize = 30f; setTextColor(Ui.GOLD) })
        main.setOnClickListener { startActivity(Intent(this, AttendanceActivity::class.java)) }
        body.addView(main, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(5), dp(0), dp(5), dp(8)) })

        supCard = LinearLayout(this)
        supCard.orientation = LinearLayout.HORIZONTAL
        supCard.gravity = Gravity.CENTER_VERTICAL
        supCard.background = Ui.rounded(this, 0xFFE8F0FD.toInt(), 0xFFBCD3F7.toInt(), 20, 1)
        supCard.setPadding(dp(16), dp(12), dp(16), dp(12))
        supCard.visibility = View.GONE
        supCard.addView(Ui.iconBadge(this, "🛡", 0xFFBCD3F7.toInt(), 46))
        supCard.addView(TextView(this).apply { text = "پنل سرپرستی (تأیید مرخصی، مأموریت و وظایف)"; textSize = 14f; setTextColor(Ui.TEXT); typeface = android.graphics.Typeface.DEFAULT_BOLD },
            LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(12), 0, dp(12), 0) })
        supCard.addView(TextView(this).apply { text = "‹"; textSize = 28f; setTextColor(Ui.GOLD) })
        supCard.setOnClickListener { startActivity(Intent(this, SupervisorActivity::class.java)) }
        body.addView(supCard, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(5), 0, dp(5), dp(8)) })

        body.addView(row3(
            tile("🏖", "مرخصی و مأموریت", 0xFFE8F0FD.toInt()) { startActivity(Intent(this, RequestsActivity::class.java)) },
            tile("📌", "وظیفه محوله", 0xFFFDECEA.toInt(), true) { startActivity(Intent(this, TasksActivity::class.java)) },
            tile("🎙", "گزارش پایان روز", 0xFFEFE9FB.toInt()) { startActivity(Intent(this, DailyReportActivity::class.java)) }
        ))
        body.addView(row3(
            tile("🧾", "فیش حقوقی", 0xFFE6F6EC.toInt()) { startActivity(Intent(this, PayslipActivity::class.java)) },
            tile("🏗", "بازاریابی", 0xFFFFF3CF.toInt()) { startActivity(Intent(this, MarketingActivity::class.java)) },
            tile("🔔", "پیام‌ها", 0xFFE8F0FD.toInt()) { startActivity(Intent(this, NotificationsActivity::class.java)) }
        ))
        body.addView(row3(
            tile("🎧", "پشتیبانی", 0xFFE6F6EC.toInt()) { showSupport() },
            tile("⚙", "تنظیمات", 0xFFEEF1F7.toInt()) { showSettings() },
            tile("ℹ", "درباره", 0xFFEEF1F7.toInt()) { showAbout() }
        ))

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(body)
        outer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // bottom navigation
        val nav = LinearLayout(this)
        nav.orientation = LinearLayout.HORIZONTAL
        nav.background = Ui.rounded(this, Ui.PANEL, Ui.LINE, 0, 1)
        val w = { LinearLayout.LayoutParams(0, -2, 1f) }
        nav.addView(navItem("🏠", "خانه", true) {}, w())
        nav.addView(navItem("🕘", "تردد", false) { startActivity(Intent(this, AttendanceActivity::class.java)) }, w())
        nav.addView(navItem("🔔", "پیام‌ها", false) { startActivity(Intent(this, NotificationsActivity::class.java)) }, w())
        nav.addView(navItem("⚙", "تنظیمات", false) { showSettings() }, w())
        outer.addView(nav)
        return outer
    }

    /** Loads the signed-in employee's own photo from the private Storage bucket. */
    private fun refreshEmployeeProfile() {
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: return@thread
                val id = SupabaseApi.employeeId(token)
                val rows = org.json.JSONArray(SupabaseApi.request(
                    "/rest/v1/employees?select=full_name,avatar_path&id=eq.$id&limit=1",
                    null, token, "GET"
                ))
                if (rows.length() == 0) return@thread
                val row = rows.getJSONObject(0)
                val name = row.optString("full_name").takeIf { it.isNotBlank() && it != "null" }
                val path = row.optString("avatar_path").takeIf { it.isNotBlank() && it != "null" }
                val bitmap = if (path != null) {
                    try {
                        val signedUrl = SupabaseApi.signedUrl("employee-photos", path, token)
                        val connection = URL(signedUrl).openConnection() as HttpURLConnection
                        try {
                            connection.connectTimeout = 15000
                            connection.readTimeout = 20000
                            connection.inputStream.use { BitmapFactory.decodeStream(it) }
                        } finally {
                            connection.disconnect()
                        }
                    } catch (e: Exception) {
                        Log.w("Hozorban", "Employee profile photo could not be loaded", e)
                        null
                    }
                } else null
                runOnUiThread {
                    if (name != null) greeting?.text = "سلام، $name 👋"
                    if (bitmap != null) profilePhoto?.setImageBitmap(bitmap)
                    else profilePhoto?.setImageResource(android.R.drawable.ic_menu_myplaces)
                }
            } catch (e: Exception) {
                Log.w("Hozorban", "Employee profile could not be refreshed", e)
            }
        }
    }

    private fun info(title: String, msg: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("باشه", null).show()
    }

    private fun showSettings() {
        val name = SupabaseApi.savedUsername(this) ?: ""
        AlertDialog.Builder(this)
            .setTitle("تنظیمات")
            .setMessage("کاربر: $name")
            .setPositiveButton("بستن", null)
            .setNegativeButton("خروج از حساب") { _, _ -> logout() }
            .show()
    }

    private val supportNumbers = listOf("09155890107" to "۰۹۱۵ ۵۸۹ ۰۱۰۷", "05844440124" to "۰۵۸۴ ۴۴۴ ۰۱۲۴")

    private fun showSupport() {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.layoutDirection = View.LAYOUT_DIRECTION_RTL
        col.setPadding(dp(20), dp(8), dp(20), dp(8))
        col.addView(TextView(this).apply {
            text = "برای مشکل در ورود، ثبت تردد یا درخواست‌ها تماس بگیرید:"
            setPadding(0, 0, 0, dp(8))
        })
        for ((raw, shown) in supportNumbers) {
            val b = Button(this).apply { text = "📞  $shown" }
            b.setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:$raw")))
                } catch (e: Exception) {
                    Toast.makeText(this, shown, Toast.LENGTH_LONG).show()
                }
            }
            col.addView(b)
        }
        Ui.skin(col)
        AlertDialog.Builder(this).setTitle("پشتیبانی").setView(col).setPositiveButton("بستن", null).show()
    }

    private fun showAbout() {
        AlertDialog.Builder(this)
            .setTitle("درباره")
            .setMessage("حضوربان — نسخه ۲\\nشرکت برج ایمن رو اختر\\nسامانهٔ حضور و غیاب، مرخصی، مأموریت، وظایف و بازاریابی")
            .setPositiveButton("بررسی به‌روزرسانی") { _, _ ->
                val progress = AlertDialog.Builder(this)
                    .setTitle("بررسی به‌روزرسانی")
                    .setMessage("در حال ارتباط با سرور و بررسی نسخه جدید…")
                    .setCancelable(false)
                    .show()
                UpdateManager.check(this, force = true) { result ->
                    if (!isFinishing && !isDestroyed) {
                        progress.dismiss()
                        AlertDialog.Builder(this)
                            .setTitle("نتیجه بررسی")
                            .setMessage(result)
                            .setPositiveButton("باشه", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("بستن", null)
            .show()
    }

    // ---------------------------------------------------------------- state

    private fun loggedIn() = SupabaseApi.hasSession(this)

    private fun updateUi() {
        val on = loggedIn()
        loginBox.visibility = if (on) View.GONE else View.VISIBLE
        homeBox.visibility = if (on) View.VISIBLE else View.GONE
        loginButton.isEnabled = !busy
    }

    private fun asciiDigits(value: String): String = value.map { ch ->
        when (ch) {
            '۰' -> '0'; '۱' -> '1'; '۲' -> '2'; '۳' -> '3'; '۴' -> '4'
            '۵' -> '5'; '۶' -> '6'; '۷' -> '7'; '۸' -> '8'; '۹' -> '9'
            '٠' -> '0'; '١' -> '1'; '٢' -> '2'; '٣' -> '3'; '٤' -> '4'
            '٥' -> '5'; '٦' -> '6'; '٧' -> '7'; '٨' -> '8'; '٩' -> '9'
            else -> ch
        }
    }.joinToString("")

    private fun login() {
        if (otpRequested) {
            val code = asciiDigits(passwordInput.text.toString()).filter { it.isDigit() }
            if (code.length != 6) {
                statusText.setTextColor(Ui.ERROR)
                statusText.text = "کد پیامکی باید ۶ رقم باشد."
                return
            }
            verifyOtp(pendingPhone, code, pendingUsername)
            return
        }

        val username = usernameInput.text.toString().trim().lowercase()
        val password = passwordInput.text.toString()
        if (username.isEmpty() || password.isEmpty()) {
            statusText.setTextColor(Ui.ERROR)
            statusText.text = "نام کاربری و رمز عبور را وارد کنید."
            return
        }
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(passwordInput.windowToken, 0)
        statusText.setTextColor(Ui.MUTED)
        statusText.text = "در حال بررسی نام کاربری و رمز عبور..."
        busy = true
        loginButton.isEnabled = false

        thread {
            try {
                // Validate existing credentials first, without persisting this temporary session.
                val authBody = JSONObject()
                    .put("email", "$username@hozorban-login.invalid")
                    .put("password", password)
                val authResponse = SupabaseApi.request(
                    "/auth/v1/token?grant_type=password", authBody.toString(), null
                )
                val auth = JSONObject(authResponse)
                val accessToken = auth.optString("access_token")
                if (accessToken.isEmpty()) throw Exception("نام کاربری یا رمز عبور اشتباه است.")
                val uid = SupabaseApi.userId(accessToken)
                    ?: throw Exception("اطلاعات حساب ورود معتبر نیست.")
                val employeeRows = org.json.JSONArray(SupabaseApi.request(
                    "/rest/v1/employees?select=phone,is_active&user_id=eq.$uid",
                    null, accessToken, "GET"
                ))
                if (employeeRows.length() != 1) throw Exception("پرونده کارمندی این حساب پیدا نشد.")
                val employee = employeeRows.getJSONObject(0)
                if (!employee.optBoolean("is_active", true)) throw Exception("حساب شما غیرفعال است.")
                val phone = employee.optString("phone")
                if (phone.isBlank() || phone == "null") {
                    throw Exception("برای حساب شما شماره موبایل ثبت نشده است؛ با مدیر تماس بگیرید.")
                }

                runOnUiThread {
                    pendingUsername = username
                    pendingPhone = phone
                    busy = false
                    requestOtp(phone)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.setTextColor(Ui.ERROR)
                    statusText.text = "خطا: ${e.message}"
                    busy = false
                    loginButton.isEnabled = true
                }
            }
        }
    }

    private fun requestOtp(phone: String) {
        if (busy) return
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(usernameInput.windowToken, 0)
        statusText.setTextColor(Ui.MUTED)
        statusText.text = "در حال ارسال کد به شماره ثبت‌شده..."
        busy = true
        loginButton.isEnabled = false
        resendButton.isEnabled = false

        thread {
            try {
                val body = JSONObject().put("action", "request").put("phone", phone)
                val response = SupabaseApi.request(
                    "/functions/v1/employee-login-otp", body.toString(), null,
                    readTimeoutMs = 90000
                )
                val result = JSONObject(response)
                val masked = result.optString("masked_phone")
                runOnUiThread {
                    otpRequested = true
                    pendingPhone = phone
                    usernameInput.isEnabled = false
                    passwordInput.setText("")
                    passwordInput.hint = "کد ۶ رقمی پیامک‌شده"
                    passwordInput.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                    passwordInput.requestFocus()
                    loginButton.text = "تأیید کد و ورود"
                    resendButton.visibility = View.VISIBLE
                    statusText.setTextColor(Ui.MUTED)
                    statusText.text = if (masked.isNotEmpty())
                        "کد ورود به شماره ثبت‌شده $masked ارسال شد."
                    else "کد ورود به شماره ثبت‌شده ارسال شد."
                    busy = false
                    loginButton.isEnabled = true
                    resendButton.isEnabled = true
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.setTextColor(Ui.ERROR)
                    statusText.text = otpErrorMessage(e.message ?: "")
                    busy = false
                    loginButton.isEnabled = true
                    resendButton.isEnabled = true
                }
            }
        }
    }

    private fun verifyOtp(phone: String, code: String, username: String) {
        if (busy) return
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(passwordInput.windowToken, 0)
        statusText.setTextColor(Ui.MUTED)
        statusText.text = "در حال بررسی کد..."
        busy = true
        loginButton.isEnabled = false
        resendButton.isEnabled = false

        thread {
            try {
                val body = JSONObject()
                    .put("action", "verify")
                    .put("phone", phone)
                    .put("code", code)
                val response = SupabaseApi.request(
                    "/functions/v1/employee-login-otp", body.toString(), null
                )
                val session = JSONObject(response)
                if (session.optString("access_token").isEmpty() ||
                    session.optString("refresh_token").isEmpty()
                ) throw Exception("نشست ورود از سرور دریافت نشد.")
                SupabaseApi.saveSession(applicationContext, session, username)
                runOnUiThread {
                    passwordInput.setText("")
                    statusText.text = ""
                    busy = false
                    updateUi()
                    ensureReminderServiceForOpenShift()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.setTextColor(Ui.ERROR)
                    statusText.text = otpErrorMessage(e.message ?: "")
                    busy = false
                    loginButton.isEnabled = true
                    resendButton.isEnabled = true
                }
            }
        }
    }

    private fun otpErrorMessage(raw: String): String = when {
        raw.contains("phone_not_registered") ->
            "برای این حساب شماره موبایل ثبت نشده است؛ مدیر باید شماره را در سامانه ثبت کند."
        raw.contains("sms_delivery_failed") || raw.contains("sms_unavailable") ->
            "ارسال پیامک انجام نشد. کمی بعد دوباره تلاش کنید یا با مدیر تماس بگیرید."
        raw.contains("rate_limited") ->
            "برای ارسال مجدد کد باید کمی صبر کنید. محدودیت ارسال: هر ۶۰ ثانیه و حداکثر ۵ بار در ساعت."
        raw.contains("code_expired_or_invalid") || raw.contains("invalid_code") ->
            "کد اشتباه یا منقضی شده است. کد را بررسی یا دوباره درخواست کنید."
        raw.contains("invalid_account") || raw.contains("inactive_account") ->
            "حساب کاربری معتبر یا فعال نیست؛ با مدیر تماس بگیرید."
        raw.contains("account_not_ready") ->
            "حساب ورود این کارمند کامل نیست؛ با مدیر تماس بگیرید."
        raw.contains("429") || raw.contains("Too Many Requests") ->
            "تعداد درخواست‌ها زیاد است؛ کمی بعد دوباره تلاش کنید."
        raw.isNotBlank() -> "خطا در ورود: $raw"
        else -> "ورود انجام نشد؛ اتصال اینترنت را بررسی کنید."
    }

    private fun logout() {
        stopService(Intent(this, LocationTrackingService::class.java))
        SupabaseApi.clearSession(this)
        updateUi()
    }
}
