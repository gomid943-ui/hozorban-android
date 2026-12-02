package com.hozorban.app

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.concurrent.thread

/** The employee's own payslips (only months the manager has locked/finalised). */
class PayslipActivity : Activity() {

    private lateinit var box: LinearLayout
    private lateinit var message: TextView
    private var slips: JSONArray = JSONArray()
    private var detailOpen = false

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setPadding(dp(20), dp(24), dp(20), dp(24))
        root.addView(Ui.title(this, "فیش حقوقی"))

        message = TextView(this).apply { gravity = Gravity.CENTER; setTextColor(Ui.MUTED); setPadding(0, dp(8), 0, dp(8)) }
        root.addView(message)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(box)

        val back = Button(this).apply { text = "بازگشت" }
        back.setOnClickListener { onBackPressed() }
        root.addView(back)

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)
        Ui.skin(scroll)
        load()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (detailOpen) showList() else super.onBackPressed()
    }

    private fun load() {
        message.setTextColor(Ui.MUTED)
        message.text = "در حال دریافت..."
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext)
                    ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                val response = SupabaseApi.request("/rest/v1/rpc/my_payslips", "{}", token)
                val arr = if (response.isBlank() || response == "null") JSONArray() else JSONArray(response)
                runOnUiThread { slips = arr; showList() }
            } catch (e: Exception) {
                runOnUiThread {
                    message.setTextColor(Ui.ERROR)
                    message.text = "خطا در دریافت فیش‌ها: ${e.message}\n(اگر تازه نصب شده، مدیر باید فایل supabase_my_payslips.sql را اجرا کند.)"
                }
            }
        }
    }

    private fun money(v: Double): String = Jalali.faDigits(String.format(Locale.US, "%,d", Math.round(v)))
    private fun num(o: JSONObject?, k: String) = o?.optDouble(k, 0.0)?.let { if (it.isNaN()) 0.0 else it } ?: 0.0
    private fun hm(minutes: Double): String {
        val m = Math.round(minutes).toInt()
        return Jalali.faDigits("%d:%02d".format(m / 60, m % 60))
    }

    private fun showList() {
        detailOpen = false
        box.removeAllViews()
        if (slips.length() == 0) {
            message.setTextColor(Ui.MUTED)
            message.text = "هنوز فیشی برای شما صادر نشده است. فیش پس از نهایی‌شدن حقوق ماه توسط مدیر اینجا نمایش داده می‌شود."
            return
        }
        message.text = "برای دیدن جزئیات، روی ماه موردنظر بزنید."
        for (i in 0 until slips.length()) {
            val s = slips.getJSONObject(i)
            val r = s.optJSONObject("result")
            val cur = s.optString("currency").ifEmpty { "ریال" }
            val card = TextView(this)
            card.text = "${s.optString("label")}\nخالص قابل پرداخت: ${money(num(r, "net"))} $cur"
            card.textSize = 16f
            card.setTextColor(Ui.TEXT)
            card.background = Ui.card(this)
            card.setPadding(dp(14), dp(14), dp(14), dp(14))
            card.setOnClickListener { showDetail(s) }
            box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
    }

    private fun showDetail(s: JSONObject) {
        detailOpen = true
        box.removeAllViews()
        val r = s.optJSONObject("result")
        if (r == null) { message.text = "اطلاعات این فیش در دسترس نیست."; return }
        val cur = s.optString("currency").ifEmpty { "ریال" }
        message.text = "${s.optString("company")}\n${s.optString("name")} — ${s.optString("label")}" +
            (r.optJSONObject("period")?.let { "\nاز ${Jalali.isoToText(it.optString("first"))} تا ${Jalali.isoToText(it.optString("last"))}" } ?: "")
        message.setTextColor(Ui.TEXT)

        fun line(t: String, v: Double, color: Int = Ui.TEXT) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(5), 0, dp(5)) }
            row.addView(TextView(this).apply { text = t; setTextColor(color) }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply { text = money(v); setTextColor(color) })
            lastCard.addView(row)
        }
        fun section(title: String, build: () -> Unit) {
            lastCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; background = Ui.card(this@PayslipActivity)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            lastCard.addView(TextView(this).apply { text = title; textSize = 16f; setTextColor(Ui.GOLD); typeface = android.graphics.Typeface.DEFAULT_BOLD })
            build()
            box.addView(lastCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }

        val days = r.optJSONObject("days")
        val mins = r.optJSONObject("minutes")
        section("کارکرد") {
            line("روزهای برنامه", num(days, "scheduled")); line("حضور", num(days, "present"))
            line("مأموریت", num(days, "mission")); line("مرخصی با حقوق", num(days, "paidLeave"))
            line("مرخصی بدون حقوق", num(days, "unpaidLeave")); line("غیبت", num(days, "absent"))
            lastCard.addView(TextView(this).apply { text = "کارکرد کل: ${hm(num(mins, "worked"))} ساعت"; setTextColor(Ui.MUTED) })
        }
        section("دریافتی‌ها (${cur})") {
            line("حقوق پایه", num(r, "base")); line("مزایا", num(r, "benefits"))
            if (num(r, "overtimePay") != 0.0) line("اضافه‌کاری (${hm(num(mins, "overtime"))})", num(r, "overtimePay"))
            r.optJSONArray("allowances")?.let { a -> for (i in 0 until a.length()) line(a.getJSONObject(i).optString("title"), num(a.getJSONObject(i), "amount")) }
            r.optJSONArray("extras")?.let { a -> for (i in 0 until a.length()) line(a.getJSONObject(i).optString("title"), num(a.getJSONObject(i), "amount")) }
            r.optJSONArray("additions")?.let { a -> for (i in 0 until a.length()) line(a.getJSONObject(i).optString("title"), num(a.getJSONObject(i), "amount")) }
            line("جمع دریافتی‌ها", num(r, "earnings"), Ui.GOLD)
        }
        section("کسورات (${cur})") {
            if (num(r, "lateDeduction") != 0.0) line("کسر تأخیر و تعجیل", num(r, "lateDeduction"))
            if (num(r, "absenceDeduction") != 0.0) line("کسر غیبت و مرخصی بدون حقوق", num(r, "absenceDeduction"))
            if (num(r, "insurance") != 0.0) line("بیمه", num(r, "insurance"))
            if (num(r, "tax") != 0.0) line("مالیات", num(r, "tax"))
            r.optJSONArray("manualDeductions")?.let { a -> for (i in 0 until a.length()) line(a.getJSONObject(i).optString("title"), num(a.getJSONObject(i), "amount")) }
            line("جمع کسورات", num(r, "totalDeductions"), Ui.GOLD)
        }
        box.addView(TextView(this).apply {
            text = "خالص قابل پرداخت: ${money(num(r, "net"))} $cur"
            textSize = 19f; setTextColor(Ui.BLACK); gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = Ui.rounded(this@PayslipActivity, Ui.GOLD, 0, 14)
            setPadding(dp(12), dp(14), dp(12), dp(14))
        })
    }

    private lateinit var lastCard: LinearLayout
}
