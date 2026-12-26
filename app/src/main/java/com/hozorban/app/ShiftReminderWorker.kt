package com.hozorban.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.media.AudioAttributes
import android.net.Uri
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Checks shift-end reminder conditions without relying on AttendanceActivity,
 * location permissions, GPS providers, or LocationTrackingService.
 */
class ShiftReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!SupabaseApi.hasSession(applicationContext)) return Result.success()

        return try {
            val token = SupabaseApi.validToken(applicationContext) ?: return Result.success()
            val status = JSONObject(
                SupabaseApi.request("/rest/v1/rpc/my_shift_status", "{}", token)
            )

            val needsPrompt = status.optBoolean("open", false) &&
                (status.optBoolean("prompt_due", false) || status.optBoolean("shift_over", false)) &&
                status.isNull("plan_hours")

            if (!needsPrompt) return Result.success()

            val prefs = applicationContext.getSharedPreferences("hozorban_notif", Context.MODE_PRIVATE)
            val lastPrompt = prefs.getLong("last_overtime_prompt_at", 0L)
            val now = System.currentTimeMillis()
            if (now - lastPrompt <= 30L * 60L * 1000L) return Result.success()

            val ended = status.optBoolean("shift_over", false)
            val title = if (ended) "تصمیم پایان شیفت لازم است" else "پایان شیفت نزدیک است"
            val message = if (ended)
                "شیفت شما تمام شده اما تصمیمی درباره اضافه‌کاری ثبت نشده است. برای ثبت خروج یا اضافه‌کاری وارد شوید."
            else
                "شیفت شما تا ۱۵ دقیقه دیگر تمام می‌شود. برای ثبت اضافه‌کاری یا خروج در پایان شیفت تصمیم بگیرید."

            val manager = applicationContext.getSystemService(NotificationManager::class.java)
            val channelId = "hozorban_alerts_custom_v4"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val sound = Uri.parse("android.resource://${applicationContext.packageName}/${R.raw.hozorban_alert}")
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val channel = NotificationChannel(
                    channelId, "هشدارهای صوتی حضوربان", NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    setSound(sound, audioAttributes)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 400, 200, 400)
                }
                manager.createNotificationChannel(channel)
            }
            val pending = PendingIntent.getActivity(
                applicationContext,
                7,
                Intent(applicationContext, OvertimeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = Notification.Builder(applicationContext, channelId)
                .setContentTitle(title)
                .setContentText(message)
                .setStyle(Notification.BigTextStyle().bigText(message))
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()

            manager.notify(2003, notification)
            prefs.edit().putLong("last_overtime_prompt_at", now).apply()
            Result.success()
        } catch (e: Exception) {
            android.util.Log.e("Hozorban", "Independent shift reminder check failed", e)
            Result.retry()
        }
    }
}

object ShiftReminderScheduler {
    private const val PERIODIC_NAME = "independent_shift_reminder_periodic"
    private const val IMMEDIATE_NAME = "independent_shift_reminder_immediate"

    fun schedule(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val periodic = PeriodicWorkRequestBuilder<ShiftReminderWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodic
        )

        val immediate = OneTimeWorkRequestBuilder<ShiftReminderWorker>()
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_NAME,
            ExistingWorkPolicy.KEEP,
            immediate
        )
    }
}
