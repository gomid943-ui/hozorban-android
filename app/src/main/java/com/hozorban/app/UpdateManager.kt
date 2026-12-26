package com.hozorban.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

object UpdateManager {
    private const val PREFS = "hozorban_app_updates"
    private const val RELEASE_API = "https://api.github.com/repos/gomid943-ui/hozorban-android/releases/latest"
    private const val CHECK_INTERVAL_MS = 30 * 60 * 1000L
    @Volatile private var checking = false

    fun check(activity: Activity, force: Boolean = false, onResult: ((String) -> Unit)? = null) {
        fun report(message: String) {
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) {
                    onResult?.invoke(message) ?: Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                }
            }
        }
        if (activity.isFinishing || activity.isDestroyed) return
        val prefs = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
        val pendingUrl = prefs.getString("pending_url", null)
        if (!pendingUrl.isNullOrBlank()) {
            if (activity.packageManager.canRequestPackageInstalls()) {
                val tag = prefs.getString("pending_tag", "نسخه جدید") ?: "نسخه جدید"
                val digest = prefs.getString("pending_digest", null)
                prefs.edit().remove("pending_url").remove("pending_tag").remove("pending_digest").apply()
                report("مجوز نصب فعال شد؛ دریافت و نصب نسخه جدید آغاز می‌شود.")
                downloadAndInstall(activity, pendingUrl, tag, digest)
            } else {
                report("برای ادامه نصب به‌روزرسانی، مجوز «نصب برنامه‌های ناشناس» را برای حضوربان فعال کنید و دوباره به برنامه برگردید.")
            }
            return
        }

        val now = System.currentTimeMillis()
        if (!force && now - prefs.getLong("last_check_at", 0L) < CHECK_INTERVAL_MS) return
        synchronized(this) {
            if (checking) {
                report("بررسی دیگری در حال انجام است؛ چند لحظه صبر کنید.")
                return
            }
            checking = true
        }

        thread(name = "HozorbanUpdateCheck") {
            try {
                val connection = (URL(RELEASE_API).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 15000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "Hozorban-Android-Updater")
                }
                val release = try {
                    val code = connection.responseCode
                    if (code != HttpURLConnection.HTTP_OK) {
                        throw IllegalStateException("ارتباط با سرور به‌روزرسانی ناموفق بود (HTTP $code).")
                    }
                    JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                } finally {
                    connection.disconnect()
                }

                // Only successful release lookups consume the retry interval.
                prefs.edit().putLong("last_check_at", System.currentTimeMillis()).apply()
                val tag = release.optString("tag_name")
                val latestCode = Regex("""employee-android-build-(\d+)""").find(tag)
                    ?.groupValues?.getOrNull(1)?.toLongOrNull()
                    ?: throw IllegalStateException("شماره نسخه در پاسخ سرور معتبر نیست.")
                val packageInfo = activity.packageManager.getPackageInfo(activity.packageName, 0)
                val installedCode = if (Build.VERSION.SDK_INT >= 28) packageInfo.longVersionCode else packageInfo.versionCode.toLong()
                if (latestCode <= installedCode) {
                    report("نسخه شما به‌روز است (نسخه $installedCode).")
                    return@thread
                }

                val assets = release.optJSONArray("assets")
                    ?: throw IllegalStateException("فهرست فایل‌های نسخه جدید دریافت نشد.")
                var apkUrl: String? = null
                var digest: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    if (asset.optString("name") == "app-release.apk") {
                        apkUrl = asset.optString("browser_download_url").takeIf { it.startsWith("https://") }
                        digest = asset.optString("digest").removePrefix("sha256:")
                            .takeIf { it.matches(Regex("[a-fA-F0-9]{64}")) }
                        break
                    }
                }
                val downloadUrl = apkUrl
                    ?: throw IllegalStateException("فایل نصب نسخه جدید در انتشار پیدا نشد.")
                val prefsNow = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
                val lastPromptTag = prefsNow.getString("last_prompt_tag", null)
                val lastPromptAt = prefsNow.getLong("last_prompt_at", 0L)
                if (!force && lastPromptTag == tag && System.currentTimeMillis() - lastPromptAt < 24 * 60 * 60 * 1000L) {
                    report("نسخه جدید $latestCode شناسایی شد؛ اعلان آن قبلاً نمایش داده شده است.")
                    return@thread
                }

                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    AlertDialog.Builder(activity)
                        .setTitle("به‌روزرسانی حضوربان")
                        .setMessage("نسخه جدید حضوربان ($latestCode) آماده است. برای دریافت و نصب آن اقدام کنید.")
                        .setPositiveButton("دریافت و نصب") { _, _ ->
                            prefsNow.edit().putString("last_prompt_tag", tag)
                                .putLong("last_prompt_at", System.currentTimeMillis()).apply()
                            beginUpdate(activity, downloadUrl, tag, digest)
                        }
                        .setNegativeButton("بعداً") { _, _ ->
                            prefsNow.edit().putString("last_prompt_tag", tag)
                                .putLong("last_prompt_at", System.currentTimeMillis()).apply()
                        }
                        .setCancelable(true)
                        .show()
                }
            } catch (e: Exception) {
                report("بررسی به‌روزرسانی ناموفق بود: ${e.message ?: "خطای ناشناخته"}")
                // Update checks are best-effort and must never block login or attendance.
            } finally {
                checking = false
            }
        }
    }

    private fun showError(activity: Activity, title: String, error: Exception? = null) {
        val detail = error?.let { it.message ?: it.javaClass.simpleName } ?: ""
        val message = if (detail.isBlank()) title else "$title\n\nجزئیات: $detail"
        activity.runOnUiThread {
            if (!activity.isFinishing && !activity.isDestroyed) {
                AlertDialog.Builder(activity)
                    .setTitle("خطا در به‌روزرسانی")
                    .setMessage(message)
                    .setPositiveButton("باشه", null)
                    .setCancelable(true)
                    .show()
            }
        }
    }

    private fun beginUpdate(activity: Activity, url: String, tag: String, digest: String?) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            val prefs = activity.getSharedPreferences(PREFS, Activity.MODE_PRIVATE)
            prefs.edit().putString("pending_url", url).putString("pending_tag", tag)
                .putString("pending_digest", digest).apply()
            try {
                showError(activity, "برای نصب نسخه جدید، اجازه «نصب برنامه‌های ناشناس» را برای حضوربان فعال کنید؛ سپس به برنامه برگردید.")
                activity.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:${activity.packageName}"))
                )
            } catch (_: Exception) {
                showError(activity, "بازکردن تنظیمات مجوز نصب ناموفق بود؛ از تنظیمات اندروید، اجازه نصب برنامه ناشناس را برای حضوربان فعال کنید.")
            }
            return
        }
        downloadAndInstall(activity, url, tag, digest)
    }

    private fun downloadAndInstall(activity: Activity, url: String, tag: String, expectedDigest: String?) {
        Toast.makeText(activity, "در حال دریافت به‌روزرسانی حضوربان…", Toast.LENGTH_LONG).show()
        thread(name = "HozorbanApkDownload") {
            var tempFile: File? = null
            try {
                val connection = (URL(url).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "Hozorban-Android-Updater")
                }
                try {
                    if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                        throw IllegalStateException("دریافت فایل به‌روزرسانی ناموفق بود.")
                    }
                    val dir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                        ?: throw IllegalStateException("فضای ذخیره‌سازی در دسترس نیست.")
                    if (!dir.exists()) dir.mkdirs()
                    tempFile = File(dir, "hozorban-update.apk.part")
                    FileOutputStream(tempFile!!).use { output -> connection.inputStream.use { it.copyTo(output) } }
                } finally {
                    connection.disconnect()
                }

                val file = tempFile ?: throw IllegalStateException("فایل به‌روزرسانی دریافت نشد.")
                if (file.length() < 500_000L) throw IllegalStateException("فایل دریافتی معتبر نیست.")
                if (!expectedDigest.isNullOrBlank()) {
                    val actual = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                        .joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expectedDigest, ignoreCase = true)) {
                        throw IllegalStateException("اعتبارسنجی فایل به‌روزرسانی ناموفق بود.")
                    }
                }
                val apk = File(file.parentFile, "hozorban-update.apk")
                if (apk.exists()) apk.delete()
                if (!file.renameTo(apk)) throw IllegalStateException("ذخیره فایل نصب ناموفق بود.")

                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    try {
                        val uri = FileProvider.getUriForFile(
                            activity, "${activity.packageName}.fileprovider", apk
                        )
                        val installIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        activity.startActivity(installIntent)
                    } catch (e: Exception) {
                        showError(activity, "بازکردن نصب‌کننده ناموفق بود", e)
                    }
                }
            } catch (e: Exception) {
                tempFile?.delete()
                activity.runOnUiThread {
                    if (!activity.isFinishing && !activity.isDestroyed) {
                        showError(activity, "دریافت یا آماده‌سازی به‌روزرسانی ناموفق بود", e)
                    }
                }
            }
        }
    }
}
