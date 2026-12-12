package com.arshya.seriesmanager.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.arshya.seriesmanager.data.model.AppSettings
import com.arshya.seriesmanager.ui.theme.BgCard
import com.arshya.seriesmanager.ui.theme.IndigoLight
import com.arshya.seriesmanager.ui.theme.TextSecondary
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onSave: (omdbKey: String, maxConcurrent: Int, segments: Int) -> Unit,
) {
    var omdbKey by remember(settings.omdbApiKey) { mutableStateOf(settings.omdbApiKey) }
    var maxConcurrent by remember(settings.maxConcurrentDownloads) {
        mutableIntStateOf(settings.maxConcurrentDownloads)
    }
    var segments by remember(settings.defaultSegments) {
        mutableIntStateOf(settings.defaultSegments)
    }

    LaunchedEffect(settings) {
        omdbKey = settings.omdbApiKey
        maxConcurrent = settings.maxConcurrentDownloads
        segments = settings.defaultSegments
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Settings",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = "Configure metadata providers and multi-segment downloader behavior.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
        )

        Card(
            colors = CardDefaults.cardColors(containerColor = BgCard),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Metadata Provider",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                OutlinedTextField(
                    value = omdbKey,
                    onValueChange = { omdbKey = it },
                    label = { Text("OMDb API Key") },
                    placeholder = { Text("Enter your OMDb key") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Text(
                    text = "Used for Movies, TV Series, and episode title lookup. AniList works without an API key.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = BgCard),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Download Engine",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Max Concurrent Downloads")
                        Text(
                            text = "$maxConcurrent",
                            color = IndigoLight,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Slider(
                        value = maxConcurrent.toFloat(),
                        onValueChange = { maxConcurrent = it.roundToInt().coerceIn(1, 6) },
                        valueRange = 1f..6f,
                        steps = 4,
                    )
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Segments Per File")
                        Text(
                            text = "$segments",
                            color = IndigoLight,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Slider(
                        value = segments.toFloat(),
                        onValueChange = { segments = it.roundToInt().coerceIn(1, 8) },
                        valueRange = 1f..8f,
                        steps = 6,
                    )
                    Text(
                        text = "Higher segments split downloads into parallel HTTP Range connections when supported by the server.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary,
                    )
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = BgCard),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "Storage Location",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Completed videos are automatically exported to:\nDownloads/SeriesManager/<Category>/<Title>/",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                )
            }
        }

        Button(
            onClick = { onSave(omdbKey, maxConcurrent, segments) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Save Settings")
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}
