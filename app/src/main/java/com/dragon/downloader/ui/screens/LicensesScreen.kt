package com.dragon.downloader.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private data class LicenseNotice(
    val name: String,
    val license: String,
    val note: String,
)

private val NOTICES = listOf(
    LicenseNotice(
        name = "Dragon (Android)",
        license = "MIT License",
        note = "Copyright © Tushar Kumar. Companion Android app to yt-cli-downloader.",
    ),
    LicenseNotice(
        name = "pytubefix",
        license = "MIT License",
        note = "Pure-Python YouTube metadata, playlist, and stream extraction library.",
    ),
    LicenseNotice(
        name = "Chaquopy",
        license = "MIT License",
        note = "Python SDK for Android embedding CPython 3.11 into the app.",
    ),
    LicenseNotice(
        name = "FFmpegKit Audio (dev.ffmpegkit-maintained)",
        license = "LGPL v3.0 / libmp3lame (LGPL v2.1+)",
        note = "Used dynamically as shared libraries (.so) for standalone 192 kbps MP3 encoding.",
    ),
    LicenseNotice(
        name = "AndroidX, Jetpack Compose & Material 3",
        license = "Apache License 2.0",
        note = "Native Android UI toolkit, Navigation Compose, and Lifecycle libraries.",
    ),
    LicenseNotice(
        name = "Kotlin & kotlinx.coroutines",
        license = "Apache License 2.0",
        note = "Programming language runtime and structured concurrency library.",
    ),
    LicenseNotice(
        name = "aiohttp & pure-Python dependencies",
        license = "Apache 2.0 / MIT",
        note = "aiohttp, yarl, multidict, frozenlist, aiosignal, aiohappyeyeballs, propcache, attrs, idna, typing_extensions.",
    ),
)

@Composable
fun LicensesScreen(modifier: Modifier = Modifier) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "Open Source Licenses",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = "Third-party libraries and notices bundled with Dragon.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        items(NOTICES) { item ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = item.license,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = item.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Text(
                text = "Users are responsible for ensuring they have the rights or permission to download any content.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}
