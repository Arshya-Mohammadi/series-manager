package com.arshya.seriesmanager.data.model

enum class MediaType(val value: String, val label: String) {
    SERIES("series", "Series"),
    MOVIE("movie", "Movie");

    companion object {
        fun fromValue(v: String): MediaType =
            entries.firstOrNull { it.value == v } ?: SERIES
    }
}

enum class Category(val value: String, val label: String, val folderName: String) {
    SERIES("series", "Series", "Series"),
    MOVIE("movie", "Movie", "Movies"),
    ANIME("anime", "Anime", "Anime"),
    ANIMATION("animation", "Animation", "Animation");

    companion object {
        fun fromValue(v: String): Category =
            entries.firstOrNull { it.value == v } ?: SERIES
    }
}

enum class DownloadStatus(val value: String, val label: String) {
    QUEUED("queued", "Queued"),
    DOWNLOADING("downloading", "Downloading"),
    PAUSED("paused", "Paused"),
    COMPLETED("completed", "Completed"),
    FAILED("failed", "Failed"),
    CANCELLED("cancelled", "Cancelled");

    companion object {
        fun fromValue(v: String): DownloadStatus =
            entries.firstOrNull { it.value == v } ?: QUEUED
    }
}

enum class MetadataProvider(val value: String) {
    AUTO("auto"),
    OMDB("omdb"),
    ANILIST("anilist")
}

data class ParsedLink(
    val title: String,
    val mediaType: MediaType,
    val season: Int?,
    val episode: Int?,
    val year: Int?,
    val filename: String,
    val originalUrl: String,
)

data class MetadataResult(
    val title: String,
    val overview: String,
    val category: Category,
    val posterUrl: String?,
    val imdbId: String? = null,
    val episodeCount: Int? = null,
    val episodeTitles: Map<Int, String> = emptyMap(),
)

data class SearchResultItem(
    val provider: MetadataProvider,
    val externalId: String,
    val title: String,
    val year: Int?,
    val mediaType: MediaType,
    val category: Category,
    val posterUrl: String?,
    val episodeCount: Int? = null,
    val overview: String = "",
)

data class EpisodeLinkItem(
    val episodeNumber: Int,
    val title: String,
    val url: String,
)

data class AnalyzeResult(
    val title: String,
    val mediaType: MediaType,
    val category: Category,
    val year: Int?,
    val season: Int?,
    val imdbId: String?,
    val overview: String,
    val posterUrl: String?,
    val downloadUrl: String,
    val warning: String?,
    val episodes: List<EpisodeLinkItem>,
    val providerUsed: MetadataProvider,
)

data class EpisodeItem(
    val id: Long = 0L,
    val mediaItemId: Long = 0L,
    val seasonNumber: Int,
    val episodeNumber: Int,
    val title: String,
    val downloadUrl: String,
    val filePath: String? = null,
    val fileSize: Long? = null,
    val isDownloaded: Boolean = false,
)

data class MediaItem(
    val id: Long = 0L,
    val imdbId: String? = null,
    val title: String,
    val mediaType: MediaType,
    val category: Category,
    val year: Int? = null,
    val overview: String = "",
    val posterUrl: String? = null,
    val posterLocalPath: String? = null,
    val filePath: String? = null,
    val isDownloaded: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val episodes: List<EpisodeItem> = emptyList(),
)

data class DownloadSegment(
    val id: Long = 0L,
    val taskId: Long = 0L,
    val segmentIndex: Int,
    val startByte: Long,
    val endByte: Long,
    val downloadedBytes: Long = 0L,
    val status: String = "pending",
)

data class DownloadTask(
    val id: Long = 0L,
    val mediaItemId: Long? = null,
    val episodeId: Long? = null,
    val url: String,
    val filename: String,
    val relativeSubdir: String,
    val tempPath: String,
    val outputUri: String? = null,
    val totalBytes: Long = 0L,
    val downloadedBytes: Long = 0L,
    val supportsRange: Boolean = false,
    val numSegments: Int = 4,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val retryCount: Int = 0,
    val errorMessage: String? = null,
    val speedBps: Long = 0L,
    val etaSeconds: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val segments: List<DownloadSegment> = emptyList(),
) {
    val progressPercent: Float
        get() = if (totalBytes <= 0L) 0f else ((downloadedBytes.toFloat() / totalBytes.toFloat()) * 100f).coerceIn(0f, 100f)
}

data class AppSettings(
    val omdbApiKey: String = "",
    val maxConcurrentDownloads: Int = 3,
    val defaultSegments: Int = 4,
)

data class ScannedFileEntry(
    val uriString: String,
    val filename: String,
    val fileSize: Long,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val episodeTitle: String,
)

data class ScannedMediaGroup(
    val title: String,
    val mediaType: MediaType,
    val category: Category,
    val year: Int?,
    val imdbId: String?,
    val overview: String,
    val posterUrl: String?,
    val files: List<ScannedFileEntry>,
)
