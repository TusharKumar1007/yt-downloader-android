package com.dragon.downloader.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

private object ThumbnailCache {
    // Keep up to ~6 MB of decoded thumbnails in memory.
    private const val MAX_BYTES = 6 * 1024 * 1024
    private val cache = object : LruCache<String, Bitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(url: String): Bitmap? = cache.get(url)
    fun put(url: String, bitmap: Bitmap) {
        cache.put(url, bitmap)
    }
}

private suspend fun fetchThumbnailBitmap(url: String): Bitmap? = withContext(Dispatchers.IO) {
    if (url.isBlank() || (!url.startsWith("http://") && !url.startsWith("https://"))) {
        return@withContext null
    }
    ThumbnailCache.get(url)?.let { return@withContext it }

    var conn: HttpURLConnection? = null
    try {
        conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            instanceFollowRedirects = true
            doInput = true
        }
        conn.connect()
        if (conn.responseCode !in 200..299) return@withContext null
        conn.inputStream.use { stream ->
            val bitmap = BitmapFactory.decodeStream(stream) ?: return@withContext null
            ThumbnailCache.put(url, bitmap)
            bitmap
        }
    } catch (_: Exception) {
        null
    } finally {
        runCatching { conn?.disconnect() }
    }
}

/**
 * Lightweight 16:9 remote thumbnail viewer (zero extra dependencies).
 * Used strictly on the single video/audio Download screen.
 */
@Composable
fun NetworkThumbnail(
    url: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    var imageBitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
    var loaded by remember(url) { mutableStateOf(false) }

    LaunchedEffect(url) {
        val bmp = fetchThumbnailBitmap(url)
        imageBitmap = bmp?.asImageBitmap()
        loaded = true
    }

    if (url.isBlank() || (loaded && imageBitmap == null)) {
        return
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        imageBitmap?.let { bmp ->
            Image(
                bitmap = bmp,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
