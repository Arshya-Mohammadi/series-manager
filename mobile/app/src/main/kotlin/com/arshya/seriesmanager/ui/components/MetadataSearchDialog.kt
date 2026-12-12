package com.arshya.seriesmanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.arshya.seriesmanager.data.model.Category
import com.arshya.seriesmanager.data.model.MediaType
import com.arshya.seriesmanager.data.model.MetadataProvider
import com.arshya.seriesmanager.data.model.SearchResultItem
import com.arshya.seriesmanager.ui.MetadataSearchUiState
import com.arshya.seriesmanager.ui.theme.BgCard
import com.arshya.seriesmanager.ui.theme.BgElevated
import com.arshya.seriesmanager.ui.theme.BgSurface
import com.arshya.seriesmanager.ui.theme.BorderSubtle
import com.arshya.seriesmanager.ui.theme.EmeraldAccent
import com.arshya.seriesmanager.ui.theme.IndigoLight
import com.arshya.seriesmanager.ui.theme.TextSecondary

@Composable
fun MetadataEditDialog(
    initialTitle: String,
    initialCategory: Category,
    initialYear: Int?,
    initialOverview: String,
    initialPosterUrl: String?,
    initialProvider: MetadataProvider,
    searchState: MetadataSearchUiState,
    onSearch: (query: String, provider: MetadataProvider, mediaType: MediaType?) -> Unit,
    onSelectSearchResult: (SearchResultItem) -> Unit,
    onSaveManual: (title: String, category: Category, year: Int?, overview: String, posterUrl: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf(initialTitle) }
    var provider by remember { mutableStateOf(initialProvider) }

    var manualTitle by remember { mutableStateOf(initialTitle) }
    var manualCategory by remember { mutableStateOf(initialCategory) }
    var manualYear by remember { mutableStateOf(initialYear?.toString().orEmpty()) }
    var manualOverview by remember { mutableStateOf(initialOverview) }
    var manualPoster by remember { mutableStateOf(initialPosterUrl.orEmpty()) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(max = 640.dp),
            shape = RoundedCornerShape(20.dp),
            color = BgSurface,
            tonalElevation = 8.dp,
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Edit Metadata",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                }

                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = BgCard,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)),
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("Search OMDb / AniList") },
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("Manual") },
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (selectedTab == 0) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilterChip(
                            selected = provider == MetadataProvider.OMDB,
                            onClick = { provider = MetadataProvider.OMDB },
                            label = { Text("OMDb") },
                        )
                        FilterChip(
                            selected = provider == MetadataProvider.ANILIST,
                            onClick = { provider = MetadataProvider.ANILIST },
                            label = { Text("AniList") },
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            label = { Text("Title to search") },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = { onSearch(searchQuery, provider, null) },
                            ),
                        )
                        Button(
                            onClick = { onSearch(searchQuery, provider, null) },
                            enabled = !searchState.isSearching && searchQuery.isNotBlank(),
                        ) {
                            Icon(Icons.Rounded.Search, contentDescription = "Search")
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    when {
                        searchState.isSearching -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(180.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        }

                        searchState.results.isEmpty() -> {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(140.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = searchState.error ?: "Search for a title and tap a match",
                                    color = TextSecondary,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }

                        else -> {
                            LazyColumn(
                                modifier = Modifier.heightIn(max = 320.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(searchState.results) { item ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(BgCard)
                                            .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
                                            .clickable { onSelectSearchResult(item) }
                                            .padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (!item.posterUrl.isNullOrBlank()) {
                                            AsyncImage(
                                                model = item.posterUrl,
                                                contentDescription = item.title,
                                                modifier = Modifier
                                                    .size(width = 48.dp, height = 68.dp)
                                                    .clip(RoundedCornerShape(8.dp)),
                                                contentScale = ContentScale.Crop,
                                            )
                                        } else {
                                            Box(
                                                modifier = Modifier
                                                    .size(width = 48.dp, height = 68.dp)
                                                    .clip(RoundedCornerShape(8.dp))
                                                    .background(BgElevated),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    Icons.Rounded.Movie,
                                                    contentDescription = null,
                                                    tint = TextSecondary,
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = item.title,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                            val subtitleParts = buildList {
                                                item.year?.let { add(it.toString()) }
                                                add(item.category.label)
                                                add(item.provider.name)
                                            }
                                            Text(
                                                text = subtitleParts.joinToString(" • "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = IndigoLight,
                                            )
                                            item.episodeCount?.let { epCount ->
                                                Text(
                                                    text = "$epCount episodes",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = EmeraldAccent,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = manualTitle,
                            onValueChange = { manualTitle = it },
                            label = { Text("Title") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Category.entries.forEach { cat ->
                                FilterChip(
                                    selected = manualCategory == cat,
                                    onClick = { manualCategory = cat },
                                    label = { Text(cat.label) },
                                )
                            }
                        }
                        OutlinedTextField(
                            value = manualYear,
                            onValueChange = { manualYear = it.filter { c -> c.isDigit() }.take(4) },
                            label = { Text("Year") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                        OutlinedTextField(
                            value = manualPoster,
                            onValueChange = { manualPoster = it },
                            label = { Text("Poster URL (optional)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                        )
                        OutlinedTextField(
                            value = manualOverview,
                            onValueChange = { manualOverview = it },
                            label = { Text("Overview") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 3,
                            maxLines = 5,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            OutlinedButton(onClick = onDismiss) {
                                Text("Cancel")
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = {
                                    onSaveManual(
                                        manualTitle.trim(),
                                        manualCategory,
                                        manualYear.toIntOrNull(),
                                        manualOverview.trim(),
                                        manualPoster.trim().takeIf { it.isNotBlank() },
                                    )
                                },
                                enabled = manualTitle.isNotBlank(),
                            ) {
                                Text("Apply")
                            }
                        }
                    }
                }
            }
        }
    }
}
