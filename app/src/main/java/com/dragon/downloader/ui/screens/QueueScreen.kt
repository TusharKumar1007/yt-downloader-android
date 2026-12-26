package com.dragon.downloader.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dragon.downloader.domain.model.DownloadMode
import com.dragon.downloader.domain.model.PlaylistInfo
import com.dragon.downloader.domain.model.QueueItem
import com.dragon.downloader.domain.model.QueueItemStatus
import com.dragon.downloader.domain.model.UiState
import com.dragon.downloader.ui.theme.SuccessGreen

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QueueScreen(
    playlistUrl: String,
    playlistState: UiState<PlaylistInfo>,
    selectedPlaylistIds: Set<String>,
    batchText: String,
    queueMode: DownloadMode,
    queueResolution: String,
    queueItems: List<QueueItem>,
    isQueueRunning: Boolean,
    queueSummary: String,
    onPlaylistUrlChange: (String) -> Unit,
    onLoadPlaylist: () -> Unit,
    onTogglePlaylistEntry: (String) -> Unit,
    onSelectAllPlaylist: () -> Unit,
    onClearPlaylistSelection: () -> Unit,
    onAddSelectedPlaylistToQueue: () -> Unit,
    onBookmarkSelectedPlaylist: () -> Int = { 0 },
    onBookmarkWholePlaylist: () -> Int = { 0 },
    onBatchTextChange: (String) -> Unit,
    onAddBatchLinksToQueue: () -> Unit,
    onQueueModeChange: (DownloadMode) -> Unit,
    onQueueResolutionChange: (String) -> Unit,
    onStartQueue: () -> Unit,
    onPauseActive: () -> Unit = {},
    onResumeActive: () -> Unit = {},
    onStopQueue: () -> Unit,
    onRemoveQueueItem: (String) -> Unit,
    onClearQueue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var inputTab by remember { mutableStateOf(0) } // 0 = Playlist, 1 = Batch
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var lastQueueFeedback by remember { mutableStateOf("") }
    val resolutions = listOf("360p", "480p", "720p", "1080p")

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Queue",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Load a public YouTube playlist or paste multiple links to download sequentially.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Source mode switcher
        item {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = inputTab == 0,
                    onClick = { inputTab = 0 },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                    icon = { Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, contentDescription = null, modifier = Modifier.size(18.dp)) },
                ) {
                    Text("Playlist")
                }
                SegmentedButton(
                    selected = inputTab == 1,
                    onClick = { inputTab = 1 },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                    icon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null, modifier = Modifier.size(18.dp)) },
                ) {
                    Text("Batch Links")
                }
            }
        }

        // Output format & quality defaults
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "Queue Format",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterChip(
                            selected = queueMode == DownloadMode.VIDEO,
                            onClick = { onQueueModeChange(DownloadMode.VIDEO) },
                            label = { Text("Video (MP4)") },
                        )
                        FilterChip(
                            selected = queueMode == DownloadMode.AUDIO,
                            onClick = { onQueueModeChange(DownloadMode.AUDIO) },
                            label = { Text("Audio (MP3)") },
                        )
                    }
                    if (queueMode == DownloadMode.VIDEO) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            resolutions.forEach { res ->
                                FilterChip(
                                    selected = queueResolution == res,
                                    onClick = { onQueueResolutionChange(res) },
                                    label = { Text(res) },
                                )
                            }
                        }
                    }
                }
            }
        }

        if (inputTab == 0) {
            // Playlist Loader Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = playlistUrl,
                            onValueChange = onPlaylistUrlChange,
                            label = { Text("YouTube playlist URL") },
                            placeholder = { Text("https://youtube.com/playlist?list=...") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = onLoadPlaylist,
                            enabled = playlistUrl.isNotBlank() && playlistState !is UiState.Loading,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (playlistState is UiState.Loading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Loading Playlist…")
                            } else {
                                Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Load Playlist")
                            }
                        }
                        if (playlistState is UiState.Error) {
                            Text(
                                text = playlistState.error.userMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }

            if (playlistState is UiState.Success) {
                val info = playlistState.data
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = info.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${selectedPlaylistIds.size} of ${info.entries.size} selected",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        TextButton(onClick = onSelectAllPlaylist) { Text("All") }
                        TextButton(onClick = onClearPlaylistSelection) { Text("None") }
                    }
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Button(
                            onClick = {
                                val count = selectedPlaylistIds.size
                                onAddSelectedPlaylistToQueue()
                                lastQueueFeedback = "Added $count video${if (count == 1) "" else "s"} to queue ↓"
                                scope.launch {
                                    delay(80)
                                    val target = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                    listState.animateScrollToItem(target)
                                }
                            },
                            enabled = selectedPlaylistIds.isNotEmpty(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Add ${selectedPlaylistIds.size} Selected to Queue")
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val added = onBookmarkSelectedPlaylist()
                                    lastQueueFeedback = if (added > 0) "Bookmarked $added selected video${if (added == 1) "" else "s"}" else "Already in bookmarks"
                                },
                                enabled = selectedPlaylistIds.isNotEmpty(),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                            ) {
                                Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save Selected", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = {
                                    val added = onBookmarkWholePlaylist()
                                    lastQueueFeedback = if (added > 0) "Bookmarked $added playlist video${if (added == 1) "" else "s"}" else "Already in bookmarks"
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                            ) {
                                Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save All", maxLines = 1)
                            }
                        }
                        if (lastQueueFeedback.isNotBlank()) {
                            Text(
                                text = lastQueueFeedback,
                                style = MaterialTheme.typography.bodySmall,
                                color = SuccessGreen,
                            )
                        }
                    }
                }

                items(info.entries.take(150), key = { it.videoId }) { entry ->
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = entry.videoId in selectedPlaylistIds,
                                onCheckedChange = { onTogglePlaylistEntry(entry.videoId) },
                            )
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        } else {
            // Batch URL Input Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = batchText,
                            onValueChange = onBatchTextChange,
                            label = { Text("YouTube URLs (one per line)") },
                            placeholder = { Text("https://youtu.be/...\nhttps://youtube.com/watch?v=...") },
                            minLines = 4,
                            maxLines = 8,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = {
                                onAddBatchLinksToQueue()
                                lastQueueFeedback = "Added links to queue ↓"
                                scope.launch {
                                    delay(80)
                                    val target = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                    listState.animateScrollToItem(target)
                                }
                            },
                            enabled = batchText.isNotBlank(),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Add Links to Queue")
                        }
                    }
                }
            }
        }

        // Queue Controls & Items
        if (queueItems.isNotEmpty() || queueSummary.isNotBlank()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Download Queue (${queueItems.size})",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (queueSummary.isNotBlank()) {
                            Text(
                                text = queueSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (!isQueueRunning && queueItems.isNotEmpty()) {
                        IconButton(onClick = onClearQueue) {
                            Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear queue")
                        }
                    }
                }
            }

            if (queueItems.isNotEmpty()) {
                item {
                    if (isQueueRunning) {
                        OutlinedButton(
                            onClick = onStopQueue,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Stop Queue")
                        }
                    } else {
                        val pendingCount = queueItems.count { it.status == QueueItemStatus.PENDING }
                        Button(
                            onClick = onStartQueue,
                            enabled = pendingCount > 0,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (pendingCount > 0) "Start Queue ($pendingCount pending)" else "Queue Complete")
                        }
                    }
                }
            }

            items(queueItems, key = { it.id }) { item ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            when (item.status) {
                                QueueItemStatus.DOWNLOADING -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                QueueItemStatus.PAUSED -> Icon(Icons.Rounded.Pause, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                QueueItemStatus.COMPLETED -> Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = SuccessGreen, modifier = Modifier.size(18.dp))
                                QueueItemStatus.FAILED -> Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                                QueueItemStatus.PENDING -> Icon(Icons.Rounded.Download, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val meta = if (item.mode == DownloadMode.AUDIO) "MP3" else "${item.resolution} MP4"
                                val statusText = if (item.detail.isNotBlank()) "$meta • ${item.detail}" else "$meta • ${item.status.name.lowercase().replaceFirstChar { it.uppercase() }}"
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (item.status == QueueItemStatus.DOWNLOADING) {
                                IconButton(
                                    onClick = onPauseActive,
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(Icons.Rounded.Pause, contentDescription = "Pause", modifier = Modifier.size(18.dp))
                                }
                            } else if (item.status == QueueItemStatus.PAUSED) {
                                IconButton(
                                    onClick = onResumeActive,
                                    modifier = Modifier.size(30.dp),
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume", modifier = Modifier.size(18.dp))
                                }
                            } else {
                                IconButton(
                                    onClick = { onRemoveQueueItem(item.id) },
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        if (item.status == QueueItemStatus.DOWNLOADING || item.status == QueueItemStatus.PAUSED) {
                            if (item.progressPercent >= 0) {
                                LinearProgressIndicator(
                                    progress = { item.progressPercent / 100f },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp),
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(8.dp)) }
    }
}
