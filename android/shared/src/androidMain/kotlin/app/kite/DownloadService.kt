package app.kite

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * Keeps an offline map downloading with the screen off or another app on top. Android only lets
 * that happen with a notification showing, so it is one quiet line with a progress bar, gone when
 * the download is done.
 */
class DownloadService : Service() {
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        // Made (or renamed) every time, so the names in Android's settings follow Kite's language.
        nm.createNotificationChannel(NotificationChannel(CHANNEL, app.kite.core.tr("Offline map downloads"), NotificationManager.IMPORTANCE_LOW).apply {
            description = app.kite.core.tr("Shown while an offline map downloads")
            setShowBadge(false)
        })
        val foreground = runCatching {
            ServiceCompat.startForeground(this, ID, build(this),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        }.isSuccess
        if (!foreground || intent?.action == STOP) {
            running = false
            release()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        // The phone keeps working on it with the screen off (capped, in case something goes wrong).
        if (wake == null) wake = runCatching {
            getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kite:download").apply { acquire(3 * 60 * 60 * 1000L) }
        }.getOrNull()
        return START_NOT_STICKY
    }

    /** Android's daily limit for this kind of work was reached: stop cleanly; it carries on when Kite is next opened. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        running = false
        release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { release(); super.onDestroy() }

    private fun release() { runCatching { wake?.takeIf { it.isHeld }?.release() }; wake = null }

    companion object {
        private const val CHANNEL = "downloads"
        private const val ID = 2
        private const val STOP = "app.kite.STOP_DOWNLOAD"
        private var running = false
        private var percent = 0
        private var detail = ""
        private var title = ""

        private fun build(c: Context): Notification {
            val launch = c.packageManager.getLaunchIntentForPackage(c.packageName) ?: Intent()
            val open = PendingIntent.getActivity(c, 0, launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            return NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(DriveService.notificationIcon)
                .setContentTitle(title.ifEmpty { app.kite.core.tr("Downloading offline map") })
                .setContentText(detail)
                .setProgress(100, percent, false)
                .setContentIntent(open)
                .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false).setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
        }

        fun update(c: Context, active: Boolean, percent: Int, title: String, detail: String) {
            this.percent = percent; this.detail = detail; this.title = title
            if (!active) {
                if (!running) return
                running = false
                runCatching { c.startService(Intent(c, DownloadService::class.java).setAction(STOP)) }
                    .onFailure { runCatching { c.stopService(Intent(c, DownloadService::class.java)) } }
                return
            }
            if (!running) {
                running = runCatching { c.startForegroundService(Intent(c, DownloadService::class.java)) }.isSuccess
            } else {
                runCatching { c.getSystemService(NotificationManager::class.java).notify(ID, build(c)) }
            }
        }
    }
}

internal actual fun keepDownloading(active: Boolean, percent: Int, title: String, detail: String) =
    DownloadService.update(AndroidHost.app, active, percent, title, detail)
