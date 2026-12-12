package com.arshya.seriesmanager.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.arshya.seriesmanager.data.model.Category
import com.arshya.seriesmanager.data.model.EpisodeItem
import com.arshya.seriesmanager.data.model.MediaItem
import com.arshya.seriesmanager.data.model.MediaType
import com.arshya.seriesmanager.data.model.MetadataProvider
import com.arshya.seriesmanager.data.model.SearchResultItem
import com.arshya.seriesmanager.domain.formatBytes
import com.arshya.seriesmanager.ui.MetadataSearchUiState
import com.arshya.seriesmanager.ui.components.MetadataEditDialog
import com.arshya.seriesmanager.ui.theme.BgCard
import com.arshya.seriesmanager.ui.theme.BgElevated
import com.arshya.seriesmanager.ui.theme.BgPrimary
import com.arshya.seriesmanager.ui.theme.BgSurface
import com.arshya.seriesmanager.ui.theme.EmeraldAccent
import com.arshya.seriesmanager.ui.theme.IndigoLight
import com.arshya.seriesmanager.ui.theme.RoseError
import com.arshya.seriesmanager.ui.theme.TextSecondary
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    items: List<MediaItem>,
    isImporting: Boolean,
    searchState: MetadataSearchUiState,
    onImportFolder: (treeUri: Uri, useAniList: Boolean) -> Unit,
    onSearchMetadata: (String, MetadataProvider, MediaType?) -> Unit,
    onSelectSearchMatch: (itemId: Long, match: SearchResultItem) -> Unit,
    onUpdateManualMetadata: (itemId: Long, title: String, category: Category, year: Int?, overview: String, posterUrl: String?) -> Unit,
    onClearSearch: () -> Unit,
    onDownloadEpisode: (MediaItem, EpisodeItem) -> Unit,
    onDownloadMissing: (MediaItem) -> Unit,
    onDeleteItem: (Long) -> Unit,
) {
    val context = LocalContext.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<Category?>(null) }
    var selectedMediaId by remember { mutableStateOf<Long?>(null) }
    var showImportDialog by remember { mutableStateOf(false) }
    var importUseAniList by remember { mutableStateOf(false) }
    var showEditDialogForId by remember { mutableStateOf<Long?>(null) }
    var confirmDeleteId by remember { mutableStateOf<Long?>(null) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            onImportFolder(uri, importUseAniList)
        }
    }

    val filtered = remember(items, searchQuery, selectedCategory) {
        items.filter { item ->
            val catOk = selectedCategory == null || item.category == selectedCategory
            val qOk = searchQuery.isBlank() || item.title.contains(searchQuery.trim(), ignoreCase = true)
            catOk && qOk
        }
    }

    val selectedMedia = remember(items, selectedMediaId) {
        selectedMediaId?.let { id -> items.firstOrNull { it.id == id } }
    }
    val editTarget = remember(items, showEditDialogForId) {
        showEditDialogForId?.let { id -> items.firstOrNull { it.id == id } }
    }

    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false },
            title = { Text("Import Local Media Folder") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Scan a folder on your device (Movies, Series, or Anime) and add video files into your offline library.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Use AniList for anime")
                        Switch(
                            checked = importUseAniList,
                            onCheckedChange = { importUseAniList = it },
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showImportDialog = false
                        folderPicker.launch(null)
                    },
                ) {
                    Text("Pick Folder")
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (editTarget != null) {
        MetadataEditDialog(
            initialTitle = editTarget.title,
            initialCategory = editTarget.category,
            initialYear = editTarget.year,
            initialOverview = editTarget.overview,
            initialPosterUrl = editTarget.posterUrl,
            initialProvider = if (editTarget.category == Category.ANIME) MetadataProvider.ANILIST else MetadataProvider.OMDB,
            searchState = searchState,
            onSearch = onSearchMetadata,
            onSelectSearchResult = { match ->
                onSelectSearchMatch(editTarget.id, match)
                showEditDialogForId = null
                onClearSearch()
            },
            onSaveManual = { title, cat, year, overview, poster ->
                onUpdateManualMetadata(editTarget.id, title, cat, year, overview, poster)
                showEditDialogForId = null
            },
            onDismiss = {
                showEditDialogForId = null
                onClearSearch()
            },
        )
    }

    confirmDeleteId?.let { deleteId ->
        val title = items.firstOrNull { it.id == deleteId }?.title ?: "item"
        AlertDialog(
            onDismissRequest = { confirmDeleteId = null },
            title = { Text("Remove from Library?") },
            text = { Text("Remove '$title' from your library database? Downloaded video files in Downloads remain on storage.") },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDeleteId = null
                        selectedMediaId = null
                        onDeleteItem(deleteId)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RoseError),
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteId = null }) {
                    Text("Cancel")
                }
            },
        )
    }

    if (selectedMedia != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { selectedMediaId = null },
            sheetState = sheetState,
            containerColor = BgSurface,
        ) {
            MediaDetailSheet(
                media = selectedMedia,
                onPlayUri = { uriStr -> openVideoPlayer(context, uriStr) },
                onDownloadEpisode = { ep -> onDownloadEpisode(selectedMedia, ep) },
                onDownloadMissing = { onDownloadMissing(selectedMedia) },
                onEditMetadata = { showEditDialogForId = selectedMedia.id },
                onDelete = { confirmDeleteId = selectedMedia.id },
            )
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = "Library",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "${items.size} title(s) saved offline",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }

            OutlinedButton(
                onClick = { showImportDialog = true },
                enabled = !isImporting,
            ) {
                if (isImporting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Scanning...")
                } else {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Import")
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search library...") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Rounded.Clear, contentDescription = "Clear")
                    }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(
                selected = selectedCategory == null,
                onClick = { selectedCategory = null },
                label = { Text("All") },
            )
            Category.entries.forEach { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { selectedCategory = cat },
                    label = { Text(cat.label) },
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (items.isEmpty()) {
                        "Your library is empty.\nAnalyze a link or import a local folder."
                    } else {
                        "No matching titles"
                    },
                    color = TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(148.dp),
                contentPadding = PaddingValues(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.id }) { media ->
                    MediaPosterCard(
                        media = media,
                        onClick = { selectedMediaId = media.id },
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaPosterCard(
    media: MediaItem,
    onClick: () -> Unit,
) {
    val posterModel: Any? = remember(media.posterLocalPath, media.posterUrl) {
        val localFile = media.posterLocalPath?.let { File(it) }
        if (localFile != null && localFile.exists()) localFile else media.posterUrl
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = BgCard),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.68f)
                    .background(BgElevated),
            ) {
                if (posterModel != null) {
                    AsyncImage(
                        model = posterModel,
                        contentDescription = media.title,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Rounded.Movie,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }

                // Category badge top-left
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(BgPrimary.copy(alpha = 0.82f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = media.category.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = IndigoLight,
                    )
                }

                // Offline count badge bottom-right
                val statusBadge = if (media.mediaType == MediaType.MOVIE) {
                    if (media.isDownloaded) "Offline" else "Saved"
                } else {
                    val dlCount = media.episodes.count { it.isDownloaded }
                    "$dlCount/${media.episodes.size}"
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(EmeraldAccent.copy(alpha = 0.9f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = statusBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF022C22),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }

            Column(modifier = Modifier.padding(10.dp)) {
                Text(
                    text = media.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = media.year?.toString() ?: "Unknown year",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun MediaDetailSheet(
    media: MediaItem,
    onPlayUri: (String) -> Unit,
    onDownloadEpisode: (EpisodeItem) -> Unit,
    onDownloadMissing: () -> Unit,
    onEditMetadata: () -> Unit,
    onDelete: () -> Unit,
) {
    val seasons = remember(media.episodes) {
        media.episodes.map { it.seasonNumber }.distinct().sorted()
    }
    var selectedSeason by remember(media.id, seasons) {
        mutableIntStateOf(seasons.firstOrNull() ?: 1)
    }

    val posterModel: Any? = remember(media.posterLocalPath, media.posterUrl) {
        val localFile = media.posterLocalPath?.let { File(it) }
        if (localFile != null && localFile.exists()) localFile else media.posterUrl
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (posterModel != null) {
                    AsyncImage(
                        model = posterModel,
                        contentDescription = media.title,
                        modifier = Modifier
                            .size(width = 88.dp, height = 128.dp)
                            .clip(RoundedCornerShape(10.dp)),
                        contentScale = ContentScale.Crop,
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = media.title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    val metaLine = listOfNotNull(
                        media.year?.toString(),
                        media.category.label,
                        if (media.mediaType == MediaType.SERIES) "${media.episodes.size} ep" else "Movie",
                    ).joinToString(" • ")
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.labelMedium,
                        color = IndigoLight,
                    )
                    if (media.overview.isNotBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = media.overview,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary,
                            maxLines = 5,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onEditMetadata,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Edit Metadata")
                }

                val hasPending = media.episodes.any {
                    !it.isDownloaded && it.downloadUrl.isNotBlank() && !it.downloadUrl.startsWith("content://")
                }
                if (hasPending) {
                    Button(
                        onClick = onDownloadMissing,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent),
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Download All")
                    }
                }

                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = RoseError)
                }
            }
        }

        if (media.mediaType == MediaType.MOVIE) {
            if (media.isDownloaded && !media.filePath.isNullOrBlank()) {
                item {
                    Button(
                        onClick = { onPlayUri(media.filePath) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Play Movie")
                    }
                }
            }
        } else if (seasons.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    seasons.forEach { season ->
                        FilterChip(
                            selected = selectedSeason == season,
                            onClick = { selectedSeason = season },
                            label = { Text("Season $season") },
                        )
                    }
                }
            }

            val seasonEpisodes = media.episodes.filter { it.seasonNumber == selectedSeason }
            items(seasonEpisodes, key = { it.id }) { ep ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(BgCard)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "E%02d • %s".format(ep.episodeNumber, ep.title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val info = buildList {
                            if (ep.isDownloaded) add("Downloaded")
                            val epSize = ep.fileSize
                            if (epSize != null && epSize > 0L) add(formatBytes(epSize))
                        }
                        if (info.isNotEmpty()) {
                            Text(
                                text = info.joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (ep.isDownloaded) EmeraldAccent else TextSecondary,
                            )
                        }
                    }

                    if (ep.isDownloaded && !ep.filePath.isNullOrBlank()) {
                        Icon(
                            Icons.Rounded.CheckCircle,
                            contentDescription = "Offline",
                            tint = EmeraldAccent,
                            modifier = Modifier.size(18.dp),
                        )
                        IconButton(onClick = { onPlayUri(ep.filePath) }) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Play")
                        }
                    } else if (ep.downloadUrl.isNotBlank() && !ep.downloadUrl.startsWith("content://")) {
                        IconButton(onClick = { onDownloadEpisode(ep) }) {
                            Icon(Icons.Rounded.Download, contentDescription = "Download", tint = IndigoLight)
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(24.dp)) }
    }
}

private fun openVideoPlayer(context: Context, uriString: String) {
    val parsed = Uri.parse(uriString)
    val playUri = if (parsed.scheme == "file" && parsed.path != null) {
        runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                File(parsed.path!!),
            )
        }.getOrDefault(parsed)
    } else {
        parsed
    }
    val intent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(playUri, "video/*")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "Open video with"))
    } catch (_: Throwable) {
        Toast.makeText(context, "No video player app found on device", Toast.LENGTH_SHORT).show()
    }
}
