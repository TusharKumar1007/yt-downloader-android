package com.dragon.downloader.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.dragon.downloader.domain.model.BookmarkEntry
import com.dragon.downloader.domain.model.DownloadMode
import com.dragon.downloader.domain.model.DownloadStatus
import com.dragon.downloader.ui.theme.SuccessGreen

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BookmarksScreen(
    bookmarks: List<BookmarkEntry>,
    selectedIds: Set<String>,
    downloadMode: DownloadMode,
    downloadResolution: String,
    activeBookmarkId: String?,
    isBatchRunning: Boolean,
    bookmarkSummary: String,
    bookmarkItemStatuses: Map<String, String>,
    downloadStatus: DownloadStatus,
    onToggleSelect: (String) -> Unit,
    onSelectAll: () -> Unit,
    onClearSelection: () -> Unit,
    onModeChange: (DownloadMode) -> Unit,
    onResolutionChange: (String) -> Unit,
    onDownloadSingle: (BookmarkEntry) -> Unit,
    onDownloadSelected: () -> Unit,
    onPauseActive: () -> Unit,
    onResumeActive: () -> Unit,
    onCancelActive: () -> Unit,
    onRemoveBookmark: (String) -> Unit,
    onRemoveSelected: () -> Unit = {},
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var showClearDialog by remember { mutableStateOf(false) }
    var showRemoveSelectedDialog by remember { mutableStateOf(false) }
    val resolutions = listOf("360p", "480p", "720p", "1080p")

    if (showRemoveSelectedDialog) {
        AlertDialog(
            onDismissRequest = { showRemoveSelectedDialog = false },
            title = { Text("Remove ${selectedIds.size} selected bookmark${if (selectedIds.size == 1) "" else "s"}?") },
            text = { Text("This removes the selected items from Bookmarks. Your downloaded files will not be deleted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRemoveSelectedDialog = false
                        onRemoveSelected()
                    }
                ) { Text("Remove") }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveSelectedDialog = false }) { Text("Cancel") }
            },
        )
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            title = { Text("Clear all bookmarks?") },
            text = { Text("This removes all saved links from Bookmarks. Your downloaded files will not be deleted.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearDialog = false
                        onClearAll()
                    }
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { showClearDialog = false }) { Text("Cancel") }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Bookmarks",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = when {
                        bookmarkSummary.isNotBlank() -> bookmarkSummary
                        bookmarks.isEmpty() -> "Save videos or playlists for later"
                        else -> "${bookmarks.size} saved • ${selectedIds.size} selected"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (bookmarks.isNotEmpty() && !isBatchRunning) {
                IconButton(onClick = { showClearDialog = true }) {
                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear all bookmarks")
                }
            }
        }

        if (bookmarks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BookmarkBorder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(48.dp),
                    )
                    Text(
                        text = "No bookmarks yet.",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Tap the bookmark icon on any video or playlist to save it for later.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            // Format & Resolution Controls
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterChip(
                            selected = downloadMode == DownloadMode.VIDEO,
                            onClick = { onModeChange(DownloadMode.VIDEO) },
                            label = { Text("Video (MP4)") },
                        )
                        FilterChip(
                            selected = downloadMode == DownloadMode.AUDIO,
                            onClick = { onModeChange(DownloadMode.AUDIO) },
                            label = { Text("Audio (MP3)") },
                        )
                    }
                    if (downloadMode == DownloadMode.VIDEO) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            resolutions.forEach { res ->
                                FilterChip(
                                    selected = downloadResolution == res,
                                    onClick = { onResolutionChange(res) },
                                    label = { Text(res) },
                                )
                            }
                        }
                    }
                }
            }

            // Selection & Batch Download Bar (two clean rows so buttons never wrap vertically)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onSelectAll, enabled = !isBatchRunning) { Text("All") }
                    TextButton(onClick = onClearSelection, enabled = !isBatchRunning) { Text("None") }
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "${selectedIds.size} selected",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (isBatchRunning) {
                    OutlinedButton(
                        onClick = onCancelActive,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Stop Downloads", maxLines = 1)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = { showRemoveSelectedDialog = true },
                            enabled = selectedIds.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Remove (${selectedIds.size})", maxLines = 1)
                        }
                        Button(
                            onClick = onDownloadSelected,
                            enabled = selectedIds.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Download (${selectedIds.size})", maxLines = 1)
                        }
                    }
                }
            }

            // Bookmarked Items (shows actual title, never raw URL)
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(bookmarks, key = { it.id }) { entry ->
                    val isActive = activeBookmarkId == entry.id
                    val isRunning = isActive && downloadStatus is DownloadStatus.Running
                    val isPaused = isActive && downloadStatus is DownloadStatus.Paused
                    val statusTag = bookmarkItemStatuses[entry.id]

                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = entry.id in selectedIds,
                                    onCheckedChange = { onToggleSelect(entry.id) },
                                    enabled = !isBatchRunning,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val subText = when {
                                        isRunning -> {
                                            val s = downloadStatus as DownloadStatus.Running
                                            buildString {
                                                append(s.phase)
                                                if (s.progressPercent >= 0) append(" • ${s.progressPercent}%")
                                                if (s.detail.isNotBlank()) append(" • ${s.detail}")
                                            }
                                        }
                                        isPaused -> {
                                            val s = downloadStatus as DownloadStatus.Paused
                                            if (s.progressPercent >= 0) "Paused at ${s.progressPercent}%" else "Paused"
                                        }
                                        statusTag != null -> statusTag
                                        else -> null
                                    }
                                    if (subText != null) {
                                        val subColor = when {
                                            statusTag?.startsWith("Saved") == true -> SuccessGreen
                                            statusTag?.startsWith("Failed") == true -> MaterialTheme.colorScheme.primary
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                        Text(
                                            text = subText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = subColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }

                                if (isRunning) {
                                    val s = downloadStatus as DownloadStatus.Running
                                    if (s.canPause) {
                                        IconButton(onClick = onPauseActive, modifier = Modifier.size(34.dp)) {
                                            Icon(Icons.Rounded.Pause, contentDescription = "Pause", modifier = Modifier.size(18.dp))
                                        }
                                    }
                                } else if (isPaused) {
                                    IconButton(onClick = onResumeActive, modifier = Modifier.size(34.dp)) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume", modifier = Modifier.size(18.dp))
                                    }
                                } else {
                                    if (statusTag?.startsWith("Saved") == true) {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = SuccessGreen,
                                            modifier = Modifier
                                                .padding(end = 4.dp)
                                                .size(18.dp),
                                        )
                                    } else if (statusTag?.startsWith("Failed") == true) {
                                        Icon(
                                            imageVector = Icons.Rounded.ErrorOutline,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .padding(end = 4.dp)
                                                .size(18.dp),
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDownloadSingle(entry) },
                                        enabled = !isBatchRunning,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(Icons.Rounded.Download, contentDescription = "Download bookmark", modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(
                                        onClick = { onRemoveBookmark(entry.id) },
                                        enabled = !isBatchRunning,
                                        modifier = Modifier.size(34.dp),
                                    ) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete bookmark", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }

                            if (isRunning || isPaused) {
                                val pct = when (downloadStatus) {
                                    is DownloadStatus.Running -> downloadStatus.progressPercent
                                    is DownloadStatus.Paused -> downloadStatus.progressPercent
                                    else -> -1
                                }
                                if (pct >= 0) {
                                    LinearProgressIndicator(
                                        progress = { pct / 100f },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 6.dp)
                                            .height(6.dp),
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 6.dp)
                                            .height(6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(6.dp)) }
            }
        }
    }
}
