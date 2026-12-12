package com.arshya.seriesmanager.downloader

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.arshya.seriesmanager.MainActivity
import com.arshya.seriesmanager.SeriesManagerApp
import com.arshya.seriesmanager.data.model.DownloadStatus
import com.arshya.seriesmanager.domain.formatBytes
import com.arshya.seriesmanager.domain.formatSpeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class DownloadForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observerJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE_ALL -> {
                val app = application as SeriesManagerApp
                app.downloadEngine.pauseAll()
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP -> {
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val notification = buildNotification(emptyText = true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                observeDownloads()
                return START_STICKY
            }
        }
    }

    private fun observeDownloads() {
        if (observerJob?.isActive == true) return
        val app = application as SeriesManagerApp
        val manager = getSystemService(NotificationManager::class.java)
        observerJob = scope.launch {
            app.database.downloads.collectLatest { tasks ->
                val active = tasks.filter {
                    it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
                }
                if (active.isEmpty()) {
                    stopForegroundCompat()
                    stopSelf()
                    return@collectLatest
                }
                manager.notify(NOTIFICATION_ID, buildNotification(activeTasks = active, emptyText = false))
            }
        }
    }

    private fun buildNotification(
        activeTasks: List<com.arshya.seriesmanager.data.model.DownloadTask> = emptyList(),
        emptyText: Boolean = false,
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val pauseIntent = Intent(this, DownloadForegroundService::class.java).apply {
            action = ACTION_PAUSE_ALL
        }
        val pausePending = PendingIntent.getService(
            this,
            1,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val downloading = activeTasks.filter { it.status == DownloadStatus.DOWNLOADING }
        val primary = downloading.firstOrNull() ?: activeTasks.firstOrNull()

        val title = when {
            emptyText || activeTasks.isEmpty() -> "Series Manager Downloads"
            activeTasks.size == 1 -> primary?.filename ?: "Downloading"
            else -> "Downloading ${downloading.size} (${activeTasks.size} in queue)"
        }

        val subText = if (primary != null && primary.totalBytes > 0L) {
            val pct = ((primary.downloadedBytes * 100L) / primary.totalBytes).toInt().coerceIn(0, 100)
            val speed = if (primary.speedBps > 0) " • ${formatSpeed(primary.speedBps)}" else ""
            "$pct% (${formatBytes(primary.downloadedBytes)} / ${formatBytes(primary.totalBytes)})$speed"
        } else if (primary != null) {
            formatBytes(primary.downloadedBytes)
        } else {
            "Preparing downloads..."
        }

        val progress = if (primary != null && primary.totalBytes > 0L) {
            ((primary.downloadedBytes * 100L) / primary.totalBytes).toInt().coerceIn(0, 100)
        } else {
            0
        }

        return NotificationCompat.Builder(this, SeriesManagerApp.DOWNLOAD_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(subText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPending)
            .setProgress(100, progress, primary == null || primary.totalBytes <= 0L)
            .addAction(android.R.drawable.ic_media_pause, "Pause all", pausePending)
            .build()
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    override fun onDestroy() {
        observerJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 4201
        const val ACTION_START_OR_UPDATE = "com.arshya.seriesmanager.action.START_OR_UPDATE"
        const val ACTION_PAUSE_ALL = "com.arshya.seriesmanager.action.PAUSE_ALL"
        const val ACTION_STOP = "com.arshya.seriesmanager.action.STOP"
    }
}
