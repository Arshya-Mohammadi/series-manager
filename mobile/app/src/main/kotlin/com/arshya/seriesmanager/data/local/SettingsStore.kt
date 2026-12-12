package com.arshya.seriesmanager.data.local

import android.content.Context
import com.arshya.seriesmanager.data.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("series_manager_settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val current: AppSettings
        get() = _settings.value

    private fun load(): AppSettings = AppSettings(
        omdbApiKey = prefs.getString(KEY_OMDB, "") ?: "",
        maxConcurrentDownloads = prefs.getInt(KEY_CONCURRENT, 3).coerceIn(1, 6),
        defaultSegments = prefs.getInt(KEY_SEGMENTS, 4).coerceIn(1, 8),
    )

    fun update(omdbApiKey: String? = null, maxConcurrentDownloads: Int? = null, defaultSegments: Int? = null) {
        val next = AppSettings(
            omdbApiKey = omdbApiKey?.trim() ?: _settings.value.omdbApiKey,
            maxConcurrentDownloads = (maxConcurrentDownloads ?: _settings.value.maxConcurrentDownloads).coerceIn(1, 6),
            defaultSegments = (defaultSegments ?: _settings.value.defaultSegments).coerceIn(1, 8),
        )
        prefs.edit()
            .putString(KEY_OMDB, next.omdbApiKey)
            .putInt(KEY_CONCURRENT, next.maxConcurrentDownloads)
            .putInt(KEY_SEGMENTS, next.defaultSegments)
            .apply()
        _settings.value = next
    }

    private companion object {
        const val KEY_OMDB = "omdb_api_key"
        const val KEY_CONCURRENT = "max_concurrent_downloads"
        const val KEY_SEGMENTS = "default_segments"
    }
}
