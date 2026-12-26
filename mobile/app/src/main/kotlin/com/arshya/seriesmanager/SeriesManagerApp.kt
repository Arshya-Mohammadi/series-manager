package com.arshya.seriesmanager

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.arshya.seriesmanager.data.local.AppDatabase
import com.arshya.seriesmanager.data.local.LocalMediaImporter
import com.arshya.seriesmanager.data.local.SettingsStore
import com.arshya.seriesmanager.data.remote.MetadataRepository
import com.arshya.seriesmanager.data.remote.UpdateChecker
import com.arshya.seriesmanager.downloader.DownloadEngine
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class SeriesManagerApp : Application() {

    lateinit var settingsStore: SettingsStore
        private set
    lateinit var database: AppDatabase
        private set
    lateinit var httpClient: OkHttpClient
        private set
    lateinit var metadataRepository: MetadataRepository
        private set
    lateinit var downloadEngine: DownloadEngine
        private set
    lateinit var localMediaImporter: LocalMediaImporter
        private set
    lateinit var updateChecker: UpdateChecker
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()

        settingsStore = SettingsStore(this)
        database = AppDatabase(this)
        httpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
        metadataRepository = MetadataRepository(this, httpClient)
        downloadEngine = DownloadEngine(this, database, settingsStore, httpClient)
        localMediaImporter = LocalMediaImporter(this, database, metadataRepository, settingsStore)
        updateChecker = UpdateChecker(this, httpClient)

        downloadEngine.recoverInterruptedTasks()
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                DOWNLOAD_CHANNEL_ID,
                "Media Downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shows progress for active episode and movie downloads"
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val DOWNLOAD_CHANNEL_ID = "series_manager_downloads"
    }
}
