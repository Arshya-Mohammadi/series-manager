package com.arshya.seriesmanager.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.arshya.seriesmanager.SeriesManagerApp
import com.arshya.seriesmanager.data.model.AnalyzeResult
import com.arshya.seriesmanager.data.model.AppSettings
import com.arshya.seriesmanager.data.model.Category
import com.arshya.seriesmanager.data.model.DownloadTask
import com.arshya.seriesmanager.data.model.EpisodeItem
import com.arshya.seriesmanager.data.model.EpisodeLinkItem
import com.arshya.seriesmanager.data.model.MediaItem
import com.arshya.seriesmanager.data.model.MediaType
import com.arshya.seriesmanager.data.model.MetadataProvider
import com.arshya.seriesmanager.data.model.ParsedLink
import com.arshya.seriesmanager.data.model.SearchResultItem
import com.arshya.seriesmanager.domain.LinkParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AddMediaUiState(
    val urlInput: String = "",
    val episodeCountInput: String = "",
    val useAniList: Boolean = false,
    val isAnalyzing: Boolean = false,
    val isSaving: Boolean = false,
    val error: String? = null,
    val result: AnalyzeResult? = null,
    val selectedEpisodes: Set<Int> = emptySet(),
)

data class MetadataSearchUiState(
    val isSearching: Boolean = false,
    val results: List<SearchResultItem> = emptyList(),
    val error: String? = null,
)

class SeriesManagerViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as SeriesManagerApp
    private val db = app.database
    private val settingsStore = app.settingsStore
    private val metadataRepo = app.metadataRepository
    private val downloadEngine = app.downloadEngine
    private val localImporter = app.localMediaImporter

    val library: StateFlow<List<MediaItem>> = db.library
    val downloads: StateFlow<List<DownloadTask>> = db.downloads
    val settings: StateFlow<AppSettings> = settingsStore.settings

    private val _addState = MutableStateFlow(AddMediaUiState())
    val addState: StateFlow<AddMediaUiState> = _addState.asStateFlow()

    private val _searchState = MutableStateFlow(MetadataSearchUiState())
    val searchState: StateFlow<MetadataSearchUiState> = _searchState.asStateFlow()

    private val _isImportingLocal = MutableStateFlow(false)
    val isImportingLocal: StateFlow<Boolean> = _isImportingLocal.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    fun updateUrlInput(value: String) {
        _addState.update { it.copy(urlInput = value, error = null) }
    }

    fun updateEpisodeCountInput(value: String) {
        val digitsOnly = value.filter { it.isDigit() }.take(4)
        _addState.update { it.copy(episodeCountInput = digitsOnly) }
    }

    fun toggleUseAniList(enabled: Boolean) {
        _addState.update { it.copy(useAniList = enabled) }
    }

    fun analyzeUrl() {
        val current = _addState.value
        val url = current.urlInput.trim()
        if (url.isBlank()) {
            _addState.update { it.copy(error = "Please enter a direct video URL") }
            return
        }
        val epCount = current.episodeCountInput.toIntOrNull()?.coerceIn(1, 2000)
        val provider = if (current.useAniList) MetadataProvider.ANILIST else MetadataProvider.AUTO

        viewModelScope.launch {
            _addState.update { it.copy(isAnalyzing = true, error = null) }
            val parsed = try {
                LinkParser.parseMediaUrl(url)
            } catch (e: Throwable) {
                _addState.update {
                    it.copy(isAnalyzing = false, error = e.message ?: "Could not parse URL")
                }
                return@launch
            }

            val (metadata, warn) = metadataRepo.fetchMetadata(
                parsed = parsed,
                provider = provider,
                omdbApiKey = settingsStore.current.omdbApiKey,
            )

            val resolvedType = parsed.mediaType
            val resolvedCategory = metadata?.category
                ?: if (resolvedType == MediaType.MOVIE) Category.MOVIE else Category.SERIES
            val resolvedTitle = metadata?.title ?: parsed.title
            val effectiveEpCount = epCount ?: if (resolvedType == MediaType.SERIES && parsed.episode != null) {
                null
            } else {
                metadata?.episodeCount
            }

            val episodes = if (resolvedType == MediaType.MOVIE) {
                emptyList()
            } else {
                val epUrls = if (effectiveEpCount != null && effectiveEpCount > 0) {
                    runCatching { LinkParser.generateEpisodeUrls(url, effectiveEpCount) }
                        .getOrElse { listOf((parsed.episode ?: 1) to url) }
                } else {
                    listOf((parsed.episode ?: 1) to url)
                }
                epUrls.map { (epNum, epUrl) ->
                    EpisodeLinkItem(
                        episodeNumber = epNum,
                        title = metadata?.episodeTitles?.get(epNum) ?: "Episode $epNum",
                        url = epUrl,
                    )
                }
            }

            _addState.update {
                it.copy(
                    isAnalyzing = false,
                    error = null,
                    result = AnalyzeResult(
                        title = resolvedTitle,
                        mediaType = resolvedType,
                        category = resolvedCategory,
                        year = parsed.year,
                        season = parsed.season,
                        imdbId = metadata?.imdbId,
                        overview = metadata?.overview.orEmpty(),
                        posterUrl = metadata?.posterUrl,
                        downloadUrl = url,
                        warning = warn,
                        episodes = episodes,
                        providerUsed = provider,
                    ),
                    selectedEpisodes = episodes.map { ep -> ep.episodeNumber }.toSet(),
                )
            }
        }
    }

    fun toggleEpisodeSelected(episodeNumber: Int) {
        _addState.update { state ->
            val updated = state.selectedEpisodes.toMutableSet()
            if (episodeNumber in updated) updated.remove(episodeNumber) else updated.add(episodeNumber)
            state.copy(selectedEpisodes = updated)
        }
    }

    fun setAllEpisodesSelected(selected: Boolean) {
        _addState.update { state ->
            val res = state.result ?: return@update state
            state.copy(
                selectedEpisodes = if (selected) res.episodes.map { it.episodeNumber }.toSet() else emptySet(),
            )
        }
    }

    fun applySearchMatchToAnalysis(item: SearchResultItem) {
        val existing = _addState.value.result ?: return
        viewModelScope.launch {
            _addState.update { it.copy(isAnalyzing = true, error = null) }
            val parsed = ParsedLink(
                title = item.title,
                mediaType = item.mediaType,
                season = existing.season,
                episode = existing.episodes.firstOrNull()?.episodeNumber,
                year = item.year ?: existing.year,
                filename = LinkParser.extractFilenameFromUrl(existing.downloadUrl),
                originalUrl = existing.downloadUrl,
            )
            val (metadata, warn) = metadataRepo.fetchMetadata(
                parsed = parsed,
                provider = item.provider,
                omdbApiKey = settingsStore.current.omdbApiKey,
                externalId = item.externalId,
            )

            val resolvedTitle = metadata?.title ?: item.title
            val resolvedCategory = metadata?.category ?: item.category
            val updatedEpisodes = if (item.mediaType == MediaType.MOVIE) {
                emptyList()
            } else {
                val baseEps = existing.episodes.ifEmpty {
                    listOf(EpisodeLinkItem(1, "Episode 1", existing.downloadUrl))
                }
                baseEps.map { ep ->
                    val newTitle = metadata?.episodeTitles?.get(ep.episodeNumber)
                    if (!newTitle.isNullOrBlank()) ep.copy(title = newTitle) else ep
                }
            }

            _addState.update { state ->
                state.copy(
                    isAnalyzing = false,
                    result = existing.copy(
                        title = resolvedTitle,
                        mediaType = item.mediaType,
                        category = resolvedCategory,
                        year = item.year ?: existing.year,
                        imdbId = metadata?.imdbId ?: item.externalId,
                        overview = metadata?.overview ?: item.overview,
                        posterUrl = metadata?.posterUrl ?: item.posterUrl,
                        warning = warn,
                        episodes = updatedEpisodes,
                        providerUsed = item.provider,
                    ),
                    selectedEpisodes = if (state.selectedEpisodes.isEmpty()) {
                        updatedEpisodes.map { it.episodeNumber }.toSet()
                    } else {
                        state.selectedEpisodes
                    },
                )
            }
        }
    }

    fun applyManualToAnalysis(
        title: String,
        category: Category,
        year: Int?,
        overview: String,
        posterUrl: String?,
    ) {
        _addState.update { state ->
            val existing = state.result ?: return@update state
            val newType = if (category == Category.MOVIE) MediaType.MOVIE else MediaType.SERIES
            state.copy(
                result = existing.copy(
                    title = title.ifBlank { existing.title },
                    category = category,
                    mediaType = newType,
                    year = year,
                    overview = overview,
                    posterUrl = posterUrl?.takeIf { it.isNotBlank() },
                ),
            )
        }
    }

    fun saveAnalyzedMedia(enqueueDownloads: Boolean) {
        val current = _addState.value
        val result = current.result ?: return

        viewModelScope.launch(Dispatchers.IO) {
            _addState.update { it.copy(isSaving = true) }
            try {
                val seasonNum = result.season ?: 1
                val episodeItems = if (result.mediaType == MediaType.MOVIE) {
                    emptyList()
                } else {
                    result.episodes.map { ep ->
                        EpisodeItem(
                            seasonNumber = seasonNum,
                            episodeNumber = ep.episodeNumber,
                            title = ep.title,
                            downloadUrl = ep.url,
                        )
                    }
                }

                val saved = db.upsertMediaItem(
                    imdbId = result.imdbId,
                    title = result.title,
                    mediaType = result.mediaType,
                    category = result.category,
                    year = result.year,
                    overview = result.overview,
                    posterUrl = result.posterUrl,
                    episodes = episodeItems,
                )

                if (!result.posterUrl.isNullOrBlank()) {
                    val localPoster = metadataRepo.cachePoster(result.posterUrl, saved.id)
                    if (localPoster != null) {
                        db.updatePosterLocalPath(saved.id, localPoster)
                    }
                }

                var queuedCount = 0
                if (enqueueDownloads) {
                    if (result.mediaType == MediaType.MOVIE) {
                        val subdir = LinkParser.buildRelativeSubdir(
                            category = result.category,
                            title = saved.title,
                            mediaType = MediaType.MOVIE,
                            seasonNumber = null,
                            year = saved.year,
                        )
                        val filename = LinkParser.extractFilenameFromUrl(result.downloadUrl)
                        downloadEngine.enqueueDownload(
                            mediaItemId = saved.id,
                            episodeId = null,
                            url = result.downloadUrl,
                            filename = filename,
                            relativeSubdir = subdir,
                        )
                        queuedCount = 1
                    } else {
                        val selectedSet = current.selectedEpisodes
                        for (ep in saved.episodes) {
                            if (ep.seasonNumber == seasonNum && ep.episodeNumber in selectedSet) {
                                val subdir = LinkParser.buildRelativeSubdir(
                                    category = result.category,
                                    title = saved.title,
                                    mediaType = MediaType.SERIES,
                                    seasonNumber = ep.seasonNumber,
                                    year = saved.year,
                                )
                                downloadEngine.enqueueDownload(
                                    mediaItemId = saved.id,
                                    episodeId = ep.id,
                                    url = ep.downloadUrl,
                                    filename = LinkParser.extractFilenameFromUrl(ep.downloadUrl),
                                    relativeSubdir = subdir,
                                )
                                queuedCount++
                            }
                        }
                    }
                }

                _addState.update { AddMediaUiState() }
                val message = if (queuedCount > 0) {
                    "Saved '${saved.title}' and queued $queuedCount download(s)"
                } else {
                    "Saved '${saved.title}' to Library"
                }
                _snackbarEvents.emit(message)
            } catch (e: Throwable) {
                _addState.update { it.copy(isSaving = false, error = e.message ?: "Failed to save") }
            }
        }
    }

    fun searchMetadata(query: String, provider: MetadataProvider, mediaType: MediaType?) {
        if (query.isBlank()) return
        viewModelScope.launch {
            _searchState.update { it.copy(isSearching = true, error = null) }
            val results = metadataRepo.search(
                query = query.trim(),
                provider = provider,
                omdbApiKey = settingsStore.current.omdbApiKey,
                mediaType = mediaType,
            )
            _searchState.update {
                it.copy(
                    isSearching = false,
                    results = results,
                    error = if (results.isEmpty()) "No matches found" else null,
                )
            }
        }
    }

    fun clearMetadataSearch() {
        _searchState.value = MetadataSearchUiState()
    }

    fun applySearchMatchToLibraryItem(itemId: Long, match: SearchResultItem) {
        val existing = db.getMediaItem(itemId) ?: return
        val targetSeason = existing.episodes.firstOrNull()?.seasonNumber ?: 1
        viewModelScope.launch(Dispatchers.IO) {
            val (meta, warn) = metadataRepo.fetchMetadata(
                parsed = ParsedLink(
                    title = match.title,
                    mediaType = match.mediaType,
                    season = targetSeason,
                    episode = 1,
                    year = match.year,
                    filename = existing.title,
                    originalUrl = "",
                ),
                provider = match.provider,
                omdbApiKey = settingsStore.current.omdbApiKey,
                externalId = match.externalId,
            )
            if (meta == null) {
                _snackbarEvents.emit(warn ?: "Could not fetch metadata")
                return@launch
            }
            db.updateMediaMetadata(
                itemId = itemId,
                title = meta.title,
                category = meta.category,
                year = match.year ?: existing.year,
                overview = meta.overview,
                posterUrl = meta.posterUrl ?: match.posterUrl,
                imdbId = meta.imdbId ?: match.externalId,
                episodeTitles = meta.episodeTitles,
                targetSeason = targetSeason,
            )
            val poster = meta.posterUrl ?: match.posterUrl
            if (!poster.isNullOrBlank()) {
                val localPoster = metadataRepo.cachePoster(poster, itemId)
                if (localPoster != null) {
                    db.updatePosterLocalPath(itemId, localPoster)
                }
            }
            _snackbarEvents.emit("Updated metadata for '${meta.title}'")
        }
    }

    fun updateLibraryItemManual(
        itemId: Long,
        title: String,
        category: Category,
        year: Int?,
        overview: String,
        posterUrl: String?,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            db.updateMediaMetadata(
                itemId = itemId,
                title = title,
                category = category,
                year = year,
                overview = overview,
                posterUrl = posterUrl,
            )
            if (!posterUrl.isNullOrBlank()) {
                val localPoster = metadataRepo.cachePoster(posterUrl, itemId)
                if (localPoster != null) {
                    db.updatePosterLocalPath(itemId, localPoster)
                }
            }
            _snackbarEvents.emit("Updated '$title'")
        }
    }

    fun enqueueEpisodeDownload(media: MediaItem, episode: EpisodeItem) {
        val url = episode.downloadUrl
        if (url.isBlank() || url.startsWith("content://")) {
            viewModelScope.launch { _snackbarEvents.emit("No remote URL for this episode") }
            return
        }
        val subdir = LinkParser.buildRelativeSubdir(
            category = media.category,
            title = media.title,
            mediaType = media.mediaType,
            seasonNumber = episode.seasonNumber,
            year = media.year,
        )
        val filename = LinkParser.extractFilenameFromUrl(url)
        downloadEngine.enqueueDownload(
            mediaItemId = media.id,
            episodeId = episode.id,
            url = url,
            filename = filename,
            relativeSubdir = subdir,
        )
        viewModelScope.launch {
            _snackbarEvents.emit("Queued S%02dE%02d".format(episode.seasonNumber, episode.episodeNumber))
        }
    }

    fun enqueueMissingEpisodes(media: MediaItem) {
        val missing = media.episodes.filter { !it.isDownloaded && it.downloadUrl.isNotBlank() && !it.downloadUrl.startsWith("content://") }
        if (missing.isEmpty()) {
            viewModelScope.launch { _snackbarEvents.emit("No pending episodes with download URLs") }
            return
        }
        for (ep in missing) {
            val subdir = LinkParser.buildRelativeSubdir(
                category = media.category,
                title = media.title,
                mediaType = media.mediaType,
                seasonNumber = ep.seasonNumber,
                year = media.year,
            )
            downloadEngine.enqueueDownload(
                mediaItemId = media.id,
                episodeId = ep.id,
                url = ep.downloadUrl,
                filename = LinkParser.extractFilenameFromUrl(ep.downloadUrl),
                relativeSubdir = subdir,
            )
        }
        viewModelScope.launch {
            _snackbarEvents.emit("Queued ${missing.size} episode(s) for download")
        }
    }

    fun deleteLibraryItem(itemId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            db.deleteMediaItem(itemId)
            _snackbarEvents.emit("Removed from Library")
        }
    }

    fun importLocalFolder(treeUri: Uri, useAniList: Boolean) {
        viewModelScope.launch {
            _isImportingLocal.value = true
            try {
                val provider = if (useAniList) MetadataProvider.ANILIST else MetadataProvider.AUTO
                val summary = localImporter.importFolder(treeUri, provider)
                val msg = if (summary.filesImported == 0) {
                    "No video files found in selected folder"
                } else {
                    "Imported ${summary.filesImported} file(s) into ${summary.groupsImported} title(s)"
                }
                _snackbarEvents.emit(msg)
            } catch (e: Throwable) {
                _snackbarEvents.emit("Import failed: ${e.message ?: "Unknown error"}")
            } finally {
                _isImportingLocal.value = false
            }
        }
    }

    fun pauseDownload(taskId: Long) = downloadEngine.pauseDownload(taskId)
    fun resumeDownload(taskId: Long) = downloadEngine.resumeDownload(taskId)
    fun retryDownload(taskId: Long) = downloadEngine.retryDownload(taskId)
    fun cancelDownload(taskId: Long) = downloadEngine.cancelDownload(taskId)
    fun deleteDownloadTask(taskId: Long) = downloadEngine.deleteTask(taskId)

    fun saveSettings(omdbKey: String, maxConcurrent: Int, segments: Int) {
        settingsStore.update(
            omdbApiKey = omdbKey,
            maxConcurrentDownloads = maxConcurrent,
            defaultSegments = segments,
        )
        downloadEngine.schedulePending()
        viewModelScope.launch {
            _snackbarEvents.emit("Settings saved")
        }
    }
}
