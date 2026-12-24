package com.hozorban.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import kotlin.concurrent.thread

/**
 * Shown shortly before the scheduled shift end so the employee can decide in advance.
 * The employee decides: stay for overtime (and says how many hours) or leave (exit is recorded at the end of the shift).
 */
class OvertimeActivity : Activity() {

    private var chosenHours = 0.0
    private lateinit var customInput: EditText
    private lateinit var message: TextView
    private lateinit var submitButton: Button
    private lateinit var lateFinishButton: Button
    private var shiftEnded = false
    private val choiceButtons = mutableListOf<Button>()

    private fun dp(v: Int) = Ui.dp(this, v)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.layoutDirection = View.LAYOUT_DIRECTION_RTL
        col.setPadding(dp(20), dp(18), dp(20), dp(18))

        val header = TextView(this).apply {
            text = "پایان شیفت نزدیک است"
            textSize = 19f; setTextColor(Ui.TEXT); typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        }
        col.addView(header)
        val subtitle = TextView(this).apply {
            text = "خروج ثبت نشده است. اضافه‌کار می‌مانید؟ اگر بله، چند ساعت (از پایان شیفت)؟"
            setTextColor(Ui.MUTED); gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(10))
        }
        col.addView(subtitle)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        for (h in listOf(1.0, 2.0, 3.0, 4.0)) {
            val b = Button(this).apply { text = Jalali.faDigits(h.toInt().toString()) + " ساعت"; textSize = 13f }
            Ui.outlineButton(b)
            b.setOnClickListener {
                chosenHours = h
                customInput.setText("")
                choiceButtons.forEach { Ui.outlineButton(it) }
                Ui.goldButton(b)
            }
            choiceButtons.add(b)
            row.addView(b, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        col.addView(row)

        customInput = EditText(this).apply {
            hint = "مدت دلخواه به ساعت (مثلاً 1.5)"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine()
        }
        Ui.field(customInput)
        col.addView(customInput, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        submitButton = Button(this).apply { text = "ثبت اضافه‌کاری" }
        Ui.goldButton(submitButton)
        submitButton.setOnClickListener { submitOvertime() }
        col.addView(submitButton, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(12) })

        val no = Button(this).apply { text = "اضافه‌کار نمی‌مانم؛ خروج در پایان شیفت ثبت شود" }
        Ui.outlineButton(no)
        no.setOnClickListener { checkoutAtShiftEnd() }
        col.addView(no, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) })

        lateFinishButton = Button(this).apply {
            text = "اضافه‌کاری تمام شده؛ خروج همین الان ثبت شود"
            visibility = View.GONE
        }
        Ui.outlineButton(lateFinishButton)
        lateFinishButton.setOnClickListener { finishLateOvertime() }
        col.addView(lateFinishButton, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(8) })

        val later = Button(this).apply { text = "بعداً" }
        Ui.outlineButton(later)
        later.setOnClickListener { finish() }
        col.addView(later, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(8) })

        message = TextView(this).apply { gravity = Gravity.CENTER; setTextColor(Ui.MUTED); setPadding(0, dp(8), 0, 0) }
        col.addView(message)
        setContentView(col)

        // If opened after shift end, allow recording actual checkout now or planning more time from now.
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: return@thread
                val st = JSONObject(SupabaseApi.request("/rest/v1/rpc/my_shift_status", "{}", token))
                val ended = st.optBoolean("shift_over", false)
                runOnUiThread {
                    shiftEnded = ended
                    if (ended) {
                        header.text = "پایان شیفت گذشته است"
                        subtitle.text = "اگر اضافه‌کاری‌تان تمام شده، خروج همین الان را ثبت کنید؛ اگر هنوز مشغولید، مدت ادامه کار را انتخاب کنید."
                        submitButton.text = "از الان به مدت انتخاب‌شده اضافه‌کاری می‌مانم"
                        lateFinishButton.visibility = View.VISIBLE
                    }
                }
            } catch (_: Exception) { }
        }
    }

    private fun say(text: String, error: Boolean = false) = runOnUiThread {
        message.setTextColor(if (error) Ui.ERROR else Ui.MUTED)
        message.text = text
    }

    private fun submitOvertime() {
        val custom = customInput.text.toString().trim().replace('٫', '.').toDoubleOrNull()
        val hours = custom ?: chosenHours
        if (hours <= 0.0 || hours > 12.0) {
            say("مدت اضافه‌کاری را انتخاب کنید (۱۵ دقیقه تا ۱۲ ساعت).", true)
            return
        }
        say("در حال ثبت...")
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                SupabaseApi.request("/rest/v1/rpc/set_overtime_plan", JSONObject().put("p_hours", hours).toString(), token)
                runOnUiThread { finish() }
            } catch (e: Exception) {
                say("ثبت ناموفق بود: ${e.message}", true)
            }
        }
    }

    private fun finishLateOvertime() {
        say("در حال ثبت پایان کار و خروج واقعی شما...")
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                val res = JSONObject(SupabaseApi.request("/rest/v1/rpc/finish_late_overtime", "{}", token))
                if (!res.optBoolean("success", false)) throw Exception("ثبت خروج انجام نشد.")
                val hours = res.optDouble("overtime_hours", 0.0)
                runOnUiThread {
                    say("خروج ثبت شد. اضافه‌کاری محاسبه‌شده: " + String.format("%.2f", hours) + " ساعت")
                    finish()
                }
            } catch (e: Exception) {
                say("ثبت خروج ناموفق بود: ${e.message}", true)
            }
        }
    }

    private fun checkoutAtShiftEnd() {
        say("در حال ثبت تصمیم شما...")
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                val status = JSONObject(SupabaseApi.request("/rest/v1/rpc/my_shift_status", "{}", token))
                val rpc = if (status.optBoolean("shift_over", false)) "checkout_at_shift_end" else "decline_overtime"
                val res = JSONObject(SupabaseApi.request("/rest/v1/rpc/$rpc", "{}", token))
                if (!res.optBoolean("success", false)) throw Exception("تصمیم ثبت نشد.")
                runOnUiThread {
                    finish()
                }
            } catch (e: Exception) {
                say("خطا: ${e.message}", true)
            }
        }
    }
}
