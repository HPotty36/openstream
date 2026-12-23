package dev.openstream.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import dev.openstream.App
import dev.openstream.R
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val UPDATE_CHANNEL = "updates_install"
private const val UPDATE_NOTIFY_ID = 41

/**
 * Hands an APK to the system installer. Android then asks the user to confirm, and refuses the file
 * unless it is signed with the same key as the installed app.
 */
suspend fun installApk(context: Context, apk: File) = withContext(Dispatchers.IO) {
    UpdateReceiver.pendingConfirm = null
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
        setAppPackageName(context.packageName)
        setSize(apk.length())
    }
    val sessionId = installer.createSession(params)
    try {
        installer.openSession(sessionId).use { session ->
            session.openWrite("update.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out, 64 * 1024) }
                session.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val status = PendingIntent.getBroadcast(context, sessionId, Intent(context, UpdateReceiver::class.java), flags)
            session.commit(status.intentSender)
        }
    } catch (e: Throwable) {
        runCatching { installer.abandonSession(sessionId) }
        throw e
    }
}

/** Receives what the system says about an install session started by [installApk]. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = (context.applicationContext as App).updater
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm == null) {
                    updater.installFailed()
                    return
                }
                val launch = Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                pendingConfirm = launch
                // Android 10+ BAL may silently ignore startActivity from the background; also post a notification.
                notifyInstall(context, launch)
                val shown = runCatching { context.startActivity(launch) }.isSuccess
                if (!shown) updater.installFailed()
            }
            // On success the system replaces the running app, so there is nothing left to update here.
            PackageInstaller.STATUS_SUCCESS -> {
                pendingConfirm = null
                cancelNotification(context)
            }
            PackageInstaller.STATUS_FAILURE_ABORTED -> {
                pendingConfirm = null
                cancelNotification(context)
                updater.installFailed(cancelled = true)
            }
            else -> {
                pendingConfirm = null
                cancelNotification(context)
                updater.installFailed()
            }
        }
    }

    companion object {
        @Volatile var pendingConfirm: Intent? = null

        /** Opens the saved installer confirmation intent, returning false if none is available or launch fails. */
        fun openPending(context: Context): Boolean {
            val intent = pendingConfirm ?: return false
            return runCatching { context.startActivity(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }

        private fun notifyInstall(context: Context, confirm: Intent) {
            if (Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) return
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager.getNotificationChannel(UPDATE_CHANNEL) == null) {
                manager.createNotificationChannel(NotificationChannel(UPDATE_CHANNEL, "앱 업데이트", NotificationManager.IMPORTANCE_DEFAULT))
            }
            val pending = PendingIntent.getActivity(
                context,
                UPDATE_NOTIFY_ID,
                confirm,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notification = Notification.Builder(context, UPDATE_CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("업데이트 설치 준비됨")
                .setContentText("눌러서 새 버전을 설치하세요.")
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build()
            runCatching { manager.notify(UPDATE_NOTIFY_ID, notification) }
        }

        private fun cancelNotification(context: Context) {
            runCatching { context.getSystemService(NotificationManager::class.java).cancel(UPDATE_NOTIFY_ID) }
        }
    }
}
