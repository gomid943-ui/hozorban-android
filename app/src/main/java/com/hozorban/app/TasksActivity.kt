package com.hozorban.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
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
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.concurrent.thread

/**
 * "وظیفه محوله": tasks the manager / supervisor sent to this employee.
 * Shows the deadline, warns when 90% of the time is gone, lets the employee confirm the task or ask for more time,
 * and shows the score given by the manager.
 */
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

        root.addView(Ui.header(this, "وظیفه محوله") { finish() })

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(16), dp(12), dp(16), dp(24))
        message = TextView(this).apply { gravity = Gravity.CENTER; setTextColor(Ui.MUTED); setPadding(0, dp(8), 0, dp(8)) }
        body.addView(message)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(box)
        val refresh = Button(this).apply { text = "بروزرسانی" }
        refresh.setOnClickListener { load() }
        body.addView(refresh)
        root.addView(body)

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)
        Ui.skin(body)
        load()
    }

    override fun onResume() {
        super.onResume()
        if (::box.isInitialized) load()
    }

    private fun load() {
        message.setTextColor(Ui.MUTED)
        message.text = "در حال دریافت..."
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext)
                    ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                // warns once at 90% of the time (the database also sends the SMS / messages)
                try { SupabaseApi.request("/rest/v1/rpc/process_task_deadlines", "{}", token) } catch (e: Exception) { }
                val arr = JSONArray(SupabaseApi.request(
                    "/rest/v1/assigned_tasks?select=*&order=assigned_at.desc", null, token, "GET"))
                runOnUiThread { render(arr) }
            } catch (e: Exception) {
                runOnUiThread {
                    message.setTextColor(Ui.ERROR)
                    message.text = "خطا در دریافت وظایف: ${e.message}\n(مدیر باید فایل supabase_v3_features.sql را اجرا کرده باشد.)"
                }
            }
        }
    }

    private fun parse(value: String): OffsetDateTime? = try { OffsetDateTime.parse(value).withOffsetSameInstant(tehran) } catch (e: Exception) { null }

    private fun dateTimeText(value: String): String {
        val t = parse(value) ?: return value
        return Jalali.isoToText(t.toLocalDate().toString()) + " " + Jalali.faDigits("%02d:%02d".format(t.hour, t.minute))
    }

    private fun render(items: JSONArray) {
        box.removeAllViews()
        if (items.length() == 0) {
            message.setTextColor(Ui.MUTED)
            message.text = "وظیفه‌ای برای شما ثبت نشده است."
            return
        }
        var pending = 0
        var score = 0
        for (i in 0 until items.length()) {
            val o = items.getJSONObject(i)
            if (o.optString("status") != "done") pending++
            if (!o.isNull("score")) score += o.optInt("score")
        }
        message.setTextColor(Ui.MUTED)
        val scoreText = if (score != 0) "  •  امتیاز شما: " + (if (score > 0) "+" else "") + Jalali.faDigits(score.toString()) else ""
        message.text = (if (pending > 0) "${Jalali.faDigits(pending.toString())} وظیفهٔ در انتظار انجام" else "همهٔ وظایف انجام شده است.") + scoreText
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

        val hasDue = !o.isNull("due_at")
        if (hasDue) {
            col.addView(TextView(this).apply {
                text = "⏰ مهلت انجام: " + dateTimeText(o.optString("due_at"))
                setTextColor(Ui.TEXT); typeface = android.graphics.Typeface.DEFAULT_BOLD; setPadding(0, dp(4), 0, 0)
            })
        }

        if (done) {
            val late = hasDue && !o.isNull("on_time") && !o.optBoolean("on_time", true)
            col.addView(TextView(this).apply {
                text = (if (late) "✔ انجام شد (با تأخیر)" else "✅ انجام شد" + if (hasDue) " (در موعد)" else "") +
                    if (!o.isNull("done_at")) " — " + dateTimeText(o.optString("done_at")) else ""
                setTextColor(if (late) Ui.GOLD else Ui.OK); setPadding(0, dp(4), 0, 0)
            })
        } else {
            val due = if (hasDue) parse(o.optString("due_at")) else null
            val assigned = parse(o.optString("assigned_at"))
            val now = OffsetDateTime.now(tehran)
            if (due != null && assigned != null) {
                val total = java.time.Duration.between(assigned, due).toMillis().toDouble()
                val used = java.time.Duration.between(assigned, now).toMillis().toDouble()
                when {
                    now.isAfter(due) -> col.addView(TextView(this).apply {
                        text = "⛔ مهلت این وظیفه تمام شده است"; setTextColor(Ui.ERROR); setPadding(0, dp(4), 0, 0)
                    })
                    total > 0 && used >= 0.9 * total -> col.addView(TextView(this).apply {
                        text = "⚠ بیش از ۹۰٪ زمان گذشته است؛ هرچه زودتر انجام دهید"; setTextColor(Ui.GOLD); setPadding(0, dp(4), 0, 0)
                    })
                }
            } else if (assigned != null) {
                val days = java.time.Duration.between(assigned, now).toDays()
                if (days >= 3) {
                    col.addView(TextView(this).apply {
                        text = "⚠ ${Jalali.faDigits(days.toString())} روز از ارسال گذشته است"
                        setTextColor(Ui.ERROR); setPadding(0, dp(4), 0, 0)
                    })
                }
            }
            when (o.optString("ext_status")) {
                "requested" -> col.addView(TextView(this).apply {
                    text = "⏳ درخواست زمان بیشتر شما در انتظار بررسی است"; setTextColor(Ui.MUTED); setPadding(0, dp(4), 0, 0)
                })
                "granted" -> col.addView(TextView(this).apply {
                    text = "✔ زمان بیشتر برای این وظیفه ثبت شد"; setTextColor(Ui.OK); setPadding(0, dp(4), 0, 0)
                })
                "rejected" -> col.addView(TextView(this).apply {
                    text = "✖ درخواست زمان بیشتر رد شد"; setTextColor(Ui.ERROR); setPadding(0, dp(4), 0, 0)
                })
            }
            val b = Button(this).apply { text = "انجام دادم ✓"; textSize = 16f }
            Ui.goldButton(b)
            b.setOnClickListener { confirmDone(o.optLong("id"), b) }
            col.addView(b, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) })

            if (hasDue && o.optString("ext_status") != "requested") {
                val more = Button(this).apply { text = "درخواست زمان بیشتر" }
                Ui.outlineButton(more)
                more.setOnClickListener { askExtension(o.optLong("id")) }
                col.addView(more, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(6) })
            }
        }

        if (!o.isNull("score")) {
            val sc = o.optInt("score")
            col.addView(TextView(this).apply {
                text = "امتیاز مدیر: " + (if (sc > 0) "+" else "") + Jalali.faDigits(sc.toString()) +
                    (if (!o.isNull("score_note") && o.optString("score_note").isNotBlank()) " — " + o.optString("score_note") else "")
                setTextColor(if (sc >= 0) Ui.OK else Ui.ERROR); typeface = android.graphics.Typeface.DEFAULT_BOLD; setPadding(0, dp(6), 0, 0)
            })
        }

        val lp = LinearLayout.LayoutParams(-1, -2)
        lp.bottomMargin = dp(10)
        col.layoutParams = lp
        return col
    }

    private fun askExtension(id: Long) {
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.layoutDirection = View.LAYOUT_DIRECTION_RTL
        col.setPadding(dp(20), dp(8), dp(20), dp(8))
        val minutes = EditText(this).apply {
            hint = "چند دقیقه زمان بیشتر؟ (مثلاً 60)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
        }
        val reason = EditText(this).apply { hint = "دلیل (اختیاری)"; maxLines = 3 }
        Ui.field(minutes); Ui.field(reason)
        col.addView(minutes, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        col.addView(reason, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        AlertDialog.Builder(this)
            .setTitle("درخواست زمان بیشتر")
            .setView(col)
            .setPositiveButton("ارسال به مدیر") { _, _ ->
                val m = minutes.text.toString().trim().toIntOrNull() ?: 0
                if (m < 5) {
                    message.setTextColor(Ui.ERROR); message.text = "مدت زمان را به دقیقه وارد کنید (حداقل ۵)."
                    return@setPositiveButton
                }
                thread {
                    try {
                        val token = SupabaseApi.validToken(applicationContext)
                            ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                        val body = JSONObject().put("p_id", id).put("p_minutes", m).put("p_reason", reason.text.toString().trim())
                        SupabaseApi.request("/rest/v1/rpc/request_task_extension", body.toString(), token)
                        runOnUiThread { load() }
                    } catch (e: Exception) {
                        runOnUiThread { message.setTextColor(Ui.ERROR); message.text = "ثبت درخواست ناموفق بود: ${e.message}" }
                    }
                }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun confirmDone(id: Long, button: Button) {
        AlertDialog.Builder(this)
            .setTitle("تأیید انجام وظیفه")
            .setMessage("آیا این وظیفه را انجام داده‌اید؟ این تأیید برای مدیر و سرپرست ثبت می‌شود.")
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
