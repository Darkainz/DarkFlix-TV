package com.darkflix.tv.download

import android.app.Notification
import android.app.PendingIntent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import com.darkflix.tv.R
import com.darkflix.tv.core.DarkFlixApplication

/**
 * Foreground service of the downloads: keeps the process alive while the manager of
 * [Media3DownloadEngine] works, with a progress notification. The engine drives that manager itself.
 */
@OptIn(UnstableApi::class)
class DarkFlixDownloadService : DownloadService(
    NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    CHANNEL_ID,
    R.string.downloads_title,
    0,
) {
    override fun getDownloadManager(): DownloadManager =
        (application as DarkFlixApplication).container.downloadEngine.downloadManager

    /** No scheduled restart: the queue is rebuilt the next time the app starts. */
    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification {
        val openApp = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        return DownloadNotificationHelper(this, CHANNEL_ID).buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            openApp,
            null,
            downloads,
            notMetRequirements,
        )
    }

    /** Android 15 ends a `dataSync` service after 6 hours a day, and crashes the app if it does not stop. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    private companion object {
        const val NOTIFICATION_ID = 1
        const val CHANNEL_ID = "downloads"
    }
}
