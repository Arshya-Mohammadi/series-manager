package com.arshya.seriesmanager.data.local

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.arshya.seriesmanager.data.model.Category
import com.arshya.seriesmanager.data.model.EpisodeItem
import com.arshya.seriesmanager.data.model.MediaType
import com.arshya.seriesmanager.data.model.MetadataProvider
import com.arshya.seriesmanager.data.model.ParsedLink
import com.arshya.seriesmanager.data.remote.MetadataRepository
import com.arshya.seriesmanager.domain.LinkParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ImportSummary(
    val groupsImported: Int,
    val filesImported: Int,
    val scannedFiles: Int,
)

class LocalMediaImporter(
    private val context: Context,
    private val db: AppDatabase,
    private val metadataRepo: MetadataRepository,
    private val settingsStore: SettingsStore,
) {
    private val videoExtensions = setOf(
        "mkv", "mp4", "avi", "mov", "webm", "m4v", "ts", "flv", "wmv",
    )

    private data class RawVideoEntry(
        val filename: String,
        val uriString: String,
        val fileSize: Long,
        val parentFolder: String?,
        val grandParentFolder: String?,
        val ancestorNames: List<String>,
    )

    suspend fun importFolder(
        treeUri: Uri,
        provider: MetadataProvider = MetadataProvider.AUTO,
    ): ImportSummary = withContext(Dispatchers.IO) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }

        val root = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@withContext ImportSummary(0, 0, 0)

        val entries = mutableListOf<RawVideoEntry>()
        collectVideoFiles(
            dir = root,
            parentName = root.name,
            grandParentName = null,
            ancestorNames = listOfNotNull(root.name),
            out = entries,
        )

        if (entries.isEmpty()) {
            return@withContext ImportSummary(0, 0, 0)
        }

        data class GroupKey(
            val normalizedTitle: String,
            val mediaType: MediaType,
        )

        data class ParsedEntry(
            val entry: RawVideoEntry,
            val parsed: ParsedLink,
            val inferredCategory: Category,
        )

        val grouped = linkedMapOf<GroupKey, MutableList<ParsedEntry>>()

        for (entry in entries) {
            val parsed = runCatching {
                LinkParser.parseLocalFilename(
                    filename = entry.filename,
                    parentFolderName = entry.parentFolder,
                    grandParentFolderName = entry.grandParentFolder,
                    uriString = entry.uriString,
                )
            }.getOrElse {
                ParsedLink(
                    title = entry.filename.substringBeforeLast('.'),
                    mediaType = MediaType.MOVIE,
                    season = null,
                    episode = null,
                    year = null,
                    filename = entry.filename,
                    originalUrl = entry.uriString,
                )
            }
            val category = inferCategoryFromAncestors(entry.ancestorNames, parsed.mediaType)
            val keyTitle = parsed.title.ifBlank { entry.filename.substringBeforeLast('.') }
                .trim()
                .lowercase()
            val key = GroupKey(keyTitle, parsed.mediaType)
            grouped.getOrPut(key) { mutableListOf() }.add(
                ParsedEntry(entry, parsed, category),
            )
        }

        val apiKey = settingsStore.current.omdbApiKey
        var groupsImported = 0
        var filesImported = 0

        for ((_, groupEntries) in grouped) {
            val sample = groupEntries.first()
            val effectiveProvider = if (sample.inferredCategory == Category.ANIME && provider == MetadataProvider.AUTO) {
                MetadataProvider.ANILIST
            } else {
                provider
            }
            val (meta, _) = metadataRepo.fetchMetadata(
                parsed = sample.parsed,
                provider = effectiveProvider,
                omdbApiKey = apiKey,
            )

            val resolvedTitle = meta?.title ?: sample.parsed.title.ifBlank {
                sample.entry.filename.substringBeforeLast('.')
            }
            val resolvedType = sample.parsed.mediaType
            val resolvedCategory = when {
                sample.inferredCategory == Category.ANIME || sample.inferredCategory == Category.ANIMATION -> sample.inferredCategory
                meta != null -> meta.category
                else -> sample.inferredCategory
            }

            if (resolvedType == MediaType.MOVIE) {
                val bestEntry = groupEntries.maxByOrNull { it.entry.fileSize } ?: sample
                val saved = db.upsertMediaItem(
                    imdbId = meta?.imdbId,
                    title = resolvedTitle,
                    mediaType = MediaType.MOVIE,
                    category = resolvedCategory,
                    year = sample.parsed.year,
                    overview = meta?.overview ?: "",
                    posterUrl = meta?.posterUrl,
                    episodes = emptyList(),
                    markMovieDownloadedPath = bestEntry.entry.uriString,
                )
                if (!meta?.posterUrl.isNullOrBlank()) {
                    val localPoster = metadataRepo.cachePoster(meta!!.posterUrl!!, saved.id)
                    if (localPoster != null) {
                        db.updatePosterLocalPath(saved.id, localPoster)
                    }
                }
                groupsImported++
                filesImported += groupEntries.size
            } else {
                val sampleSeason = sample.parsed.season ?: 1
                val episodes = groupEntries.mapIndexed { idx, item ->
                    val sNum = item.parsed.season ?: 1
                    val eNum = item.parsed.episode ?: (idx + 1)
                    val epMetaTitle = if (sNum == sampleSeason) {
                        meta?.episodeTitles?.get(eNum)
                    } else {
                        null
                    }
                    EpisodeItem(
                        seasonNumber = sNum,
                        episodeNumber = eNum,
                        title = epMetaTitle ?: "Episode $eNum",
                        downloadUrl = item.entry.uriString,
                        filePath = item.entry.uriString,
                        fileSize = item.entry.fileSize,
                        isDownloaded = true,
                    )
                }.sortedWith(compareBy<EpisodeItem> { it.seasonNumber }.thenBy { it.episodeNumber })

                val saved = db.upsertMediaItem(
                    imdbId = meta?.imdbId,
                    title = resolvedTitle,
                    mediaType = MediaType.SERIES,
                    category = resolvedCategory,
                    year = sample.parsed.year,
                    overview = meta?.overview ?: "",
                    posterUrl = meta?.posterUrl,
                    episodes = episodes,
                )
                if (!meta?.posterUrl.isNullOrBlank()) {
                    val localPoster = metadataRepo.cachePoster(meta!!.posterUrl!!, saved.id)
                    if (localPoster != null) {
                        db.updatePosterLocalPath(saved.id, localPoster)
                    }
                }
                groupsImported++
                filesImported += episodes.size
            }
        }

        ImportSummary(
            groupsImported = groupsImported,
            filesImported = filesImported,
            scannedFiles = entries.size,
        )
    }

    private fun collectVideoFiles(
        dir: DocumentFile,
        parentName: String?,
        grandParentName: String?,
        ancestorNames: List<String>,
        out: MutableList<RawVideoEntry>,
    ) {
        for (child in dir.listFiles()) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue
            if (child.isDirectory) {
                collectVideoFiles(
                    dir = child,
                    parentName = name,
                    grandParentName = parentName,
                    ancestorNames = ancestorNames + name,
                    out = out,
                )
            } else if (child.isFile) {
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext in videoExtensions) {
                    out += RawVideoEntry(
                        filename = name,
                        uriString = child.uri.toString(),
                        fileSize = child.length().coerceAtLeast(0L),
                        parentFolder = parentName,
                        grandParentFolder = grandParentName,
                        ancestorNames = ancestorNames,
                    )
                }
            }
        }
    }

    private fun inferCategoryFromAncestors(ancestors: List<String>, mediaType: MediaType): Category {
        val joined = ancestors.joinToString(" ").lowercase()
        return when {
            "anime" in joined -> Category.ANIME
            "animation" in joined -> Category.ANIMATION
            "movie" in joined || "movies" in joined || "film" in joined -> Category.MOVIE
            mediaType == MediaType.MOVIE -> Category.MOVIE
            else -> Category.SERIES
        }
    }
}
