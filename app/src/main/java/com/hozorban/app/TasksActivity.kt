package com.hozorban.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.concurrent.thread

/** "وظیفه محوله": tasks the manager sent to this employee. The employee confirms a task when it is done. */
class TasksActivity : Activity() {

    private val tehran = ZoneOffset.ofHoursMinutes(3, 30)
    private lateinit var box: LinearLayout
    private lateinit var message: TextView

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setPadding(dp(20), dp(24), dp(20), dp(24))
        root.addView(Ui.title(this, "وظیفه محوله"))

        message = TextView(this).apply { gravity = Gravity.CENTER; setTextColor(Ui.MUTED); setPadding(0, dp(8), 0, dp(8)) }
        root.addView(message)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(box)

        val refresh = Button(this).apply { text = "بروزرسانی" }
        refresh.setOnClickListener { load() }
        root.addView(refresh)
        val back = Button(this).apply { text = "بازگشت" }
        back.setOnClickListener { finish() }
        root.addView(back)

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)
        Ui.skin(scroll)
        load()
    }

    private fun load() {
        message.setTextColor(Ui.MUTED)
        message.text = "در حال دریافت..."
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext)
                    ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                val arr = JSONArray(SupabaseApi.request(
                    "/rest/v1/assigned_tasks?select=id,task_text,assigned_at,status,done_at&order=assigned_at.desc",
                    null, token, "GET"))
                runOnUiThread { render(arr) }
            } catch (e: Exception) {
                runOnUiThread {
                    message.setTextColor(Ui.ERROR)
                    message.text = "خطا در دریافت وظایف: ${e.message}\n(اگر تازه نصب شده، مدیر باید فایل supabase_payslip_settings_tasks.sql را اجرا کند.)"
                }
            }
        }
    }

    private fun dateTimeText(value: String): String = try {
        val t = OffsetDateTime.parse(value).withOffsetSameInstant(tehran)
        Jalali.isoToText(t.toLocalDate().toString()) + " " + Jalali.faDigits("%02d:%02d".format(t.hour, t.minute))
    } catch (e: Exception) {
        value
    }

    private fun ageDays(value: String): Long = try {
        (System.currentTimeMillis() - OffsetDateTime.parse(value).toInstant().toEpochMilli()) / 86_400_000L
    } catch (e: Exception) {
        0L
    }

    private fun render(items: JSONArray) {
        box.removeAllViews()
        if (items.length() == 0) {
            message.setTextColor(Ui.MUTED)
            message.text = "وظیفه‌ای برای شما ثبت نشده است."
            return
        }
        var pending = 0
        for (i in 0 until items.length()) if (items.getJSONObject(i).optString("status") != "done") pending++
        message.setTextColor(Ui.MUTED)
        message.text = if (pending > 0) "${Jalali.faDigits(pending.toString())} وظیفهٔ در انتظار انجام" else "همهٔ وظایف انجام شده است."

        // pending tasks first, then done ones (each group newest first, as the server sorted them)
        val ordered = (0 until items.length()).map { items.getJSONObject(it) }
            .sortedBy { if (it.optString("status") == "done") 1 else 0 }
        for (o in ordered) box.addView(card(o))
    }

    private fun card(o: JSONObject): View {
        val done = o.optString("status") == "done"
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.background = Ui.card(this)
        col.setPadding(dp(14), dp(12), dp(14), dp(12))

        col.addView(TextView(this).apply { text = o.optString("task_text"); textSize = 16f; setTextColor(Ui.TEXT) })
        col.addView(TextView(this).apply {
            text = "تاریخ ارسال: " + dateTimeText(o.optString("assigned_at"))
            setTextColor(Ui.MUTED); setPadding(0, dp(6), 0, 0)
        })

        if (done) {
            col.addView(TextView(this).apply {
                text = "✅ انجام شد" + if (!o.isNull("done_at")) " — " + dateTimeText(o.optString("done_at")) else ""
                setTextColor(Ui.OK); setPadding(0, dp(4), 0, 0)
            })
        } else {
            val days = ageDays(o.optString("assigned_at"))
            if (days >= 3) {
                col.addView(TextView(this).apply {
                    text = "⚠ ${Jalali.faDigits(days.toString())} روز از ارسال گذشته است"
                    setTextColor(Ui.ERROR); setPadding(0, dp(4), 0, 0)
                })
            }
            val b = Button(this).apply { text = "انجام دادم ✓"; textSize = 16f }
            Ui.goldButton(b)
            b.setOnClickListener { confirmDone(o.optLong("id"), b) }
            col.addView(b, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) })
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(10)
        col.layoutParams = lp
        return col
    }

    private fun confirmDone(id: Long, button: Button) {
        AlertDialog.Builder(this)
            .setTitle("تأیید انجام وظیفه")
            .setMessage("آیا این وظیفه را انجام داده‌اید؟ این تأیید برای مدیر ثبت می‌شود.")
            .setPositiveButton("بله، انجام شد") { _, _ ->
                button.isEnabled = false
                thread {
                    try {
                        val token = SupabaseApi.validToken(applicationContext)
                            ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                        SupabaseApi.request("/rest/v1/rpc/complete_assigned_task", JSONObject().put("p_id", id).toString(), token)
                        runOnUiThread { load() }
                    } catch (e: Exception) {
                        runOnUiThread {
                            button.isEnabled = true
                            message.setTextColor(Ui.ERROR)
                            message.text = "ثبت تأیید ناموفق بود: ${e.message}"
                        }
                    }
                }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }
}
