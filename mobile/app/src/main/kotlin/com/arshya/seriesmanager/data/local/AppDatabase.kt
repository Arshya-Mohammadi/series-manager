package com.arshya.seriesmanager.data.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.arshya.seriesmanager.data.model.Category
import com.arshya.seriesmanager.data.model.DownloadSegment
import com.arshya.seriesmanager.data.model.DownloadStatus
import com.arshya.seriesmanager.data.model.DownloadTask
import com.arshya.seriesmanager.data.model.EpisodeItem
import com.arshya.seriesmanager.data.model.MediaItem
import com.arshya.seriesmanager.data.model.MediaType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class AppDatabase(context: Context) : SQLiteOpenHelper(context, "series_manager.db", null, 1) {

    private val _library = MutableStateFlow<List<MediaItem>>(emptyList())
    val library: StateFlow<List<MediaItem>> = _library.asStateFlow()

    private val _downloads = MutableStateFlow<List<DownloadTask>>(emptyList())
    val downloads: StateFlow<List<DownloadTask>> = _downloads.asStateFlow()

    private val liveProgress = mutableMapOf<Long, Pair<Long, Long?>>() // taskId -> (speedBps, eta)

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE media_items (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                imdb_id TEXT UNIQUE,
                title TEXT NOT NULL,
                media_type TEXT NOT NULL,
                category TEXT NOT NULL,
                year INTEGER,
                overview TEXT NOT NULL DEFAULT '',
                poster_url TEXT,
                poster_local_path TEXT,
                file_path TEXT,
                is_downloaded INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE episodes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                media_item_id INTEGER NOT NULL REFERENCES media_items(id) ON DELETE CASCADE,
                season_number INTEGER NOT NULL,
                episode_number INTEGER NOT NULL,
                title TEXT NOT NULL,
                download_url TEXT NOT NULL,
                file_path TEXT,
                file_size INTEGER,
                is_downloaded INTEGER NOT NULL DEFAULT 0,
                UNIQUE(media_item_id, season_number, episode_number)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE download_tasks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                media_item_id INTEGER REFERENCES media_items(id) ON DELETE SET NULL,
                episode_id INTEGER REFERENCES episodes(id) ON DELETE SET NULL,
                url TEXT NOT NULL,
                filename TEXT NOT NULL,
                relative_subdir TEXT NOT NULL,
                temp_path TEXT NOT NULL,
                output_uri TEXT,
                total_bytes INTEGER NOT NULL DEFAULT 0,
                downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                supports_range INTEGER NOT NULL DEFAULT 0,
                num_segments INTEGER NOT NULL DEFAULT 4,
                status TEXT NOT NULL DEFAULT 'queued',
                retry_count INTEGER NOT NULL DEFAULT 0,
                error_message TEXT,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE download_segments (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                task_id INTEGER NOT NULL REFERENCES download_tasks(id) ON DELETE CASCADE,
                segment_index INTEGER NOT NULL,
                start_byte INTEGER NOT NULL,
                end_byte INTEGER NOT NULL,
                downloaded_bytes INTEGER NOT NULL DEFAULT 0,
                status TEXT NOT NULL DEFAULT 'pending'
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun refreshAll() {
        _library.value = queryAllMedia()
        _downloads.value = queryAllDownloads()
    }

    @Synchronized
    fun upsertMediaItem(
        imdbId: String?,
        title: String,
        mediaType: MediaType,
        category: Category,
        year: Int?,
        overview: String,
        posterUrl: String?,
        episodes: List<EpisodeItem>,
        markMovieDownloadedPath: String? = null,
    ): MediaItem {
        val db = writableDatabase
        var existingId: Long? = null

        if (!imdbId.isNullOrBlank()) {
            db.rawQuery("SELECT id FROM media_items WHERE imdb_id = ?", arrayOf(imdbId)).use { c ->
                if (c.moveToFirst()) existingId = c.getLong(0)
            }
        }
        if (existingId == null) {
            db.rawQuery(
                "SELECT id FROM media_items WHERE title = ? AND media_type = ?",
                arrayOf(title, mediaType.value),
            ).use { c ->
                if (c.moveToFirst()) existingId = c.getLong(0)
            }
        }

        val itemId: Long = if (existingId == null) {
            val cv = ContentValues().apply {
                if (!imdbId.isNullOrBlank()) put("imdb_id", imdbId)
                put("title", title)
                put("media_type", mediaType.value)
                put("category", category.value)
                if (year != null) put("year", year)
                put("overview", overview)
                if (!posterUrl.isNullOrBlank()) put("poster_url", posterUrl)
                if (!markMovieDownloadedPath.isNullOrBlank()) {
                    put("file_path", markMovieDownloadedPath)
                    put("is_downloaded", 1)
                }
                put("created_at", System.currentTimeMillis())
            }
            db.insertOrThrow("media_items", null, cv)
        } else {
            val id = existingId
            if (!markMovieDownloadedPath.isNullOrBlank()) {
                val cv = ContentValues().apply {
                    put("file_path", markMovieDownloadedPath)
                    put("is_downloaded", 1)
                }
                db.update("media_items", cv, "id = ?", arrayOf(id.toString()))
            } else if (!posterUrl.isNullOrBlank() || overview.isNotBlank()) {
                val existing = getMediaItem(id)
                val cv = ContentValues().apply {
                    if (existing?.posterUrl.isNullOrBlank() && !posterUrl.isNullOrBlank()) {
                        put("poster_url", posterUrl)
                    }
                    if (existing?.overview.isNullOrBlank() && overview.isNotBlank()) {
                        put("overview", overview)
                    }
                }
                if (cv.size() > 0) {
                    db.update("media_items", cv, "id = ?", arrayOf(id.toString()))
                }
            }
            id
        }

        for (ep in episodes) {
            val exists = db.rawQuery(
                "SELECT id, is_downloaded FROM episodes WHERE media_item_id = ? AND season_number = ? AND episode_number = ?",
                arrayOf(itemId.toString(), ep.seasonNumber.toString(), ep.episodeNumber.toString()),
            ).use { c ->
                if (c.moveToFirst()) c.getLong(0) else null
            }

            if (exists == null) {
                val cv = ContentValues().apply {
                    put("media_item_id", itemId)
                    put("season_number", ep.seasonNumber)
                    put("episode_number", ep.episodeNumber)
                    put("title", ep.title)
                    put("download_url", ep.downloadUrl)
                    if (!ep.filePath.isNullOrBlank()) put("file_path", ep.filePath)
                    if (ep.fileSize != null) put("file_size", ep.fileSize)
                    put("is_downloaded", if (ep.isDownloaded) 1 else 0)
                }
                db.insert("episodes", null, cv)
            } else if (ep.isDownloaded && !ep.filePath.isNullOrBlank()) {
                val cv = ContentValues().apply {
                    put("file_path", ep.filePath)
                    if (ep.fileSize != null) put("file_size", ep.fileSize)
                    put("is_downloaded", 1)
                }
                db.update("episodes", cv, "id = ?", arrayOf(exists.toString()))
            }
        }

        refreshAll()
        return getMediaItem(itemId) ?: MediaItem(
            id = itemId,
            imdbId = imdbId,
            title = title,
            mediaType = mediaType,
            category = category,
            year = year,
            overview = overview,
            posterUrl = posterUrl,
            episodes = episodes,
        )
    }

    @Synchronized
    fun updatePosterLocalPath(itemId: Long, localPath: String) {
        val cv = ContentValues().apply { put("poster_local_path", localPath) }
        writableDatabase.update("media_items", cv, "id = ?", arrayOf(itemId.toString()))
        refreshAll()
    }

    @Synchronized
    fun updateMediaMetadata(
        itemId: Long,
        title: String,
        category: Category,
        year: Int?,
        overview: String,
        posterUrl: String?,
        imdbId: String? = null,
        episodeTitles: Map<Int, String> = emptyMap(),
        targetSeason: Int? = null,
    ) {
        val current = getMediaItem(itemId) ?: return
        val posterChanged = posterUrl != current.posterUrl
        if (posterChanged && !current.posterLocalPath.isNullOrBlank()) {
            File(current.posterLocalPath).delete()
        }

        val cv = ContentValues().apply {
            put("title", title)
            put("category", category.value)
            if (year != null) put("year", year) else putNull("year")
            put("overview", overview)
            if (!posterUrl.isNullOrBlank()) put("poster_url", posterUrl) else putNull("poster_url")
            if (posterChanged) putNull("poster_local_path")
            if (!imdbId.isNullOrBlank()) put("imdb_id", imdbId)
        }
        writableDatabase.update("media_items", cv, "id = ?", arrayOf(itemId.toString()))

        if (episodeTitles.isNotEmpty()) {
            for (ep in current.episodes) {
                if (targetSeason == null || ep.seasonNumber == targetSeason) {
                    val newTitle = episodeTitles[ep.episodeNumber]
                    if (!newTitle.isNullOrBlank()) {
                        val epCv = ContentValues().apply { put("title", newTitle) }
                        writableDatabase.update("episodes", epCv, "id = ?", arrayOf(ep.id.toString()))
                    }
                }
            }
        }
        refreshAll()
    }

    @Synchronized
    fun deleteMediaItem(itemId: Long) {
        val current = getMediaItem(itemId)
        if (current != null && !current.posterLocalPath.isNullOrBlank()) {
            File(current.posterLocalPath).delete()
        }
        writableDatabase.delete("media_items", "id = ?", arrayOf(itemId.toString()))
        refreshAll()
    }

    @Synchronized
    fun getMediaItem(itemId: Long): MediaItem? = queryAllMedia().firstOrNull { it.id == itemId }

    @Synchronized
    fun enqueueTask(
        mediaItemId: Long?,
        episodeId: Long?,
        url: String,
        filename: String,
        relativeSubdir: String,
        tempPath: String,
        numSegments: Int,
    ): DownloadTask? {
        if (episodeId != null) {
            writableDatabase.rawQuery(
                "SELECT id FROM download_tasks WHERE episode_id = ? AND status IN ('queued','downloading','paused')",
                arrayOf(episodeId.toString()),
            ).use { c ->
                if (c.moveToFirst()) return null
            }
        }
        val cv = ContentValues().apply {
            if (mediaItemId != null) put("media_item_id", mediaItemId)
            if (episodeId != null) put("episode_id", episodeId)
            put("url", url)
            put("filename", filename)
            put("relative_subdir", relativeSubdir)
            put("temp_path", tempPath)
            put("num_segments", numSegments)
            put("status", DownloadStatus.QUEUED.value)
            put("created_at", System.currentTimeMillis())
        }
        val id = writableDatabase.insertOrThrow("download_tasks", null, cv)
        refreshAll()
        return getDownloadTask(id)
    }

    @Synchronized
    fun getDownloadTask(taskId: Long): DownloadTask? = queryAllDownloads().firstOrNull { it.id == taskId }

    @Synchronized
    fun recoverInterruptedTasks(): List<Long> {
        val cv = ContentValues().apply { put("status", DownloadStatus.QUEUED.value) }
        writableDatabase.update("download_tasks", cv, "status = ?", arrayOf(DownloadStatus.DOWNLOADING.value))
        refreshAll()
        return _downloads.value.filter { it.status == DownloadStatus.QUEUED }.map { it.id }
    }

    @Synchronized
    fun updateTaskProbe(taskId: Long, totalBytes: Long, supportsRange: Boolean) {
        val cv = ContentValues().apply {
            put("total_bytes", totalBytes)
            put("supports_range", if (supportsRange) 1 else 0)
        }
        writableDatabase.update("download_tasks", cv, "id = ?", arrayOf(taskId.toString()))
        refreshAll()
    }

    @Synchronized
    fun createSegmentsIfEmpty(taskId: Long, ranges: List<Pair<Long, Long>>): List<DownloadSegment> {
        val existing = querySegmentsForTask(taskId)
        if (existing.isNotEmpty()) return existing
        ranges.forEachIndexed { idx, (start, end) ->
            val cv = ContentValues().apply {
                put("task_id", taskId)
                put("segment_index", idx)
                put("start_byte", start)
                put("end_byte", end)
                put("downloaded_bytes", 0L)
                put("status", "pending")
            }
            writableDatabase.insertOrThrow("download_segments", null, cv)
        }
        refreshAll()
        return querySegmentsForTask(taskId)
    }

    @Synchronized
    fun updateSegmentProgress(segmentId: Long, downloadedBytes: Long, status: String) {
        val cv = ContentValues().apply {
            put("downloaded_bytes", downloadedBytes)
            put("status", status)
        }
        writableDatabase.update("download_segments", cv, "id = ?", arrayOf(segmentId.toString()))
    }

    @Synchronized
    fun updateTaskState(
        taskId: Long,
        status: DownloadStatus,
        downloadedBytes: Long? = null,
        totalBytes: Long? = null,
        errorMessage: String? = null,
        clearError: Boolean = false,
        incrementRetry: Boolean = false,
        outputUri: String? = null,
    ) {
        val current = getDownloadTask(taskId)
        val cv = ContentValues().apply {
            put("status", status.value)
            if (downloadedBytes != null) put("downloaded_bytes", downloadedBytes)
            if (totalBytes != null) put("total_bytes", totalBytes)
            if (clearError) putNull("error_message") else if (errorMessage != null) put("error_message", errorMessage)
            if (incrementRetry && current != null) put("retry_count", current.retryCount + 1)
            if (outputUri != null) put("output_uri", outputUri)
        }
        writableDatabase.update("download_tasks", cv, "id = ?", arrayOf(taskId.toString()))
        if (status != DownloadStatus.DOWNLOADING) {
            liveProgress.remove(taskId)
        }
        refreshAll()
    }

    fun emitLiveProgress(taskId: Long, downloadedBytes: Long, totalBytes: Long, speedBps: Long, etaSeconds: Long?) {
        liveProgress[taskId] = speedBps to etaSeconds
        _downloads.value = _downloads.value.map { task ->
            if (task.id == taskId) {
                task.copy(
                    status = DownloadStatus.DOWNLOADING,
                    downloadedBytes = downloadedBytes,
                    totalBytes = if (totalBytes > 0) totalBytes else task.totalBytes,
                    speedBps = speedBps,
                    etaSeconds = etaSeconds,
                )
            } else {
                task
            }
        }
    }

    @Synchronized
    fun markDownloadCompletedInLibrary(task: DownloadTask, outputUri: String, finalSize: Long) {
        val db = writableDatabase
        if (task.episodeId != null) {
            val cv = ContentValues().apply {
                put("is_downloaded", 1)
                put("file_path", outputUri)
                put("file_size", finalSize)
            }
            db.update("episodes", cv, "id = ?", arrayOf(task.episodeId.toString()))
        } else if (task.mediaItemId != null) {
            val cv = ContentValues().apply {
                put("is_downloaded", 1)
                put("file_path", outputUri)
            }
            db.update("media_items", cv, "id = ?", arrayOf(task.mediaItemId.toString()))
        }
        refreshAll()
    }

    @Synchronized
    fun deleteDownloadTask(taskId: Long) {
        writableDatabase.delete("download_tasks", "id = ?", arrayOf(taskId.toString()))
        liveProgress.remove(taskId)
        refreshAll()
    }

    private fun queryAllMedia(): List<MediaItem> {
        val episodesByMedia = mutableMapOf<Long, MutableList<EpisodeItem>>()
        readableDatabase.rawQuery(
            "SELECT id, media_item_id, season_number, episode_number, title, download_url, file_path, file_size, is_downloaded FROM episodes ORDER BY season_number ASC, episode_number ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val mId = c.getLong(1)
                episodesByMedia.getOrPut(mId) { mutableListOf() }.add(
                    EpisodeItem(
                        id = c.getLong(0),
                        mediaItemId = mId,
                        seasonNumber = c.getInt(2),
                        episodeNumber = c.getInt(3),
                        title = c.getString(4),
                        downloadUrl = c.getString(5),
                        filePath = c.getString(6),
                        fileSize = if (c.isNull(7)) null else c.getLong(7),
                        isDownloaded = c.getInt(8) == 1,
                    )
                )
            }
        }

        val items = mutableListOf<MediaItem>()
        readableDatabase.rawQuery(
            "SELECT id, imdb_id, title, media_type, category, year, overview, poster_url, poster_local_path, file_path, is_downloaded, created_at FROM media_items ORDER BY created_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                items += MediaItem(
                    id = id,
                    imdbId = c.getString(1),
                    title = c.getString(2),
                    mediaType = MediaType.fromValue(c.getString(3)),
                    category = Category.fromValue(c.getString(4)),
                    year = if (c.isNull(5)) null else c.getInt(5),
                    overview = c.getString(6) ?: "",
                    posterUrl = c.getString(7),
                    posterLocalPath = c.getString(8),
                    filePath = c.getString(9),
                    isDownloaded = c.getInt(10) == 1,
                    createdAt = c.getLong(11),
                    episodes = episodesByMedia[id] ?: emptyList(),
                )
            }
        }
        return items
    }

    private fun querySegmentsForTask(taskId: Long): List<DownloadSegment> {
        val list = mutableListOf<DownloadSegment>()
        readableDatabase.rawQuery(
            "SELECT id, task_id, segment_index, start_byte, end_byte, downloaded_bytes, status FROM download_segments WHERE task_id = ? ORDER BY segment_index ASC",
            arrayOf(taskId.toString()),
        ).use { c ->
            while (c.moveToNext()) {
                list += DownloadSegment(
                    id = c.getLong(0),
                    taskId = c.getLong(1),
                    segmentIndex = c.getInt(2),
                    startByte = c.getLong(3),
                    endByte = c.getLong(4),
                    downloadedBytes = c.getLong(5),
                    status = c.getString(6),
                )
            }
        }
        return list
    }

    private fun queryAllDownloads(): List<DownloadTask> {
        val segmentsByTask = mutableMapOf<Long, MutableList<DownloadSegment>>()
        readableDatabase.rawQuery(
            "SELECT id, task_id, segment_index, start_byte, end_byte, downloaded_bytes, status FROM download_segments ORDER BY segment_index ASC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val tId = c.getLong(1)
                segmentsByTask.getOrPut(tId) { mutableListOf() }.add(
                    DownloadSegment(
                        id = c.getLong(0),
                        taskId = tId,
                        segmentIndex = c.getInt(2),
                        startByte = c.getLong(3),
                        endByte = c.getLong(4),
                        downloadedBytes = c.getLong(5),
                        status = c.getString(6),
                    )
                )
            }
        }

        val tasks = mutableListOf<DownloadTask>()
        readableDatabase.rawQuery(
            "SELECT id, media_item_id, episode_id, url, filename, relative_subdir, temp_path, output_uri, total_bytes, downloaded_bytes, supports_range, num_segments, status, retry_count, error_message, created_at FROM download_tasks ORDER BY created_at DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val live = liveProgress[id]
                tasks += DownloadTask(
                    id = id,
                    mediaItemId = if (c.isNull(1)) null else c.getLong(1),
                    episodeId = if (c.isNull(2)) null else c.getLong(2),
                    url = c.getString(3),
                    filename = c.getString(4),
                    relativeSubdir = c.getString(5),
                    tempPath = c.getString(6),
                    outputUri = c.getString(7),
                    totalBytes = c.getLong(8),
                    downloadedBytes = c.getLong(9),
                    supportsRange = c.getInt(10) == 1,
                    numSegments = c.getInt(11),
                    status = DownloadStatus.fromValue(c.getString(12)),
                    retryCount = c.getInt(13),
                    errorMessage = c.getString(14),
                    speedBps = live?.first ?: 0L,
                    etaSeconds = live?.second,
                    createdAt = c.getLong(15),
                    segments = segmentsByTask[id] ?: emptyList(),
                )
            }
        }
        return tasks
    }
}
