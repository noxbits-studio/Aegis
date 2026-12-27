package com.aegis.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.aegis.app.ui.localization.translateFormat
import com.aegis.app.ui.localization.translateText

object AegisUpdateNotifier {
    const val CHANNEL_ID = "aegis_updates"
    const val NOTIFICATION_ID = 4201
    const val JOB_ID = 4202
    const val EXTRA_OPEN_UPDATE_DIALOG = "com.aegis.app.OPEN_UPDATE_DIALOG"

    private const val PREFS_NAME = "aegis_prefs"
    private const val KEY_NOTIF_ENABLED = "update_notif_enabled"
    private const val KEY_LAST_NOTIFIED_TAG = "last_notified_update_tag"
    private const val KEY_SKIPPED_TAG = "skipped_update_tag"

    // Periodic check every 6 hours (with 1 hour flex)
    private const val PERIODIC_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val FLEX_INTERVAL_MS = 60L * 60L * 1000L

    fun isEnabled(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_NOTIF_ENABLED, true)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_NOTIF_ENABLED, enabled).apply()
        if (enabled) {
            ensureChannel(context)
            schedulePeriodicCheck(context)
        } else {
            cancelPeriodicCheck(context)
            dismissNotification(context)
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun syncSchedule(context: Context) {
        if (isEnabled(context) && hasNotificationPermission(context)) {
            ensureChannel(context)
            schedulePeriodicCheck(context)
        } else if (!isEnabled(context)) {
            cancelPeriodicCheck(context)
        }
    }

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val name = translateText("Pembaruan Aegis")
        val desc = translateText("Pemberitahuan saat versi baru Aegis tersedia di GitHub")
        val channel = NotificationChannel(
            CHANNEL_ID,
            name,
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = desc
        }
        nm.createNotificationChannel(channel)
    }

    fun schedulePeriodicCheck(context: Context) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        // Avoid resetting the countdown if already scheduled
        if (scheduler.getPendingJob(JOB_ID) != null) return

        val component = ComponentName(context, AegisUpdateCheckService::class.java)
        val jobInfo = JobInfo.Builder(JOB_ID, component)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(PERIODIC_INTERVAL_MS, FLEX_INTERVAL_MS)
            .setPersisted(true)
            .build()
        try {
            scheduler.schedule(jobInfo)
        } catch (_: Exception) {
            // Ignore if system refuses persisted scheduling (e.g. restricted background)
        }
    }

    fun cancelPeriodicCheck(context: Context) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        scheduler.cancel(JOB_ID)
    }

    fun dismissNotification(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(NOTIFICATION_ID)
    }

    fun markNotifiedTag(context: Context, tag: String) {
        if (tag.isBlank()) return
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_NOTIFIED_TAG, tag)
            .apply()
    }

    fun shouldNotifyForTag(context: Context, tag: String): Boolean {
        if (tag.isBlank()) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val skipped = prefs.getString(KEY_SKIPPED_TAG, "").orEmpty()
        if (skipped.equals(tag, ignoreCase = true)) return false
        val lastNotified = prefs.getString(KEY_LAST_NOTIFIED_TAG, "").orEmpty()
        if (lastNotified.equals(tag, ignoreCase = true)) return false
        return true
    }

    fun showUpdateNotification(context: Context, info: AppUpdateInfo) {
        if (!isEnabled(context) || !hasNotificationPermission(context)) return
        if (!info.isUpdateAvailable || info.latestTag.isBlank()) return

        ensureChannel(context)

        val tapIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_UPDATE_DIALOG, true)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(context, NOTIFICATION_ID, tapIntent, piFlags)

        val title = translateFormat("Pembaruan Aegis %s tersedia", info.latestTag)
        val shortBody = translateFormat("Versi %1\$s → %2\$s · ketuk untuk perbarui", info.currentVersion, info.latestTag)
        val cleanNotes = info.changelog
            .lines()
            .map { it.trim().removePrefix("#").trim() }
            .filter { it.isNotEmpty() }
            .take(5)
            .joinToString("\n")
        val expandedText = if (cleanNotes.isNotBlank()) "$shortBody\n$cleanNotes" else shortBody

        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_aegis)
            .setContentTitle(title)
            .setContentText(shortBody)
            .setStyle(Notification.BigTextStyle().bigText(expandedText))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_RECOMMENDATION)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        try {
            nm.notify(NOTIFICATION_ID, notification)
            markNotifiedTag(context, info.latestTag)
        } catch (_: SecurityException) {
            // Permission revoked concurrently
        }
    }
}
