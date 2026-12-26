package com.arshya.seriesmanager.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.arshya.seriesmanager.data.model.Category
import com.arshya.seriesmanager.data.model.MediaType
import com.arshya.seriesmanager.data.model.MetadataProvider
import com.arshya.seriesmanager.data.model.SearchResultItem
import com.arshya.seriesmanager.domain.LinkParser
import com.arshya.seriesmanager.ui.AddMediaUiState
import com.arshya.seriesmanager.ui.MetadataSearchUiState
import com.arshya.seriesmanager.ui.components.MetadataEditDialog
import com.arshya.seriesmanager.ui.theme.AmberWarn
import com.arshya.seriesmanager.ui.theme.BgCard
import com.arshya.seriesmanager.ui.theme.BgElevated
import com.arshya.seriesmanager.ui.theme.BorderSubtle
import com.arshya.seriesmanager.ui.theme.EmeraldAccent
import com.arshya.seriesmanager.ui.theme.IndigoLight
import com.arshya.seriesmanager.ui.theme.IndigoPrimary
import com.arshya.seriesmanager.ui.theme.RoseError
import com.arshya.seriesmanager.ui.theme.TextSecondary

@Composable
fun AddMediaScreen(
    state: AddMediaUiState,
    searchState: MetadataSearchUiState,
    onUrlChange: (String) -> Unit,
    onEpisodeCountChange: (String) -> Unit,
    onManualSeasonChange: (String) -> Unit,
    onEpisodeStartChange: (String) -> Unit,
    onEpisodeEndChange: (String) -> Unit,
    onToggleZeroPad: (Boolean) -> Unit,
    onManualMediaTypeChange: (MediaType?) -> Unit,
    onToggleAniList: (Boolean) -> Unit,
    onAnalyze: () -> Unit,
    onToggleEpisode: (Int) -> Unit,
    onSelectAll: (Boolean) -> Unit,
    onSearchMetadata: (String, MetadataProvider, MediaType?) -> Unit,
    onSelectSearchMatch: (SearchResultItem) -> Unit,
    onApplyManualMetadata: (String, Category, Int?, String, String?) -> Unit,
    onClearSearch: () -> Unit,
    onSaveAndDownload: () -> Unit,
    onSaveOnly: () -> Unit,
) {
    var showEditModal by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }
    val result = state.result
    val hasWildcard = "*" in state.urlInput

    if (showEditModal && result != null) {
        MetadataEditDialog(
            initialTitle = result.title,
            initialCategory = result.category,
            initialYear = result.year,
            initialOverview = result.overview,
            initialPosterUrl = result.posterUrl,
            initialProvider = if (state.useAniList) MetadataProvider.ANILIST else MetadataProvider.OMDB,
            searchState = searchState,
            onSearch = onSearchMetadata,
            onSelectSearchResult = { item ->
                onSelectSearchMatch(item)
                showEditModal = false
                onClearSearch()
            },
            onSaveManual = { title, cat, year, overview, poster ->
                onApplyManualMetadata(title, cat, year, overview, poster)
                showEditModal = false
            },
            onDismiss = {
                showEditModal = false
                onClearSearch()
            },
        )
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Analyze & Download",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "Paste a direct MKV/MP4 URL to auto-detect title, episodes, and metadata.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary,
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = BgCard),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = state.urlInput,
                        onValueChange = {
                            onUrlChange(it)
                            if ("*" in it) showAdvanced = true
                        },
                        label = { Text("Direct Video URL (use * for IDM batch)") },
                        placeholder = { Text("https://.../Anime.Ep.*.720p.mkv") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3,
                        trailingIcon = {
                            if (state.urlInput.isNotEmpty()) {
                                IconButton(onClick = { onUrlChange("") }) {
                                    Icon(Icons.Rounded.Clear, contentDescription = "Clear URL")
                                }
                            }
                        },
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(onClick = { showAdvanced = !showAdvanced }) {
                            Text(
                                if (showAdvanced) "Hide Manual Season / Range"
                                else "Manual Season / Range (* wildcard)",
                                color = IndigoLight,
                            )
                        }
                        if (hasWildcard) {
                            Text(
                                text = "Wildcard (*) active",
                                style = MaterialTheme.typography.labelSmall,
                                color = EmeraldAccent,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    if (showAdvanced || hasWildcard) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(BgElevated)
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilterChip(
                                    selected = state.manualMediaType == null,
                                    onClick = { onManualMediaTypeChange(null) },
                                    label = { Text("Auto") },
                                )
                                FilterChip(
                                    selected = state.manualMediaType == MediaType.SERIES,
                                    onClick = { onManualMediaTypeChange(MediaType.SERIES) },
                                    label = { Text("Series") },
                                )
                                FilterChip(
                                    selected = state.manualMediaType == MediaType.MOVIE,
                                    onClick = { onManualMediaTypeChange(MediaType.MOVIE) },
                                    label = { Text("Movie") },
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = state.manualSeasonInput,
                                    onValueChange = onManualSeasonChange,
                                    label = { Text("Season") },
                                    placeholder = { Text("1") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                )
                                OutlinedTextField(
                                    value = state.episodeStartInput,
                                    onValueChange = onEpisodeStartChange,
                                    label = { Text("From Ep") },
                                    placeholder = { Text("1") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                )
                                OutlinedTextField(
                                    value = state.episodeEndInput,
                                    onValueChange = onEpisodeEndChange,
                                    label = { Text("To Ep") },
                                    placeholder = { Text("12") },
                                    modifier = Modifier.weight(1f),
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.clickable { onToggleZeroPad(!state.zeroPad) },
                            ) {
                                Checkbox(
                                    checked = state.zeroPad,
                                    onCheckedChange = onToggleZeroPad,
                                )
                                Text(
                                    text = "Zero-pad episode numbers (01, 02, ...)",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = state.episodeCountInput,
                            onValueChange = onEpisodeCountChange,
                            label = { Text("Episodes (opt)") },
                            placeholder = { Text("e.g. 12") },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Use AniList",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Switch(
                                checked = state.useAniList,
                                onCheckedChange = onToggleAniList,
                            )
                        }
                    }

                    Button(
                        onClick = onAnalyze,
                        enabled = !state.isAnalyzing && state.urlInput.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (state.isAnalyzing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Analyzing...")
                        } else {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Analyze Link")
                        }
                    }

                    state.error?.takeIf { it.isNotBlank() }?.let { err ->
                        Text(
                            text = err,
                            color = RoseError,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }

        if (result != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = BgCard),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (!result.posterUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = result.posterUrl,
                                    contentDescription = result.title,
                                    modifier = Modifier
                                        .size(width = 88.dp, height = 128.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                    contentScale = ContentScale.Crop,
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(width = 88.dp, height = 128.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(BgElevated),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Rounded.Movie,
                                        contentDescription = null,
                                        tint = TextSecondary,
                                        modifier = Modifier.size(32.dp),
                                    )
                                }
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = result.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                val tags = buildList {
                                    result.year?.let { add(it.toString()) }
                                    add(result.category.label)
                                    result.season?.let { add("S%02d".format(it)) }
                                }
                                Text(
                                    text = tags.joinToString(" • "),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = IndigoLight,
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                if (result.overview.isNotBlank()) {
                                    Text(
                                        text = result.overview,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = TextSecondary,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        result.warning?.takeIf { it.isNotBlank() }?.let { warn ->
                            Text(
                                text = warn,
                                color = AmberWarn,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }

                        OutlinedButton(
                            onClick = { showEditModal = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Edit Metadata (Search / Manual)")
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val selectedCount = result.episodes.count { it.episodeNumber in state.selectedEpisodes }
                            val canDownload = result.mediaType == MediaType.MOVIE || selectedCount > 0
                            Button(
                                onClick = onSaveAndDownload,
                                enabled = !state.isSaving && canDownload,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent),
                            ) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    if (result.mediaType == MediaType.MOVIE) {
                                        "Download"
                                    } else {
                                        "Download ($selectedCount)"
                                    },
                                )
                            }
                            OutlinedButton(
                                onClick = onSaveOnly,
                                enabled = !state.isSaving,
                            ) {
                                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save")
                            }
                        }
                    }
                }
            }

            if (result.episodes.isNotEmpty()) {
                val seasonNum = result.season ?: 1
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Episodes (${result.episodes.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Row {
                            TextButton(onClick = { onSelectAll(true) }) {
                                Icon(Icons.Rounded.CheckBox, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("All")
                            }
                            TextButton(onClick = { onSelectAll(false) }) {
                                Icon(
                                    Icons.Rounded.CheckBoxOutlineBlank,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("None")
                            }
                        }
                    }
                }

                items(result.episodes, key = { it.episodeNumber }) { ep ->
                    val isSelected = ep.episodeNumber in state.selectedEpisodes
                    val epFilename = remember(ep.url) { LinkParser.extractFilenameFromUrl(ep.url) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(BgCard)
                            .border(
                                1.dp,
                                if (isSelected) IndigoPrimary.copy(alpha = 0.5f) else BorderSubtle,
                                RoundedCornerShape(12.dp),
                            )
                            .clickable { onToggleEpisode(ep.episodeNumber) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = isSelected,
                            onCheckedChange = { onToggleEpisode(ep.episodeNumber) },
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "S%02dE%02d • %s".format(seasonNum, ep.episodeNumber, ep.title),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = epFilename,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}
