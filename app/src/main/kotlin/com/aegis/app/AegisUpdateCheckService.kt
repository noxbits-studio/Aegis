package com.aegis.app

import android.app.job.JobParameters
import android.app.job.JobService
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class AegisUpdateCheckService : JobService() {
    private val cancelled = AtomicBoolean(false)

    override fun onStartJob(params: JobParameters?): Boolean {
        val ctx = applicationContext
        if (!AegisUpdateNotifier.isEnabled(ctx) || !AegisUpdateNotifier.hasNotificationPermission(ctx)) {
            return false
        }

        cancelled.set(false)
        thread(start = true, isDaemon = true, name = "AegisUpdateCheckJob") {
            var needsReschedule = false
            try {
                if (cancelled.get()) return@thread
                val currentVersion = AegisRootBridge.resolveCurrentVersionForBackground(ctx)
                val info = AegisRootBridge.checkForGithubUpdate(
                    currentVersion = currentVersion,
                    allowRootFallback = false,
                )
                if (!cancelled.get()) {
                    if (info.isUpdateAvailable && AegisUpdateNotifier.shouldNotifyForTag(ctx, info.latestTag)) {
                        AegisUpdateNotifier.showUpdateNotification(ctx, info)
                    } else if (info.errorMessage.isNotBlank()) {
                        needsReschedule = true
                    }
                }
            } catch (_: Exception) {
                needsReschedule = false
            } finally {
                if (!cancelled.get()) {
                    jobFinished(params, needsReschedule)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        cancelled.set(true)
        return true
    }
}
