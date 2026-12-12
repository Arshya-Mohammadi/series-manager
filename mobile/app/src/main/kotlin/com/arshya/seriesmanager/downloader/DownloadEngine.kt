package com.arshya.seriesmanager.downloader

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.arshya.seriesmanager.data.local.AppDatabase
import com.arshya.seriesmanager.data.local.SettingsStore
import com.arshya.seriesmanager.data.model.DownloadSegment
import com.arshya.seriesmanager.data.model.DownloadStatus
import com.arshya.seriesmanager.data.model.DownloadTask
import com.arshya.seriesmanager.domain.LinkParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class DownloadEngine(
    private val context: Context,
    private val db: AppDatabase,
    private val settingsStore: SettingsStore,
    baseClient: OkHttpClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val httpClient: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val queueMutex = Mutex()
    private val runningJobs = ConcurrentHashMap<Long, Job>()
    private val stopReasons = ConcurrentHashMap<Long, StopReason>()

    private enum class StopReason {
        PAUSE,
        CANCEL,
    }

    val tempDir: File
        get() = File(context.filesDir, "download_temp").apply { mkdirs() }

    fun recoverInterruptedTasks() {
        val recovered = db.recoverInterruptedTasks()
        if (recovered.isNotEmpty()) {
            schedulePending()
        }
    }

    fun enqueueDownload(
        mediaItemId: Long?,
        episodeId: Long?,
        url: String,
        filename: String,
        relativeSubdir: String,
        numSegments: Int = settingsStore.current.defaultSegments,
    ): DownloadTask? {
        val safeFilename = LinkParser.sanitizeFilename(filename, "media.mkv")
        val tempFile = File(tempDir, "${System.currentTimeMillis()}_${safeFilename}.part")
        val task = db.enqueueTask(
            mediaItemId = mediaItemId,
            episodeId = episodeId,
            url = url,
            filename = safeFilename,
            relativeSubdir = relativeSubdir,
            tempPath = tempFile.absolutePath,
            numSegments = numSegments.coerceIn(1, 8),
        ) ?: return null
        schedulePending()
        return task
    }

    fun pauseDownload(taskId: Long) {
        scope.launch {
            val job = runningJobs[taskId]
            if (job != null && job.isActive) {
                stopReasons[taskId] = StopReason.PAUSE
                job.cancel()
            } else {
                db.updateTaskState(taskId, DownloadStatus.PAUSED)
                syncForegroundService()
                schedulePending()
            }
        }
    }

    fun resumeDownload(taskId: Long) {
        scope.launch {
            val task = db.getDownloadTask(taskId) ?: return@launch
            if (task.status == DownloadStatus.PAUSED ||
                task.status == DownloadStatus.FAILED ||
                task.status == DownloadStatus.CANCELLED
            ) {
                stopReasons.remove(taskId)
                db.updateTaskState(taskId, DownloadStatus.QUEUED, clearError = true)
                schedulePending()
            }
        }
    }

    fun retryDownload(taskId: Long) {
        scope.launch {
            stopReasons.remove(taskId)
            db.updateTaskState(
                taskId = taskId,
                status = DownloadStatus.QUEUED,
                clearError = true,
                incrementRetry = true,
            )
            schedulePending()
        }
    }

    fun cancelDownload(taskId: Long) {
        scope.launch {
            val task = db.getDownloadTask(taskId)
            val job = runningJobs[taskId]
            if (job != null && job.isActive) {
                stopReasons[taskId] = StopReason.CANCEL
                job.cancel()
            } else {
                if (task != null) {
                    runCatching { File(task.tempPath).delete() }
                }
                db.updateTaskState(taskId, DownloadStatus.CANCELLED, downloadedBytes = 0L)
                syncForegroundService()
                schedulePending()
            }
        }
    }

    fun deleteTask(taskId: Long) {
        scope.launch {
            val task = db.getDownloadTask(taskId)
            val job = runningJobs[taskId]
            if (job != null && job.isActive) {
                stopReasons[taskId] = StopReason.CANCEL
                job.cancel()
                job.join()
            }
            if (task != null) {
                runCatching { File(task.tempPath).delete() }
            }
            db.deleteDownloadTask(taskId)
            syncForegroundService()
            schedulePending()
        }
    }

    fun pauseAll() {
        scope.launch {
            db.downloads.value
                .filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
                .forEach { task ->
                    val job = runningJobs[task.id]
                    if (job != null && job.isActive) {
                        stopReasons[task.id] = StopReason.PAUSE
                        job.cancel()
                    } else {
                        db.updateTaskState(task.id, DownloadStatus.PAUSED)
                    }
                }
            syncForegroundService()
        }
    }

    fun schedulePending() {
        scope.launch {
            queueMutex.withLock {
                val maxConcurrent = settingsStore.current.maxConcurrentDownloads.coerceIn(1, 6)
                val activeCount = runningJobs.values.count { it.isActive }
                val availableSlots = (maxConcurrent - activeCount).coerceAtLeast(0)
                if (availableSlots == 0) {
                    syncForegroundService()
                    return@withLock
                }

                val queuedTasks = db.downloads.value
                    .filter { it.status == DownloadStatus.QUEUED && !runningJobs.containsKey(it.id) }
                    .sortedBy { it.createdAt }
                    .take(availableSlots)

                for (task in queuedTasks) {
                    launchTask(task.id)
                }
            }
            syncForegroundService()
        }
    }

    private fun launchTask(taskId: Long) {
        stopReasons.remove(taskId)
        val job = scope.launch {
            try {
                executeTask(taskId)
            } catch (_: CancellationException) {
                val reason = stopReasons.remove(taskId) ?: StopReason.PAUSE
                val task = db.getDownloadTask(taskId)
                if (reason == StopReason.CANCEL) {
                    if (task != null) {
                        runCatching { File(task.tempPath).delete() }
                    }
                    db.updateTaskState(taskId, DownloadStatus.CANCELLED, downloadedBytes = 0L)
                } else {
                    val currentBytes = task?.segments?.sumOf { it.downloadedBytes } ?: task?.downloadedBytes ?: 0L
                    db.updateTaskState(taskId, DownloadStatus.PAUSED, downloadedBytes = currentBytes)
                }
            } catch (e: Throwable) {
                db.updateTaskState(
                    taskId = taskId,
                    status = DownloadStatus.FAILED,
                    errorMessage = e.message ?: "Download failed",
                )
            } finally {
                runningJobs.remove(taskId)
                syncForegroundService()
                schedulePending()
            }
        }
        runningJobs[taskId] = job
    }

    private suspend fun executeTask(taskId: Long) {
        val initialTask = db.getDownloadTask(taskId) ?: return
        db.updateTaskState(taskId, DownloadStatus.DOWNLOADING, clearError = true)
        syncForegroundService()

        val probe = probeRemoteFile(initialTask.url)
        val totalBytes = if (probe.totalBytes > 0) probe.totalBytes else initialTask.totalBytes
        val supportsRange = probe.supportsRange && totalBytes > 0L
        db.updateTaskProbe(taskId, totalBytes, supportsRange)

        val tempFile = File(initialTask.tempPath).apply {
            parentFile?.mkdirs()
        }

        val finalSize: Long
        if (supportsRange) {
            val segments = db.createSegmentsIfEmpty(
                taskId = taskId,
                ranges = LinkParser.calculateByteRanges(totalBytes, initialTask.numSegments),
            )
            RandomAccessFile(tempFile, "rw").use { raf ->
                if (raf.length() != totalBytes) {
                    raf.setLength(totalBytes)
                }
            }
            downloadSegmented(taskId, initialTask.url, tempFile, totalBytes, segments)
            finalSize = totalBytes
        } else {
            finalSize = downloadSingleStream(taskId, initialTask.url, tempFile, totalBytes)
        }

        val freshTask = db.getDownloadTask(taskId) ?: initialTask
        val outputUri = exportTempFileToDownloads(freshTask, tempFile)
        runCatching { tempFile.delete() }
        db.updateTaskState(
            taskId = taskId,
            status = DownloadStatus.COMPLETED,
            downloadedBytes = finalSize,
            totalBytes = finalSize,
            clearError = true,
            outputUri = outputUri,
        )
        db.markDownloadCompletedInLibrary(freshTask, outputUri, finalSize)
    }

    private data class RemoteProbe(
        val totalBytes: Long,
        val supportsRange: Boolean,
    )

    private fun probeRemoteFile(url: String): RemoteProbe {
        runCatching {
            val headReq = Request.Builder()
                .url(url)
                .head()
                .header("Accept-Encoding", "identity")
                .build()
            httpClient.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val length = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    val acceptRanges = resp.header("Accept-Ranges")?.lowercase() == "bytes"
                    if (length > 0L) {
                        return RemoteProbe(length, acceptRanges)
                    }
                }
            }
        }

        // Fallback: probe with Range: bytes=0-0 (many CDNs/PHP proxies return Content-Range without HEAD support)
        return runCatching {
            val rangeReq = Request.Builder()
                .url(url)
                .header("Range", "bytes=0-0")
                .header("Accept-Encoding", "identity")
                .build()
            httpClient.newCall(rangeReq).execute().use { resp ->
                if (resp.code == 206) {
                    val contentRange = resp.header("Content-Range")
                    val total = contentRange
                        ?.substringAfter('/', "")
                        ?.toLongOrNull()
                        ?: -1L
                    if (total > 0L) {
                        return RemoteProbe(total, true)
                    }
                }
                val cl = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                RemoteProbe(cl, false)
            }
        }.getOrDefault(RemoteProbe(-1L, false))
    }

    private suspend fun downloadSegmented(
        taskId: Long,
        url: String,
        tempFile: File,
        totalBytes: Long,
        segments: List<DownloadSegment>,
    ) = coroutineScope {
        val initialDownloaded = segments.sumOf { it.downloadedBytes }
        val totalDownloaded = AtomicLong(initialDownloaded)

        val progressMonitor = launch {
            var lastBytes = totalDownloaded.get()
            var lastTime = System.currentTimeMillis()
            while (isActive) {
                delay(400)
                val now = System.currentTimeMillis()
                val current = totalDownloaded.get()
                val dtMs = (now - lastTime).coerceAtLeast(1L)
                val delta = (current - lastBytes).coerceAtLeast(0L)
                val speedBps = (delta * 1000L) / dtMs
                val eta = if (speedBps > 0 && totalBytes > current) {
                    (totalBytes - current) / speedBps
                } else {
                    null
                }
                db.emitLiveProgress(taskId, current, totalBytes, speedBps, eta)
                lastBytes = current
                lastTime = now
            }
        }

        try {
            val jobs = segments.map { segment ->
                async(Dispatchers.IO) {
                    val segSize = segment.endByte - segment.startByte + 1L
                    if (segment.status == "completed" || segment.downloadedBytes >= segSize) {
                        return@async
                    }
                    var segDownloaded = segment.downloadedBytes
                    val resumeStart = segment.startByte + segDownloaded
                    if (resumeStart > segment.endByte) {
                        db.updateSegmentProgress(segment.id, segSize, "completed")
                        return@async
                    }

                    val request = Request.Builder()
                        .url(url)
                        .header("Range", "bytes=$resumeStart-${segment.endByte}")
                        .header("Accept-Encoding", "identity")
                        .build()

                    httpClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful && response.code != 206) {
                            throw IllegalStateException("HTTP ${response.code} for segment ${segment.segmentIndex}")
                        }
                        val body = response.body ?: throw IllegalStateException("Empty response body")
                        val stream: InputStream = body.byteStream()
                        RandomAccessFile(tempFile, "rw").use { raf ->
                            raf.seek(resumeStart)
                            val buffer = ByteArray(64 * 1024)
                            var sincePersist = 0L
                            while (isActive) {
                                val read = stream.read(buffer)
                                if (read == -1) break
                                raf.write(buffer, 0, read)
                                segDownloaded += read
                                sincePersist += read
                                totalDownloaded.addAndGet(read.toLong())
                                if (sincePersist >= 256 * 1024) {
                                    db.updateSegmentProgress(segment.id, segDownloaded, "downloading")
                                    sincePersist = 0L
                                }
                            }
                        }
                    }

                    if (!isActive) throw CancellationException()
                    val finalSegBytes = segDownloaded.coerceAtMost(segSize)
                    db.updateSegmentProgress(
                        segment.id,
                        finalSegBytes,
                        if (finalSegBytes >= segSize) "completed" else "paused",
                    )
                }
            }
            jobs.awaitAll()
        } finally {
            progressMonitor.cancel()
        }
    }

    private suspend fun downloadSingleStream(
        taskId: Long,
        url: String,
        tempFile: File,
        knownTotalBytes: Long,
    ): Long = coroutineScope {
        val request = Request.Builder()
            .url(url)
            .header("Accept-Encoding", "identity")
            .build()

        var downloaded = 0L
        var total = knownTotalBytes
        val atomicDownloaded = AtomicLong(0L)

        val progressMonitor = launch {
            var lastBytes = 0L
            var lastTime = System.currentTimeMillis()
            while (isActive) {
                delay(400)
                val now = System.currentTimeMillis()
                val current = atomicDownloaded.get()
                val dtMs = (now - lastTime).coerceAtLeast(1L)
                val delta = (current - lastBytes).coerceAtLeast(0L)
                val speedBps = (delta * 1000L) / dtMs
                val eta = if (speedBps > 0 && total > current) {
                    (total - current) / speedBps
                } else {
                    null
                }
                db.emitLiveProgress(taskId, current, total, speedBps, eta)
                lastBytes = current
                lastTime = now
            }
        }

        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("HTTP ${response.code}")
                }
                val body = response.body ?: throw IllegalStateException("Empty response body")
                val headerTotal = response.header("Content-Length")?.toLongOrNull() ?: -1L
                if (headerTotal > 0L) {
                    total = headerTotal
                    db.updateTaskProbe(taskId, total, false)
                }
                body.byteStream().use { input ->
                    tempFile.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var sincePersist = 0L
                        while (isActive) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            out.write(buffer, 0, read)
                            downloaded += read
                            sincePersist += read
                            atomicDownloaded.set(downloaded)
                            if (sincePersist >= 512 * 1024) {
                                db.updateTaskState(taskId, DownloadStatus.DOWNLOADING, downloadedBytes = downloaded)
                                sincePersist = 0L
                            }
                        }
                    }
                }
            }
            if (!isActive) throw CancellationException()
        } finally {
            progressMonitor.cancel()
        }
        downloaded
    }

    private fun exportTempFileToDownloads(task: DownloadTask, tempFile: File): String {
        val cleanSubdir = task.relativeSubdir
            .trim('/')
            .split('/')
            .filter { it.isNotBlank() }
            .joinToString("/") { LinkParser.sanitizeFilename(it, "Series") }

        val relativeFolder = when {
            cleanSubdir == "SeriesManager" || cleanSubdir.startsWith("SeriesManager/") -> cleanSubdir
            cleanSubdir.isNotBlank() -> "SeriesManager/$cleanSubdir"
            else -> "SeriesManager"
        }

        val mimeType = guessVideoMimeType(task.filename)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, task.filename)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/$relativeFolder",
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val itemUri: Uri = resolver.insert(collection, values)
                ?: throw IllegalStateException("Could not create MediaStore entry in Downloads")

            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    copyFile(tempFile, out)
                } ?: throw IllegalStateException("Could not open MediaStore output stream")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(itemUri, doneValues, null, null)
                itemUri.toString()
            } catch (e: Throwable) {
                runCatching { resolver.delete(itemUri, null, null) }
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val downloadsRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val targetDir = File(downloadsRoot, relativeFolder).apply { mkdirs() }
            val destFile = resolveUniqueFile(targetDir, task.filename)
            destFile.outputStream().use { out ->
                copyFile(tempFile, out)
            }
            Uri.fromFile(destFile).toString()
        }
    }

    private fun copyFile(src: File, out: OutputStream) {
        FileInputStream(src).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                out.write(buffer, 0, read)
            }
            out.flush()
        }
    }

    private fun resolveUniqueFile(dir: File, filename: String): File {
        val candidate = File(dir, filename)
        if (!candidate.exists()) return candidate
        val dotIdx = filename.lastIndexOf('.')
        val stem = if (dotIdx > 0) filename.substring(0, dotIdx) else filename
        val ext = if (dotIdx > 0) filename.substring(dotIdx) else ""
        var counter = 1
        while (true) {
            val next = File(dir, "${stem}_$counter$ext")
            if (!next.exists()) return next
            counter++
        }
    }

    private fun guessVideoMimeType(filename: String): String {
        return when (filename.substringAfterLast('.', "").lowercase()) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            else -> "application/octet-stream"
        }
    }

    private fun syncForegroundService() {
        val activeCount = db.downloads.value.count {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
        }
        val intent = Intent(context, DownloadForegroundService::class.java)
        if (activeCount > 0) {
            intent.action = DownloadForegroundService.ACTION_START_OR_UPDATE
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        } else {
            intent.action = DownloadForegroundService.ACTION_STOP
            runCatching {
                context.startService(intent)
            }
        }
    }
}
