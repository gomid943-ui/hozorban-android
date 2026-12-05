package com.hozorban.app

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.concurrent.thread

/**
 * پنل سرپرستی (supervisor / technical lead): approve leave and mission requests of other employees and manage tasks
 * (send a task with a deadline, answer "more time" requests). Requests of the supervisor himself are decided only by the manager.
 */
class SupervisorActivity : Activity() {

    private val tehran = ZoneOffset.ofHoursMinutes(3, 30)
    private lateinit var box: LinearLayout
    private lateinit var message: TextView
    private lateinit var tabRequests: Button
    private lateinit var tabTasks: Button
    private var tab = 0
    private var names = mapOf<Long, String>()
    private var employees = listOf<Pair<Long, String>>()
    private var myEmployeeId = -1L

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.addView(Ui.header(this, "پنل سرپرستی") { finish() })

        val body = LinearLayout(this)
        body.orientation = LinearLayout.VERTICAL
        body.setPadding(dp(14), dp(12), dp(14), dp(24))

        val tabs = LinearLayout(this)
        tabs.orientation = LinearLayout.HORIZONTAL
        tabRequests = Button(this).apply { text = "مرخصی و مأموریت" }
        tabTasks = Button(this).apply { text = "وظایف" }
        tabRequests.setOnClickListener { tab = 0; refresh() }
        tabTasks.setOnClickListener { tab = 1; refresh() }
        tabs.addView(tabRequests, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        tabs.addView(tabTasks, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        body.addView(tabs)

        message = TextView(this).apply { gravity = Gravity.CENTER; setTextColor(Ui.MUTED); setPadding(0, dp(10), 0, dp(6)) }
        body.addView(message)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(box)
        root.addView(body)

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)
        refresh()
    }

    private fun styleTabs() {
        if (tab == 0) { Ui.goldButton(tabRequests); Ui.outlineButton(tabTasks) } else { Ui.outlineButton(tabRequests); Ui.goldButton(tabTasks) }
    }

    private fun say(text: String, error: Boolean = false) = runOnUiThread {
        message.setTextColor(if (error) Ui.ERROR else Ui.MUTED); message.text = text
    }

    private fun refresh() {
        styleTabs()
        box.removeAllViews()
        say("در حال دریافت...")
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                myEmployeeId = SupabaseApi.employeeId(token)
                val list = JSONArray(SupabaseApi.request("/rest/v1/rpc/staff_employee_list", "{}", token))
                val emps = (0 until list.length()).map { list.getJSONObject(it) }
                employees = emps.filter { it.optBoolean("is_active", true) && it.getLong("id") != myEmployeeId }.map { it.getLong("id") to it.optString("full_name") }
                names = emps.associate { it.getLong("id") to it.optString("full_name") }
                if (tab == 0) loadRequests(token) else loadTasks(token)
            } catch (e: Exception) {
                say("خطا: ${e.message}\n(مدیر باید فایل supabase_v3_features.sql را اجرا کرده و نقش سرپرست را برای شما تعیین کرده باشد.)", true)
            }
        }
    }

    private fun dateTimeText(value: String): String = try {
        val t = OffsetDateTime.parse(value).withOffsetSameInstant(tehran)
        Jalali.isoToText(t.toLocalDate().toString()) + " " + Jalali.faDigits("%02d:%02d".format(t.hour, t.minute))
    } catch (e: Exception) {
        value
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.card(this@SupervisorActivity)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
    }

    // ---------------------------------------------------------------- leave + mission requests
    private fun loadRequests(token: String) {
        val leave = JSONArray(SupabaseApi.request("/rest/v1/leave_requests?select=*&status=eq.pending&order=created_at.desc", null, token, "GET"))
        val mission = JSONArray(SupabaseApi.request("/rest/v1/mission_requests?select=*&status=eq.pending&order=created_at.desc", null, token, "GET"))
        val items = mutableListOf<Pair<JSONObject, Boolean>>()
        for (i in 0 until leave.length()) items.add(leave.getJSONObject(i) to true)
        for (i in 0 until mission.length()) items.add(mission.getJSONObject(i) to false)
        items.sortByDescending { it.first.optString("created_at") }
        runOnUiThread {
            box.removeAllViews()
            message.setTextColor(Ui.MUTED)
            message.text = if (items.isEmpty()) "درخواست در انتظاری وجود ندارد." else "${Jalali.faDigits(items.size.toString())} درخواست در انتظار بررسی"
            for ((o, isLeave) in items) box.addView(requestCard(o, isLeave))
        }
    }

    private fun requestCard(o: JSONObject, isLeave: Boolean): View {
        val empId = o.optLong("employee_id")
        val c = card()
        c.addView(TextView(this).apply {
            text = (names[empId] ?: "کارمند") + " — " + if (isLeave) "درخواست مرخصی" else if (o.optString("request_kind") == "external_work") "درخواست کار خارج از شرکت" else "درخواست مأموریت"
            textSize = 16f; setTextColor(Ui.TEXT); typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        val details = if (isLeave) {
            var d = Jalali.isoToText(o.optString("start_date")) + " تا " + Jalali.isoToText(o.optString("end_date"))
            if (o.optString("duration_type") == "hourly" && !o.isNull("start_time"))
                d += "\n" + Jalali.faDigits(o.optString("start_time").take(5)) + " تا " + Jalali.faDigits(o.optString("end_time").take(5))
            d
        } else dateTimeText(o.optString("start_at")) + " تا " + dateTimeText(o.optString("end_at")) + "\nمقصد: " + o.optString("destination")
        c.addView(TextView(this).apply { text = details; setTextColor(Ui.MUTED); setPadding(0, dp(4), 0, 0) })
        if (!o.isNull("description") && o.optString("description").isNotBlank())
            c.addView(TextView(this).apply { text = o.optString("description"); setTextColor(Ui.TEXT); setPadding(0, dp(4), 0, 0) })

        if (empId == myEmployeeId) {
            c.addView(TextView(this).apply { text = "درخواست خودتان است؛ فقط مدیر آن را بررسی می‌کند."; setTextColor(Ui.GOLD); setPadding(0, dp(6), 0, 0) })
            return c
        }
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        val ok = Button(this).apply { text = "تأیید" }
        val no = Button(this).apply { text = "رد" }
        Ui.goldButton(ok); Ui.dangerButton(no)
        val table = if (isLeave) "leave_requests" else "mission_requests"
        val id = o.optLong("id")
        ok.setOnClickListener { review(table, id, true) }
        no.setOnClickListener { review(table, id, false) }
        row.addView(ok, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(3), dp(8), dp(3), 0) })
        row.addView(no, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(3), dp(8), dp(3), 0) })
        c.addView(row)
        return c
    }

    private fun review(table: String, id: Long, approve: Boolean) {
        val note = EditText(this).apply {
            hint = if (approve) "توضیح (اختیاری)" else "دلیل رد درخواست *"
            maxLines = 3
        }
        Ui.field(note)
        val holder = LinearLayout(this)
        holder.setPadding(dp(20), dp(8), dp(20), 0)
        holder.addView(note, LinearLayout.LayoutParams(-1, -2))
        AlertDialog.Builder(this)
            .setTitle(if (approve) "تأیید درخواست" else "رد درخواست")
            .setView(holder)
            .setPositiveButton(if (approve) "تأیید" else "رد") { _, _ ->
                val text = note.text.toString().trim()
                if (!approve && text.isEmpty()) { say("برای رد درخواست، دلیل را بنویسید.", true); return@setPositiveButton }
                thread {
                    try {
                        val token = SupabaseApi.validToken(applicationContext) ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                        val body = JSONObject()
                            .put("status", if (approve) "approved" else "rejected")
                            .put("reviewed_by", SupabaseApi.userId(token))
                            .put("reviewed_at", OffsetDateTime.now(ZoneOffset.UTC).toString())
                            .put("review_note", if (text.isEmpty()) JSONObject.NULL else text)
                        val res = SupabaseApi.request("/rest/v1/$table?id=eq.$id", body.toString(), token, "PATCH",
                            mapOf("Prefer" to "return=representation"))
                        if (JSONArray(res).length() == 0) throw Exception("اجازهٔ بررسی این درخواست را ندارید.")
                        runOnUiThread { refresh() }
                    } catch (e: Exception) {
                        say("ثبت نتیجه ناموفق بود: ${e.message}", true)
                    }
                }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    // ---------------------------------------------------------------- tasks
    private fun loadTasks(token: String) {
        val arr = JSONArray(SupabaseApi.request("/rest/v1/assigned_tasks?select=*&status=eq.pending&order=assigned_at.desc", null, token, "GET"))
        runOnUiThread {
            box.removeAllViews()
            box.addView(newTaskForm())
            message.setTextColor(Ui.MUTED)
            message.text = if (arr.length() == 0) "وظیفهٔ بازی وجود ندارد." else "${Jalali.faDigits(arr.length().toString())} وظیفهٔ در انتظار انجام"
            for (i in 0 until arr.length()) box.addView(taskCard(arr.getJSONObject(i)))
        }
    }

    private fun newTaskForm(): View {
        val c = card()
        c.addView(TextView(this).apply { text = "ارسال وظیفهٔ جدید"; textSize = 16f; setTextColor(Ui.TEXT); typeface = android.graphics.Typeface.DEFAULT_BOLD })
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, employees.map { it.second })
        c.addView(Ui.label(this, "کارمند"))
        c.addView(spinner)
        val text = EditText(this).apply { hint = "متن وظیفه"; minLines = 2; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE }
        Ui.field(text)
        c.addView(Ui.label(this, "متن وظیفه"))
        c.addView(text)
        val date = JalaliDatePicker(this)
        var hasDate = false
        date.onChange = { hasDate = true }
        var time = ""
        val timeBtn = Button(this).apply { this.text = "ساعت مهلت (اختیاری)" }
        Ui.outlineButton(timeBtn)
        timeBtn.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                time = "%02d:%02d".format(java.util.Locale.US, h, m)
                timeBtn.text = "ساعت مهلت: " + Jalali.faDigits(time)
            }, 12, 0, true).show()
        }
        c.addView(Ui.label(this, "مهلت انجام (اختیاری: هم تاریخ و هم ساعت را انتخاب کنید)"))
        c.addView(date)
        c.addView(timeBtn, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(6) })
        val send = Button(this).apply { this.text = "ارسال وظیفه" }
        Ui.goldButton(send)
        send.setOnClickListener {
            val pos = spinner.selectedItemPosition
            val task = text.text.toString().trim()
            if (pos < 0 || pos >= employees.size || task.isEmpty()) { say("کارمند و متن وظیفه را وارد کنید.", true); return@setOnClickListener }
            if (hasDate != time.isNotEmpty()) { say("برای مهلت، هم تاریخ و هم ساعت را انتخاب کنید.", true); return@setOnClickListener }
            val row = JSONObject().put("employee_id", employees[pos].first).put("task_text", task)
            if (hasDate) {
                val due = OffsetDateTime.parse("${date.iso}T$time:00+03:30")
                if (due.isBefore(OffsetDateTime.now())) { say("زمان مهلت باید در آینده باشد.", true); return@setOnClickListener }
                row.put("due_at", due.toString())
            }
            send.isEnabled = false
            thread {
                try {
                    val token = SupabaseApi.validToken(applicationContext) ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                    SupabaseApi.request("/rest/v1/assigned_tasks", row.toString(), token, "POST", mapOf("Prefer" to "return=minimal"))
                    runOnUiThread { refresh() }
                } catch (e: Exception) {
                    runOnUiThread { send.isEnabled = true }
                    say("ارسال ناموفق بود: ${e.message}", true)
                }
            }
        }
        c.addView(send, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) })
        return c
    }

    private fun taskCard(o: JSONObject): View {
        val c = card()
        c.addView(TextView(this).apply {
            text = (names[o.optLong("employee_id")] ?: "کارمند") + ": " + o.optString("task_text")
            textSize = 15f; setTextColor(Ui.TEXT)
        })
        if (!o.isNull("due_at")) c.addView(TextView(this).apply {
            text = "⏰ مهلت: " + dateTimeText(o.optString("due_at")); setTextColor(Ui.MUTED); setPadding(0, dp(4), 0, 0)
        })
        if (o.optString("ext_status") == "requested") {
            val min = o.optInt("ext_minutes", 60)
            c.addView(TextView(this).apply {
                text = "درخواست ${Jalali.faDigits(min.toString())} دقیقه زمان بیشتر" +
                    (if (!o.isNull("ext_reason") && o.optString("ext_reason").isNotBlank()) ": " + o.optString("ext_reason") else "")
                setTextColor(Ui.GOLD); setPadding(0, dp(6), 0, 0)
            })
            val row = LinearLayout(this)
            row.orientation = LinearLayout.HORIZONTAL
            val ok = Button(this).apply { text = "ثبت زمان اضافه" }
            val no = Button(this).apply { text = "رد" }
            Ui.goldButton(ok); Ui.dangerButton(no)
            val id = o.optLong("id")
            ok.setOnClickListener { decide(id, true, min) }
            no.setOnClickListener { decide(id, false, null) }
            row.addView(ok, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(3), dp(8), dp(3), 0) })
            row.addView(no, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(3), dp(8), dp(3), 0) })
            c.addView(row)
        }
        return c
    }

    private fun decide(id: Long, grant: Boolean, minutes: Int?) {
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                val body = JSONObject().put("p_id", id).put("p_grant", grant)
                if (minutes != null) body.put("p_minutes", minutes)
                SupabaseApi.request("/rest/v1/rpc/decide_task_extension", body.toString(), token)
                runOnUiThread { refresh() }
            } catch (e: Exception) {
                say("ثبت ناموفق بود: ${e.message}", true)
            }
        }
    }
}
