package com.hozorban.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
import kotlin.concurrent.thread

/** Login screen + home hub (tiles and bottom navigation). Attendance itself lives in AttendanceActivity. */
class MainActivity : Activity() {

    private lateinit var usernameInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var loginButton: Button
    private lateinit var statusText: TextView
    private lateinit var loginBox: View
    private lateinit var homeBox: View
    private var busy = false
    private var tasksLabel: TextView? = null

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setBackgroundColor(Ui.BLACK)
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
        updateUi()
        if (loggedIn()) refreshTaskCount()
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

    private fun logoView(heightDp: Int) = ImageView(this).apply {
        setImageResource(R.drawable.logo)
        adjustViewBounds = true
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(-2, dp(heightDp)).apply { gravity = Gravity.CENTER_HORIZONTAL }
    }

    // ---------------------------------------------------------------- login

    private fun buildLogin(): View {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_HORIZONTAL
        col.setPadding(dp(28), dp(24), dp(28), dp(24))

        col.addView(logoView(260))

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
        loginButton = Button(this).apply { text = "ورود به سامانه"; textSize = 18f }
        statusText = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Ui.MUTED)
            setPadding(0, dp(12), 0, 0)
        }
        val lp = { LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) } }
        col.addView(usernameInput, lp())
        col.addView(passwordInput, lp())
        col.addView(loginButton, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(16) })
        col.addView(statusText)

        Ui.field(usernameInput); Ui.field(passwordInput); Ui.goldButton(loginButton)
        loginButton.setOnClickListener { login() }

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(col)
        return scroll
    }

    // ---------------------------------------------------------------- home

    private fun tile(icon: String, label: String, onClick: () -> Unit): View = tile(icon, label, false, onClick)

    private fun tile(icon: String, label: String, keepLabel: Boolean, onClick: () -> Unit): View {
        val t = LinearLayout(this)
        t.orientation = LinearLayout.VERTICAL
        t.gravity = Gravity.CENTER
        t.background = Ui.card(this)
        t.setPadding(dp(8), dp(14), dp(8), dp(14))
        t.addView(TextView(this).apply { text = icon; textSize = 38f; gravity = Gravity.CENTER })
        val labelView = TextView(this).apply {
            text = label; textSize = 16f; gravity = Gravity.CENTER
            setTextColor(Ui.GOLD); typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, dp(6), 0, 0)
        }
        if (keepLabel) tasksLabel = labelView
        t.addView(labelView)
        t.isClickable = true
        t.setOnClickListener { onClick() }
        return t
    }

    private fun row(a: View, b: View): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        val lp = { LinearLayout.LayoutParams(0, dp(130), 1f).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) } }
        r.addView(a, lp())
        r.addView(b, lp())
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
        })
        v.setOnClickListener { onClick() }
        return v
    }

    private fun buildHome(): View {
        val outer = LinearLayout(this)
        outer.orientation = LinearLayout.VERTICAL

        // top bar: menu (right in RTL) ... bell (left)
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(dp(16), dp(12), dp(16), 0)
        val menu = TextView(this).apply { text = "☰"; textSize = 26f; setTextColor(Ui.GOLD); setOnClickListener { showSettings() } }
        val spacer = View(this)
        val bell = TextView(this).apply {
            text = "🔔"; textSize = 22f
            setOnClickListener { Toast.makeText(context, "اعلان جدیدی وجود ندارد.", Toast.LENGTH_SHORT).show() }
        }
        top.addView(menu)
        top.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        top.addView(bell)
        outer.addView(top)

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.gravity = Gravity.CENTER_HORIZONTAL
        body.setPadding(dp(14), 0, dp(14), dp(8))
        body.addView(logoView(230))

        body.addView(row(
            tile("🕘", "ثبت ورود و خروج") { startActivity(Intent(this, AttendanceActivity::class.java)) },
            tile("🏖", "مرخصی و مأموریت") { startActivity(Intent(this, RequestsActivity::class.java)) }
        ))
        body.addView(row(
            tile("🎙", "گزارش پایان روز") { startActivity(Intent(this, DailyReportActivity::class.java)) },
            tile("🧾", "فیش حقوقی") { startActivity(Intent(this, PayslipActivity::class.java)) }
        ))

        body.addView(tile("📌", "وظیفه محوله", true) { startActivity(Intent(this, TasksActivity::class.java)) },
            LinearLayout.LayoutParams(-1, dp(110)).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })

        val support = LinearLayout(this)
        support.orientation = LinearLayout.HORIZONTAL
        support.gravity = Gravity.CENTER
        support.background = Ui.card(this)
        support.setPadding(dp(12), dp(14), dp(12), dp(14))
        support.addView(TextView(this).apply { text = "🎧  پشتیبانی"; textSize = 16f; setTextColor(Ui.GOLD) })
        support.setOnClickListener { showSupport() }
        body.addView(support, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(body)
        outer.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // bottom navigation
        val nav = LinearLayout(this)
        nav.orientation = LinearLayout.HORIZONTAL
        nav.background = Ui.rounded(this, 0xFF0D0B06.toInt(), Ui.GOLD_DARK, 0, 1)
        val w = { LinearLayout.LayoutParams(0, -2, 1f) }
        nav.addView(navItem("🏠", "خانه", true) {}, w())
        nav.addView(navItem("📋", "گزارش‌ها", false) { startActivity(Intent(this, DailyReportActivity::class.java)) }, w())
        nav.addView(navItem("⚙", "تنظیمات", false) { showSettings() }, w())
        nav.addView(navItem("ℹ", "درباره", false) { showAbout() }, w())
        outer.addView(nav)
        return outer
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

    private fun showAbout() = info("درباره", "حضوربان\nشرکت آسانسور حمزالله زاده\nسامانهٔ حضور و غیاب، مرخصی و مأموریت")

    // ---------------------------------------------------------------- state

    private fun loggedIn() = SupabaseApi.hasSession(this)

    private fun updateUi() {
        val on = loggedIn()
        loginBox.visibility = if (on) View.GONE else View.VISIBLE
        homeBox.visibility = if (on) View.VISIBLE else View.GONE
        loginButton.isEnabled = !busy
    }

    private fun login() {
        val username = usernameInput.text.toString().trim().lowercase()
        val password = passwordInput.text.toString()
        if (username.isEmpty() || password.isEmpty()) {
            statusText.setTextColor(Ui.ERROR)
            statusText.text = "نام کاربری و رمز عبور را وارد کنید."
            return
        }
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(passwordInput.windowToken, 0)
        statusText.setTextColor(Ui.MUTED)
        statusText.text = "در حال بررسی اطلاعات..."
        busy = true; loginButton.isEnabled = false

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
                    statusText.text = ""
                    busy = false
                    updateUi()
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

    private fun logout() {
        stopService(Intent(this, LocationTrackingService::class.java))
        SupabaseApi.clearSession(this)
        updateUi()
    }
}
