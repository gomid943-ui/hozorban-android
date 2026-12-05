package com.hozorban.app

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.os.Bundle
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

/** Leave and mission requests (same tables as the web app: leave_requests / mission_requests). */
class RequestsActivity : Activity() {

    private val tehran = ZoneOffset.ofHoursMinutes(3, 30)

    private val leaveTypes = listOf("annual" to "استحقاقی", "sick" to "استعلاجی", "unpaid" to "بدون حقوق")
    private val durationTypes = listOf("daily" to "روزانه", "hourly" to "ساعتی")
    private val statusLabels = mapOf("pending" to "در انتظار بررسی", "approved" to "تأیید شده", "rejected" to "رد شده")

    private lateinit var leaveForm: LinearLayout
    private lateinit var missionForm: LinearLayout
    private lateinit var leaveTab: Button
    private lateinit var missionTab: Button
    private lateinit var externalTab: Button
    // "mission" or "external_work" (کار خارج از شرکت): both use the mission form and the mission_requests table
    private var requestKind = "mission"
    private val kindLabel get() = if (requestKind == "external_work") "کار خارج از شرکت" else "مأموریت"
    private lateinit var messageText: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var submitLeave: Button
    private lateinit var submitMission: Button

    // leave form
    private lateinit var leaveTypeSpinner: Spinner
    private lateinit var durationSpinner: Spinner
    private lateinit var leaveStart: JalaliDatePicker
    private lateinit var leaveEnd: JalaliDatePicker
    private lateinit var leaveTimesBox: LinearLayout
    private lateinit var leaveStartTimeBtn: Button
    private lateinit var leaveEndTimeBtn: Button
    private lateinit var leaveDescription: EditText
    private var leaveStartTime = ""
    private var leaveEndTime = ""

    // mission form
    private lateinit var destination: EditText
    private lateinit var missionStartDate: JalaliDatePicker
    private lateinit var missionEndDate: JalaliDatePicker
    private lateinit var missionStartTimeBtn: Button
    private lateinit var missionEndTimeBtn: Button
    private lateinit var missionDescription: EditText
    private var missionStartTime = ""
    private var missionEndTime = ""

    private var employeeId: Long? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.setPadding(0, dp(12), 0, dp(2))
        return t
    }

    private fun spinner(items: List<String>): Spinner {
        val s = Spinner(this)
        s.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, items)
        return s
    }

    private fun timeButton(onPicked: (String) -> Unit): Button {
        val b = Button(this)
        b.text = "انتخاب ساعت"
        b.setOnClickListener {
            TimePickerDialog(this, { _, h, m ->
                val text = "%02d:%02d".format(java.util.Locale.US, h, m) // sent to the server: always Latin digits
                b.text = Jalali.faDigits(text)
                onPicked(text)
            }, 8, 0, true).show()
        }
        return b
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setPadding(dp(20), dp(24), dp(20), dp(24))

        val title = TextView(this)
        title.text = "مرخصی، مأموریت و کار خارج از شرکت"
        title.textSize = 24f
        title.setTextColor(Ui.GOLD)
        title.gravity = Gravity.CENTER
        root.addView(title)

        val tabs = LinearLayout(this)
        tabs.orientation = LinearLayout.HORIZONTAL
        leaveTab = Button(this).apply { text = "درخواست مرخصی" }
        missionTab = Button(this).apply { text = "درخواست مأموریت" }
        externalTab = Button(this).apply { text = "کار خارج از شرکت" }
        val tabLp = { LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        tabs.addView(leaveTab, tabLp())
        tabs.addView(missionTab, tabLp())
        tabs.addView(externalTab, tabLp())
        root.addView(tabs)

        buildLeaveForm()
        buildMissionForm()
        root.addView(leaveForm)
        root.addView(missionForm)

        messageText = TextView(this)
        messageText.gravity = Gravity.CENTER
        messageText.setPadding(0, dp(10), 0, dp(10))
        root.addView(messageText)

        val historyTitle = TextView(this)
        historyTitle.text = "سوابق درخواست‌ها"
        historyTitle.textSize = 18f
        root.addView(historyTitle)

        listBox = LinearLayout(this)
        listBox.orientation = LinearLayout.VERTICAL
        root.addView(listBox)

        val refresh = Button(this)
        refresh.text = "به‌روزرسانی"
        refresh.setOnClickListener { loadHistory() }
        root.addView(refresh)

        val back = Button(this)
        back.text = "بازگشت"
        back.setOnClickListener { finish() }
        root.addView(back)

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)
        Ui.skin(scroll)

        leaveTab.setOnClickListener { showTab("leave") }
        missionTab.setOnClickListener { showTab("mission") }
        externalTab.setOnClickListener { showTab("external_work") }
        showTab("leave")
    }

    // The manager approves or rejects on the web panel, so the list is reloaded every time the screen
    // comes back and then every 30 seconds while it stays open.
    private val refreshHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val refreshTask = object : Runnable {
        override fun run() {
            loadHistory()
            refreshHandler.postDelayed(this, 30_000L)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshHandler.removeCallbacks(refreshTask)
        refreshHandler.post(refreshTask)
    }

    override fun onPause() {
        refreshHandler.removeCallbacks(refreshTask)
        super.onPause()
    }

    private fun showTab(mode: String) {
        val leave = mode == "leave"
        if (!leave) requestKind = mode
        leaveForm.visibility = if (leave) View.VISIBLE else View.GONE
        missionForm.visibility = if (leave) View.GONE else View.VISIBLE
        leaveTab.isEnabled = !leave
        missionTab.isEnabled = mode != "mission"
        externalTab.isEnabled = mode != "external_work"
        if (!leave) {
            destination.hint = if (mode == "external_work") "محل انجام کار" else "مقصد مأموریت"
            submitMission.text = "ثبت درخواست $kindLabel"
        }
        messageText.text = ""
    }

    // ------------------------------------------------------------ forms

    private fun buildLeaveForm() {
        leaveForm = LinearLayout(this)
        leaveForm.orientation = LinearLayout.VERTICAL

        leaveTypeSpinner = spinner(leaveTypes.map { it.second })
        durationSpinner = spinner(durationTypes.map { it.second })
        leaveStart = JalaliDatePicker(this)
        leaveEnd = JalaliDatePicker(this)
        leaveDescription = EditText(this).apply { hint = "توضیحات (اختیاری)"; minLines = 2 }

        leaveTimesBox = LinearLayout(this)
        leaveTimesBox.orientation = LinearLayout.VERTICAL
        leaveStartTimeBtn = timeButton { leaveStartTime = it }
        leaveEndTimeBtn = timeButton { leaveEndTime = it }
        leaveTimesBox.addView(label("ساعت شروع"))
        leaveTimesBox.addView(leaveStartTimeBtn)
        leaveTimesBox.addView(label("ساعت پایان"))
        leaveTimesBox.addView(leaveEndTimeBtn)
        leaveTimesBox.visibility = View.GONE

        durationSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) {
                leaveTimesBox.visibility = if (durationTypes[pos].first == "hourly") View.VISIBLE else View.GONE
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }

        submitLeave = Button(this).apply { text = "ثبت درخواست مرخصی" }
        submitLeave.setOnClickListener { submitLeaveRequest() }

        leaveForm.addView(label("نوع مرخصی"))
        leaveForm.addView(leaveTypeSpinner)
        leaveForm.addView(label("نوع درخواست"))
        leaveForm.addView(durationSpinner)
        leaveForm.addView(label("تاریخ شروع"))
        leaveForm.addView(leaveStart)
        leaveForm.addView(label("تاریخ پایان"))
        leaveForm.addView(leaveEnd)
        leaveForm.addView(leaveTimesBox)
        leaveForm.addView(leaveDescription)
        leaveForm.addView(submitLeave)
    }

    private fun buildMissionForm() {
        missionForm = LinearLayout(this)
        missionForm.orientation = LinearLayout.VERTICAL

        destination = EditText(this).apply { hint = "مقصد مأموریت" }
        missionStartDate = JalaliDatePicker(this)
        missionEndDate = JalaliDatePicker(this)
        missionStartTimeBtn = timeButton { missionStartTime = it }
        missionEndTimeBtn = timeButton { missionEndTime = it }
        missionDescription = EditText(this).apply { hint = "توضیحات (اختیاری)"; minLines = 2 }

        submitMission = Button(this).apply { text = "ثبت درخواست مأموریت" }
        submitMission.setOnClickListener { submitMissionRequest() }

        missionForm.addView(destination)
        missionForm.addView(label("تاریخ شروع"))
        missionForm.addView(missionStartDate)
        missionForm.addView(missionStartTimeBtn)
        missionForm.addView(label("تاریخ پایان"))
        missionForm.addView(missionEndDate)
        missionForm.addView(missionEndTimeBtn)
        missionForm.addView(missionDescription)
        missionForm.addView(submitMission)
    }

    private fun say(text: String, error: Boolean = false) = runOnUiThread {
        messageText.text = text
        messageText.setTextColor(if (error) Ui.ERROR else Ui.TEXT)
    }

    // ------------------------------------------------------------ server

    /** The employee row id for the signed-in user (needed for inserts), cached after the first lookup. */
    private fun ensureEmployeeId(token: String): Long {
        employeeId?.let { return it }
        val uid = SupabaseApi.userId(token) ?: throw Exception("نشست شما معتبر نیست؛ دوباره وارد شوید.")
        val res = SupabaseApi.request(
            "/rest/v1/employees?select=id,is_active&user_id=eq.$uid", null, token, "GET"
        )
        val arr = JSONArray(res)
        if (arr.length() == 0) throw Exception("برای این حساب، پرونده کارمندی پیدا نشد.")
        val row = arr.getJSONObject(0)
        if (!row.isNull("is_active") && !row.optBoolean("is_active", true)) {
            throw Exception("حساب شما غیرفعال شده است؛ با مدیر مجموعه تماس بگیرید.")
        }
        val id = row.getLong("id")
        employeeId = id
        return id
    }

    private fun insertRequest(table: String, row: JSONObject, onDone: () -> Unit) {
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext)
                    ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                row.put("employee_id", ensureEmployeeId(token))
                row.put("status", "pending")
                SupabaseApi.request(
                    "/rest/v1/$table", row.toString(), token, "POST", mapOf("Prefer" to "return=minimal")
                )
                runOnUiThread { onDone() }
                loadHistory()
            } catch (e: Exception) {
                say("ثبت درخواست ناموفق بود: ${e.message}", true)
                runOnUiThread { submitLeave.isEnabled = true; submitMission.isEnabled = true }
            }
        }
    }

    private fun submitLeaveRequest() {
        val start = leaveStart.iso
        val end = leaveEnd.iso
        val hourly = durationTypes[durationSpinner.selectedItemPosition].first == "hourly"

        if (end < start) { say("تاریخ پایان نمی‌تواند قبل از تاریخ شروع باشد.", true); return }
        if (hourly) {
            if (start != end) { say("برای مرخصی ساعتی، تاریخ شروع و پایان باید یکسان باشد.", true); return }
            if (leaveStartTime.isEmpty() || leaveEndTime.isEmpty() || leaveEndTime <= leaveStartTime) {
                say("ساعت شروع و پایان مرخصی را درست وارد کنید.", true); return
            }
        }

        val row = JSONObject()
            .put("leave_type", leaveTypes[leaveTypeSpinner.selectedItemPosition].first)
            .put("duration_type", durationTypes[durationSpinner.selectedItemPosition].first)
            .put("start_date", start)
            .put("end_date", end)
            .put("start_time", if (hourly) leaveStartTime else JSONObject.NULL)
            .put("end_time", if (hourly) leaveEndTime else JSONObject.NULL)
            .put("description", leaveDescription.text.toString().trim())

        submitLeave.isEnabled = false
        submitMission.isEnabled = false
        say("در حال ثبت…")
        insertRequest("leave_requests", row) {
            leaveDescription.setText("")
            leaveStartTime = ""; leaveEndTime = ""
            leaveStartTimeBtn.text = "انتخاب ساعت"; leaveEndTimeBtn.text = "انتخاب ساعت"
            submitLeave.isEnabled = true
            submitMission.isEnabled = true
            say("درخواست مرخصی با موفقیت ثبت شد.")
        }
    }

    private fun submitMissionRequest() {
        val dest = destination.text.toString().trim()
        if (dest.isEmpty()) { say(if (requestKind == "external_work") "محل انجام کار را وارد کنید." else "مقصد مأموریت را وارد کنید.", true); return }
        if (missionStartTime.isEmpty() || missionEndTime.isEmpty()) {
            say("ساعت شروع و پایان $kindLabel را انتخاب کنید.", true); return
        }

        // Times are Tehran local time (no daylight saving since 2022).
        val startAt = "${missionStartDate.iso}T$missionStartTime:00+03:30"
        val endAt = "${missionEndDate.iso}T$missionEndTime:00+03:30"
        if (!OffsetDateTime.parse(endAt).isAfter(OffsetDateTime.parse(startAt))) {
            say("زمان پایان $kindLabel باید بعد از زمان شروع باشد.", true); return
        }

        val row = JSONObject()
            .put("destination", dest)
            .put("start_at", startAt)
            .put("end_at", endAt)
            .put("description", missionDescription.text.toString().trim())
        // the default of the column is "mission", so a normal mission is sent exactly as before
        if (requestKind == "external_work") row.put("request_kind", "external_work")

        submitLeave.isEnabled = false
        submitMission.isEnabled = false
        say("در حال ثبت…")
        insertRequest("mission_requests", row) {
            destination.setText("")
            missionDescription.setText("")
            missionStartTime = ""; missionEndTime = ""
            missionStartTimeBtn.text = "انتخاب ساعت"; missionEndTimeBtn.text = "انتخاب ساعت"
            submitLeave.isEnabled = true
            submitMission.isEnabled = true
            say("درخواست $kindLabel با موفقیت ثبت شد.")
        }
    }

    // ------------------------------------------------------------ history

    private fun loadHistory() {
        runOnUiThread {
            if (listBox.childCount == 0) {
                listBox.addView(TextView(this).apply { text = "در حال دریافت…" })
            }
        }
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext)
                    ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                val id = ensureEmployeeId(token)

                val leave = JSONArray(SupabaseApi.request(
                    "/rest/v1/leave_requests?select=*&employee_id=eq.$id&order=created_at.desc", null, token, "GET"))
                val mission = JSONArray(SupabaseApi.request(
                    "/rest/v1/mission_requests?select=*&employee_id=eq.$id&order=created_at.desc", null, token, "GET"))

                val items = mutableListOf<Pair<JSONObject, Boolean>>()
                for (i in 0 until leave.length()) items.add(leave.getJSONObject(i) to true)
                for (i in 0 until mission.length()) items.add(mission.getJSONObject(i) to false)
                items.sortByDescending { it.first.optString("created_at") }

                runOnUiThread { renderHistory(items) }
            } catch (e: Exception) {
                runOnUiThread {
                    listBox.removeAllViews()
                    listBox.addView(TextView(this).apply { text = "خطا در دریافت درخواست‌ها: ${e.message}" })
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

    private fun renderHistory(items: List<Pair<JSONObject, Boolean>>) {
        listBox.removeAllViews()
        if (items.isEmpty()) {
            listBox.addView(TextView(this).apply { text = "هنوز درخواستی ثبت نکرده‌اید." })
            return
        }
        for ((o, isLeave) in items) {
            val title = if (isLeave) {
                "مرخصی " + (leaveTypes.firstOrNull { it.first == o.optString("leave_type") }?.second ?: "")
            } else if (o.optString("request_kind") == "external_work") "کار خارج از شرکت" else "مأموریت"

            val details = if (isLeave) {
                var d = Jalali.isoToText(o.optString("start_date")) + " تا " + Jalali.isoToText(o.optString("end_date"))
                if (o.optString("duration_type") == "hourly" && !o.isNull("start_time")) {
                    d += "\n" + Jalali.faDigits(o.optString("start_time").take(5)) + " تا " +
                        Jalali.faDigits(o.optString("end_time").take(5))
                }
                d
            } else {
                dateTimeText(o.optString("start_at")) + " تا " + dateTimeText(o.optString("end_at")) +
                    "\nمقصد: " + o.optString("destination")
            }

            val sb = StringBuilder(title)
                .append(" — ").append(statusLabels[o.optString("status")] ?: "نامشخص")
                .append("\n").append(details)
            if (!o.isNull("description") && o.optString("description").isNotEmpty()) {
                sb.append("\n").append(o.optString("description"))
            }
            if (!o.isNull("review_note") && o.optString("review_note").isNotEmpty()) {
                sb.append("\nتوضیح مدیر: ").append(o.optString("review_note"))
            }

            val card = TextView(this)
            card.text = sb.toString()
            card.setPadding(dp(12), dp(10), dp(12), dp(10))
            card.background = Ui.card(this); card.setTextColor(Ui.TEXT)
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 0, 0, dp(8))
            listBox.addView(card, lp)
        }
    }
}
