package com.arshya.seriesmanager.domain

import com.arshya.seriesmanager.data.model.Category
import com.arshya.seriesmanager.data.model.MediaType
import com.arshya.seriesmanager.data.model.ParsedLink
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

object LinkParser {
    private val episodePattern = Regex("""([Ss])(\d{1,2})([Ee])(\d{1,3})""")
    private val yearPattern = Regex("""(?:^|[\s._\-\(\[])(19\d{2}|20\d{2})(?=$|[\s._\-\)\]])""")
    private val qualityPattern = Regex(
        """(?:^|[\s._\-\(\[])(?:2160p|1080p|720p|480p|4k|bluray|bdrip|web-?dl|webrip|hdtv|x264|x265|hevc|10bit)(?=$|[\s._\-\)\]])""",
        RegexOption.IGNORE_CASE,
    )
    private val seasonDirPattern = Regex("""^(?:season|s)\s*0*(\d{1,2})$""", RegexOption.IGNORE_CASE)
    private val episodeOnlyPattern = Regex("""^(?:e|ep|episode)?\s*0*(\d{1,3})\b""", RegexOption.IGNORE_CASE)
    private val mediaExtensions = setOf("mkv", "mp4", "avi", "mov", "wmv", "webm", "m4v", "ts", "zip", "rar")
    private val filenameQueryKeys = listOf("f", "file", "filename", "name")
    private val invalidFileChars = Regex("""[<>:"/\\|?*\u0000-\u001F]""")

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8.name()) }.getOrDefault(value)

    private fun cleanTitle(raw: String): String =
        raw.replace(Regex("""[._\-\(\)\[\]\*]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    private fun extractTitleAndYear(raw: String): Pair<String, Int?> {
        val yearMatch = yearPattern.findAll(raw).lastOrNull()
        if (yearMatch != null) {
            val year = yearMatch.groupValues[1].toIntOrNull()
            return cleanTitle(raw.substring(0, yearMatch.range.first)) to year
        }
        val qualityMatch = qualityPattern.find(raw)
        if (qualityMatch != null) {
            return cleanTitle(raw.substring(0, qualityMatch.range.first)) to null
        }
        return cleanTitle(raw) to null
    }

    fun extractFilenameFromUrl(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return ""
        val rawQuery = uri.rawQuery.orEmpty()
        if (rawQuery.isNotBlank()) {
            val params = rawQuery.split("&").mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null
                else decode(pair.substring(0, idx)) to decode(pair.substring(idx + 1))
            }
            for (key in filenameQueryKeys) {
                val found = params.firstOrNull { it.first == key && it.second.isNotBlank() }?.second
                if (found != null) {
                    return found.substringAfterLast('/')
                }
            }
            for ((_, v) in params) {
                val candidate = v.substringAfterLast('/')
                val ext = candidate.substringAfterLast('.', "").lowercase(Locale.ROOT)
                if (candidate.isNotBlank() && (ext in mediaExtensions || episodePattern.containsMatchIn(candidate))) {
                    return candidate
                }
            }
        }
        val path = decode(uri.rawPath.orEmpty())
        return path.substringAfterLast('/')
    }

    fun parseMediaUrl(url: String, filenameOverride: String? = null): ParsedLink {
        val filename = (filenameOverride?.takeIf { it.isNotBlank() } ?: extractFilenameFromUrl(url))
            .ifBlank { throw IllegalArgumentException("Could not extract filename from URL") }

        val parseCandidate = if ("*" in filename) filename.replace("*", "01") else filename
        val match = episodePattern.findAll(parseCandidate).lastOrNull()
        if (match != null) {
            val season = match.groupValues[2].toInt()
            val episode = match.groupValues[4].toInt()
            val (title, year) = extractTitleAndYear(parseCandidate.substring(0, match.range.first))
            if (title.isBlank()) {
                throw IllegalArgumentException("Could not extract series title from URL")
            }
            return ParsedLink(
                title = title,
                mediaType = MediaType.SERIES,
                season = season,
                episode = episode,
                year = year,
                filename = filename,
                originalUrl = url,
            )
        }

        val stem = filename.substringBeforeLast('.', filename)
        val (title, year) = extractTitleAndYear(stem)
        if (title.isBlank()) {
            throw IllegalArgumentException("Could not extract movie title from URL")
        }
        return ParsedLink(
            title = title,
            mediaType = MediaType.MOVIE,
            season = null,
            episode = null,
            year = year,
            filename = filename,
            originalUrl = url,
        )
    }

    fun parseLocalFilename(
        filename: String,
        parentFolderName: String?,
        grandParentFolderName: String?,
        uriString: String,
    ): ParsedLink {
        val match = episodePattern.findAll(filename).lastOrNull()
        if (match != null) {
            val season = match.groupValues[2].toInt()
            val episode = match.groupValues[4].toInt()
            var (title, year) = extractTitleAndYear(filename.substring(0, match.range.first))
            if (title.isBlank() && !parentFolderName.isNullOrBlank()) {
                val folderForTitle = if (seasonDirPattern.matches(parentFolderName) && !grandParentFolderName.isNullOrBlank()) {
                    grandParentFolderName
                } else {
                    parentFolderName
                }
                val inferred = extractTitleAndYear(folderForTitle)
                title = inferred.first
                year = year ?: inferred.second
            }
            if (title.isBlank()) {
                throw IllegalArgumentException("Could not extract series title from $filename")
            }
            return ParsedLink(title, MediaType.SERIES, season, episode, year, filename, uriString)
        }

        val seasonMatch = parentFolderName?.let { seasonDirPattern.matchEntire(it) }
        val stem = filename.substringBeforeLast('.', filename)
        val epOnlyMatch = episodeOnlyPattern.find(stem)
        if (seasonMatch != null && epOnlyMatch != null && !grandParentFolderName.isNullOrBlank()) {
            val (title, year) = extractTitleAndYear(grandParentFolderName)
            if (title.isNotBlank()) {
                return ParsedLink(
                    title = title,
                    mediaType = MediaType.SERIES,
                    season = seasonMatch.groupValues[1].toInt(),
                    episode = epOnlyMatch.groupValues[1].toInt(),
                    year = year,
                    filename = filename,
                    originalUrl = uriString,
                )
            }
        }

        return parseMediaUrl(uriString, filenameOverride = filename)
    }

    fun generateWildcardEpisodeUrls(
        urlTemplate: String,
        startEpisode: Int,
        endEpisode: Int,
        zeroPad: Boolean = true,
    ): List<Pair<Int, String>> {
        require("*" in urlTemplate) { "URL template must contain at least one '*'" }
        require(startEpisode >= 1) { "startEpisode must be at least 1" }
        require(endEpisode >= startEpisode) { "endEpisode must be >= startEpisode" }
        require(endEpisode - startEpisode + 1 <= 2000) { "Episode range cannot exceed 2000 items" }

        val width = if (zeroPad) maxOf(2, endEpisode.toString().length) else 0
        return (startEpisode..endEpisode).map { epNum ->
            val token = if (zeroPad) epNum.toString().padStart(width, '0') else epNum.toString()
            epNum to urlTemplate.replace("*", token)
        }
    }

    fun generateEpisodeUrls(sampleUrl: String, episodeCount: Int): List<Pair<Int, String>> {
        require(episodeCount >= 1) { "episodeCount must be at least 1" }
        val match = episodePattern.findAll(sampleUrl).lastOrNull()
            ?: throw IllegalArgumentException("Could not detect SxxExx pattern in URL")

        val sPrefix = match.groupValues[1]
        val seasonStr = match.groupValues[2]
        val ePrefix = match.groupValues[3]
        val epDigits = match.groupValues[4]
        val width = maxOf(2, epDigits.length)
        val prefix = "$sPrefix$seasonStr$ePrefix"

        return (1..episodeCount).map { epNum ->
            val padded = epNum.toString().padStart(width, '0')
            val newTag = "$prefix$padded"
            val updated = sampleUrl.substring(0, match.range.first) +
                newTag +
                sampleUrl.substring(match.range.last + 1)
            epNum to updated
        }
    }

    fun sanitizeFilename(name: String, fallback: String = "file"): String {
        val cleaned = invalidFileChars.replace(name, "_").trim().trimEnd('.')
        return cleaned.ifBlank { fallback }
    }

    fun buildRelativeSubdir(
        category: Category,
        title: String,
        mediaType: MediaType,
        seasonNumber: Int?,
        year: Int?,
    ): String {
        val safeTitle = sanitizeFilename(title, "Unknown")
        return if (mediaType == MediaType.MOVIE) {
            val folder = if (year != null) "$safeTitle ($year)" else safeTitle
            "SeriesManager/${category.folderName}/$folder"
        } else if (seasonNumber != null) {
            val seasonFolder = "Season ${seasonNumber.toString().padStart(2, '0')}"
            "SeriesManager/${category.folderName}/$safeTitle/$seasonFolder"
        } else {
            "SeriesManager/${category.folderName}/$safeTitle"
        }
    }

    fun calculateByteRanges(
        totalBytes: Long,
        numSegments: Int,
        minSegmentBytes: Long = 65_536L,
    ): List<Pair<Long, Long>> {
        if (totalBytes <= 0L) return emptyList()
        val effective = maxOf(1, minOf(numSegments, (totalBytes / minSegmentBytes).toInt().coerceAtLeast(1)))
        val chunk = totalBytes / effective
        val ranges = mutableListOf<Pair<Long, Long>>()
        var start = 0L
        for (i in 0 until effective) {
            val end = if (i == effective - 1) totalBytes - 1L else start + chunk - 1L
            ranges += start to end
            start = end + 1L
        }
        return ranges
    }
}

fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var idx = 0
    while (value >= 1024.0 && idx < units.lastIndex) {
        value /= 1024.0
        idx++
    }
    return if (idx == 0) "${value.toLong()} B" else String.format(Locale.US, "%.1f %s", value, units[idx])
}

fun formatSpeed(bps: Long): String = if (bps <= 0L) "—" else "${formatBytes(bps)}/s"

fun formatEta(seconds: Long?): String {
    if (seconds == null || seconds <= 0L) return "—"
    val mins = seconds / 60
    val secs = seconds % 60
    return when {
        mins >= 60 -> "${mins / 60}h ${mins % 60}m"
        mins > 0 -> "${mins}m ${secs}s"
        else -> "${secs}s"
    }
}
