package com.hozorban.app

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.concurrent.thread

/** In-app messages (leave / mission results, task warnings, GPS and zone alerts ...). Opening the screen marks them read. */
class NotificationsActivity : Activity() {

    private lateinit var box: LinearLayout
    private lateinit var message: TextView

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.addView(Ui.header(this, "پیام‌ها و هشدارها") { finish() })
        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(16), dp(12), dp(16), dp(24))
        message = TextView(this).apply { gravity = Gravity.CENTER; setTextColor(Ui.MUTED); setPadding(0, dp(8), 0, dp(8)); text = "در حال دریافت..." }
        body.addView(message)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(box)
        root.addView(body)
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)
        load()
    }

    private fun timeText(value: String): String = try {
        val t = OffsetDateTime.parse(value).withOffsetSameInstant(ZoneOffset.ofHoursMinutes(3, 30))
        Jalali.isoToText(t.toLocalDate().toString()) + " " + Jalali.faDigits("%02d:%02d".format(t.hour, t.minute))
    } catch (e: Exception) {
        value
    }

    private fun load() {
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                val arr = JSONArray(SupabaseApi.request("/rest/v1/app_notifications?select=*&order=id.desc&limit=60", null, token, "GET"))
                runOnUiThread { render(arr) }
                // mark everything as read
                try {
                    val body = JSONObject().put("read_at", OffsetDateTime.now(ZoneOffset.UTC).toString())
                    SupabaseApi.request("/rest/v1/app_notifications?read_at=is.null", body.toString(), token, "PATCH", mapOf("Prefer" to "return=minimal"))
                } catch (e: Exception) { }
            } catch (e: Exception) {
                runOnUiThread { message.setTextColor(Ui.ERROR); message.text = "خطا در دریافت پیام‌ها: ${e.message}" }
            }
        }
    }

    private fun render(arr: JSONArray) {
        box.removeAllViews()
        message.setTextColor(Ui.MUTED)
        if (arr.length() == 0) { message.text = "پیامی وجود ندارد."; return }
        message.text = ""
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val unread = o.isNull("read_at")
            val c = LinearLayout(this)
            c.orientation = LinearLayout.VERTICAL
            c.background = Ui.rounded(this, if (unread) 0xFFFFF6DC.toInt() else Ui.PANEL, Ui.LINE, 16, 1)
            c.setPadding(dp(14), dp(10), dp(14), dp(10))
            c.addView(TextView(this).apply {
                text = o.optString("title"); textSize = 15f; setTextColor(Ui.TEXT); typeface = android.graphics.Typeface.DEFAULT_BOLD
            })
            c.addView(TextView(this).apply { text = o.optString("body"); setTextColor(Ui.TEXT); setPadding(0, dp(4), 0, 0) })
            c.addView(TextView(this).apply { text = timeText(o.optString("created_at")); setTextColor(Ui.MUTED); textSize = 12f; setPadding(0, dp(4), 0, 0) })
            box.addView(c, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }
}
