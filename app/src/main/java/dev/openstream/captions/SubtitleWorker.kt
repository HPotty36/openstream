package dev.openstream.captions

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.openstream.App
import dev.openstream.MainActivity
import dev.openstream.R
import dev.openstream.subtitles.Stage
import dev.openstream.subtitles.SubtitleJob
import dev.openstream.subtitles.keyOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private const val WORK = "subtitles"
private const val CHANNEL = "subtitles"
private const val PROGRESS_ID = 31

/** Starts the queue, or adds a run after the one in progress so a newly queued video is not missed. */
fun enqueueSubtitles(context: Context, chargingOnly: Boolean, policy: ExistingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE) {
    val request = OneTimeWorkRequestBuilder<SubtitleWorker>()
        .setConstraints(Constraints.Builder().setRequiresCharging(chargingOnly).build())
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
}

/**
 * After the charging switch is turned. A run in progress goes on as it is; a run still waiting for the charger is
 * replaced by one under the new condition, so it does not hold back the queue.
 */
fun restartSubtitles(context: Context, chargingOnly: Boolean) {
    val jobs = (context.applicationContext as App).subtitleJobs
    if (!SubtitleWorker.running && jobs.next() != null) enqueueSubtitles(context, chargingOnly, ExistingWorkPolicy.REPLACE)
}

/** Works through the queue one video at a time, with a notification showing where it is. */
class SubtitleWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    override suspend fun doWork(): Result {
        val app = applicationContext as App
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "자막 만들기", NotificationManager.IMPORTANCE_LOW))
        running = true
        try {
            while (true) {
                val job = app.subtitleJobs.next() ?: break
                foreground(job)
                coroutineScope {
                    val shown = launch {
                        app.subtitleJobs.jobs.map { it[job.uri] }.filterNotNull().map(::statusLabel).distinctUntilChanged().collect {
                            if (allowed()) manager.notify(PROGRESS_ID, progress(job.title, it))
                        }
                    }
                    try {
                        app.pipeline.run(job, existingOnly = true)
                    } finally {
                        shown.cancel()
                    }
                }
                app.subtitleJobs.get(job.uri)?.takeIf { it.stage == Stage.DONE }?.let(::notifyDone)
            }
        } finally {
            running = false
            // Without a foreground service the progress notification is the app's own and would stay behind.
            manager.cancel(PROGRESS_ID)
        }
        return Result.success()
    }

    private suspend fun foreground(job: SubtitleJob) {
        val notification = progress(job.title, statusLabel(job))
        val info = when {
            Build.VERSION.SDK_INT >= 35 -> ForegroundInfo(PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= 29 -> ForegroundInfo(PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(PROGRESS_ID, notification)
        }
        try {
            setForeground(info)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            // Android may refuse a foreground service while the app is in the background; the work still runs.
        }
    }

    private fun allowed() = Build.VERSION.SDK_INT < 33 ||
        applicationContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun progress(title: String, text: String): Notification = Notification.Builder(applicationContext, CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title)
        .setContentText(text)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setContentIntent(open(0, null))
        .build()

    private fun notifyDone(job: SubtitleJob) {
        if (!allowed()) return
        val id = keyOf(job.uri).hashCode()
        val notification = Notification.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("자막을 만들었습니다")
            .setContentText(job.title)
            .setContentIntent(open(id, job))
            .setAutoCancel(true)
            .build()
        manager.notify(DONE_TAG, id, notification)
    }

    companion object {
        private const val DONE_TAG = "subtitles_done"
        @Volatile var running = false
    }

    /** Opens the app; with a job, passes its key so MainActivity opens only known jobs. */
    private fun open(requestCode: Int, job: SubtitleJob?): PendingIntent {
        val intent = Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (job != null) intent.putExtra(EXTRA_SUBTITLE_JOB_KEY, keyOf(job.uri))
        return PendingIntent.getActivity(applicationContext, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

internal const val EXTRA_SUBTITLE_JOB_KEY = "dev.openstream.SUBTITLE_JOB_KEY"
