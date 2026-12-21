package com.hozorban.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.concurrent.thread

/** End-of-day report: a voice message (up to 5 minutes) and/or a text note, saved to daily_reports. */
class DailyReportActivity : Activity() {

    private val micPermissionCode = 2001
    private val maxSeconds = 300
    private val tehran = ZoneOffset.ofHoursMinutes(3, 30)

    private lateinit var recordButton: Button
    private lateinit var stopButton: Button
    private lateinit var playButton: Button
    private lateinit var discardButton: Button
    private lateinit var timerText: TextView
    private lateinit var noteInput: EditText
    private lateinit var submitButton: Button
    private lateinit var messageText: TextView
    private lateinit var listBox: LinearLayout

    private val handler = Handler(Looper.getMainLooper())
    private var recorder: MediaRecorder? = null
    private var recordFile: File? = null
    private var recordedSeconds = 0
    private var startedAt = 0L
    private var hasRecording = false
    private var previewPlayer: MediaPlayer? = null
    private var historyPlayer: MediaPlayer? = null

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private val tick = object : Runnable {
        override fun run() {
            val sec = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
            timerText.text = Jalali.faDigits("%d:%02d".format(sec / 60, sec % 60))
            if (sec >= maxSeconds) stopRecording() else handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setPadding(dp(20), dp(24), dp(20), dp(24))

        val title = TextView(this)
        title.text = "گزارش پایان روز"
        title.textSize = 24f
        title.setTextColor(Ui.GOLD)
        title.gravity = Gravity.CENTER
        root.addView(title)

        val introText = TextView(this)
        introText.text = "گزارش کارهای امروز را صوتی ضبط کنید (حداکثر ۵ دقیقه) و در صورت نیاز توضیح بنویسید."
        introText.setPadding(0, dp(8), 0, dp(8))
        root.addView(introText)

        recordButton = Button(this).apply { text = "🎙 شروع ضبط" }
        stopButton = Button(this).apply { text = "⏹ توقف"; visibility = View.GONE }
        playButton = Button(this).apply { text = "▶ شنیدن صدای ضبط‌شده"; visibility = View.GONE }
        discardButton = Button(this).apply { text = "حذف صدای ضبط‌شده"; visibility = View.GONE }
        timerText = TextView(this).apply { gravity = Gravity.CENTER; textSize = 20f }
        noteInput = EditText(this).apply { hint = "توضیح متنی (اختیاری)"; minLines = 3 }
        submitButton = Button(this).apply { text = "ارسال گزارش" }
        messageText = TextView(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(10)) }

        root.addView(recordButton)
        root.addView(stopButton)
        root.addView(timerText)
        root.addView(playButton)
        root.addView(discardButton)
        root.addView(noteInput)
        root.addView(submitButton)
        root.addView(messageText)

        val historyTitle = TextView(this).apply { text = "گزارش‌های اخیر"; textSize = 18f }
        root.addView(historyTitle)
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)

        val back = Button(this).apply { text = "بازگشت" }
        back.setOnClickListener { finish() }
        root.addView(back)

        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.addView(root)
        setContentView(scroll)
        Ui.skin(scroll)

        recordButton.setOnClickListener { startRecording() }
        stopButton.setOnClickListener { stopRecording() }
        playButton.setOnClickListener { togglePreview() }
        discardButton.setOnClickListener { discardRecording() }
        submitButton.setOnClickListener { submit() }

        loadHistory()
    }

    override fun onPause() {
        // the microphone must not stay open when the screen is left
        if (recorder != null) stopRecording()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { recorder?.release() } catch (e: Exception) {}
        previewPlayer?.release()
        historyPlayer?.release()
        super.onDestroy()
    }

    private fun say(text: String, error: Boolean = false) = runOnUiThread {
        messageText.text = text
        messageText.setTextColor(if (error) Ui.ERROR else Ui.TEXT)
    }

    // ------------------------------------------------------------ recording

    @Suppress("DEPRECATION")
    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), micPermissionCode)
            return
        }
        previewPlayer?.release(); previewPlayer = null
        historyPlayer?.release(); historyPlayer = null

        try {
            val file = File(cacheDir, "daily_report.m4a")
            if (file.exists()) file.delete()
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64000)
            r.setAudioSamplingRate(32000)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()

            recorder = r
            recordFile = file
            hasRecording = false
            startedAt = System.currentTimeMillis()
            recordButton.visibility = View.GONE
            playButton.visibility = View.GONE
            discardButton.visibility = View.GONE
            stopButton.visibility = View.VISIBLE
            say("در حال ضبط…")
            handler.post(tick)
        } catch (e: Exception) {
            try { recorder?.release() } catch (x: Exception) {}
            recorder = null
            say("شروع ضبط ممکن نشد: ${e.message}", true)
        }
    }

    private fun stopRecording() {
        handler.removeCallbacks(tick)
        val r = recorder ?: return
        recorder = null
        recordedSeconds = ((System.currentTimeMillis() - startedAt) / 1000).toInt().coerceAtLeast(1)
        var ok = true
        try {
            r.stop()
        } catch (e: RuntimeException) {
            ok = false // stopped almost immediately: no usable data
        } finally {
            try { r.release() } catch (e: Exception) {}
        }

        stopButton.visibility = View.GONE
        recordButton.visibility = View.VISIBLE
        recordButton.text = "🎙 ضبط دوباره"

        val file = recordFile
        if (ok && file != null && file.exists() && file.length() > 0) {
            hasRecording = true
            playButton.visibility = View.VISIBLE
            discardButton.visibility = View.VISIBLE
            say("ضبط شد. می‌توانید بشنوید و ارسال کنید.")
        } else {
            hasRecording = false
            timerText.text = ""
            say("ضبط خیلی کوتاه بود؛ دوباره امتحان کنید.", true)
        }
    }

    private fun discardRecording() {
        previewPlayer?.release(); previewPlayer = null
        recordFile?.delete()
        hasRecording = false
        playButton.visibility = View.GONE
        discardButton.visibility = View.GONE
        recordButton.text = "🎙 شروع ضبط"
        timerText.text = ""
        messageText.text = ""
    }

    private fun togglePreview() {
        val file = recordFile ?: return
        val p = previewPlayer
        if (p != null) {
            p.release(); previewPlayer = null
            playButton.text = "▶ شنیدن صدای ضبط‌شده"
            return
        }
        try {
            val np = MediaPlayer()
            np.setDataSource(file.absolutePath)
            np.prepare()
            np.setOnCompletionListener { it.release(); previewPlayer = null; playButton.text = "▶ شنیدن صدای ضبط‌شده" }
            np.start()
            previewPlayer = np
            playButton.text = "⏹ توقف پخش"
        } catch (e: Exception) {
            say("پخش صدا ممکن نشد.", true)
        }
    }

    // ------------------------------------------------------------ submit

    private fun submit() {
        if (recorder != null) { say("ابتدا ضبط را متوقف کنید.", true); return }
        val note = noteInput.text.toString().trim()
        val file = recordFile
        val audio = hasRecording && file != null && file.exists()
        if (!audio && note.isEmpty()) { say("گزارش صوتی ضبط کنید یا متن بنویسید.", true); return }

        submitButton.isEnabled = false
        say("در حال ارسال…")

        thread {
            var uploadedPath: String? = null
            var token: String? = null
            try {
                token = SupabaseApi.validToken(applicationContext)
                    ?: throw Exception("نشست شما منقضی شده است؛ دوباره وارد شوید.")
                val employeeId = SupabaseApi.employeeId(token)
                val today = LocalDate.now(tehran).toString()

                if (audio) {
                    val uid = SupabaseApi.userId(token) ?: throw Exception("نشست شما معتبر نیست؛ دوباره وارد شوید.")
                    val path = "$uid/$today-${System.currentTimeMillis()}.m4a"
                    SupabaseApi.uploadObject("daily-voice", path, file!!.readBytes(), "audio/mp4", token)
                    uploadedPath = path
                }

                val row = JSONObject()
                    .put("employee_id", employeeId)
                    .put("report_date", today)
                    .put("text_note", if (note.isEmpty()) JSONObject.NULL else note)
                    .put("audio_path", uploadedPath ?: JSONObject.NULL)
                    .put("audio_seconds", if (audio) recordedSeconds else JSONObject.NULL)

                SupabaseApi.request("/rest/v1/daily_reports", row.toString(), token, "POST", mapOf("Prefer" to "return=minimal"))

                runOnUiThread {
                    noteInput.setText("")
                    discardRecording()
                    say("گزارش پایان روز ثبت شد. ممنون.")
                    submitButton.isEnabled = true
                }
                loadHistory()
            } catch (e: Exception) {
                if (uploadedPath != null && token != null) SupabaseApi.deleteObject("daily-voice", uploadedPath, token)
                say("ارسال گزارش ناموفق بود: ${e.message}", true)
                runOnUiThread { submitButton.isEnabled = true }
            }
        }
    }

    // ------------------------------------------------------------ history

    private fun loadHistory() {
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: return@thread
                val id = SupabaseApi.employeeId(token)
                val arr = JSONArray(SupabaseApi.request(
                    "/rest/v1/daily_reports?select=*&employee_id=eq.$id&order=created_at.desc&limit=10", null, token, "GET"))
                runOnUiThread { renderHistory(arr) }
            } catch (e: Exception) {
                // the list is only a convenience
            }
        }
    }

    private fun renderHistory(arr: JSONArray) {
        listBox.removeAllViews()
        if (arr.length() == 0) {
            listBox.addView(TextView(this).apply { text = "هنوز گزارشی ثبت نکرده‌اید." })
            return
        }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val time = try {
                val t = OffsetDateTime.parse(o.optString("created_at")).withOffsetSameInstant(tehran)
                Jalali.faDigits("%02d:%02d".format(t.hour, t.minute))
            } catch (e: Exception) { "" }

            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.setPadding(dp(12), dp(10), dp(12), dp(10))
            card.background = Ui.card(this)

            val sb = StringBuilder(Jalali.isoToText(o.optString("report_date"))).append("  ").append(time)
            if (!o.isNull("text_note")) sb.append("\n").append(o.optString("text_note"))
            card.addView(TextView(this).apply { text = sb.toString(); setTextColor(Ui.TEXT) })

            if (!o.isNull("audio_path")) {
                val path = o.optString("audio_path")
                val play = Button(this)
                play.text = "▶ پخش گزارش صوتی"
                play.setOnClickListener { playRemote(path, play) }
                card.addView(play)
            }

            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.setMargins(0, 0, 0, dp(8))
            listBox.addView(card, lp)
        }
    }

    private fun playRemote(path: String, button: Button) {
        if (historyPlayer != null) {
            historyPlayer?.release(); historyPlayer = null
            button.text = "▶ پخش گزارش صوتی"
            return
        }
        button.isEnabled = false
        thread {
            try {
                val token = SupabaseApi.validToken(applicationContext) ?: throw Exception("نشست منقضی شده است.")
                val url = SupabaseApi.signedUrl("daily-voice", path, token)
                runOnUiThread {
                    try {
                        val p = MediaPlayer()
                        p.setDataSource(url)
                        p.setOnPreparedListener { it.start(); button.isEnabled = true; button.text = "⏹ توقف پخش" }
                        p.setOnCompletionListener { it.release(); historyPlayer = null; button.text = "▶ پخش گزارش صوتی" }
                        p.setOnErrorListener { mp, _, _ -> mp.release(); historyPlayer = null; button.isEnabled = true; button.text = "▶ پخش گزارش صوتی"; true }
                        historyPlayer = p
                        p.prepareAsync()
                    } catch (e: Exception) {
                        button.isEnabled = true
                        say("پخش صدا ممکن نشد.", true)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { button.isEnabled = true }
                say("پخش صدا ممکن نشد: ${e.message}", true)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == micPermissionCode) {
            if (grantResults.any { it == PackageManager.PERMISSION_GRANTED }) startRecording()
            else say("برای ضبط گزارش صوتی، دسترسی میکروفون را فعال کنید.", true)
        }
    }
}
