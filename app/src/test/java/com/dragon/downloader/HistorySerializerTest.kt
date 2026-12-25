package com.dragon.downloader

import com.dragon.downloader.data.HistorySerializer
import com.dragon.downloader.domain.model.HistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySerializerTest {

    @Test
    fun roundTrip_preservesEntries() {
        val sample = listOf(
            HistoryEntry(
                id = "1",
                title = "Sample Video",
                displayName = "Sample Video (720p).mp4",
                qualityLabel = "720p",
                contentUri = "content://media/external/downloads/1",
                mimeType = "video/mp4",
                locationLabel = "Downloads/Dragon",
                timestampMs = 1700000000000L,
            ),
            HistoryEntry(
                id = "2",
                title = "Sample Audio",
                displayName = "Sample Audio (128kbps).mp3",
                qualityLabel = "128kbps",
                contentUri = "content://media/external/audio/media/2",
                mimeType = "audio/mpeg",
                locationLabel = "Music/Dragon",
                timestampMs = 1700000005000L,
            ),
        )

        val encoded = HistorySerializer.encode(sample)
        val decoded = HistorySerializer.decode(encoded)
        assertEquals(sample, decoded)
    }

    @Test
    fun decode_malformedJsonReturnsEmptyList() {
        assertTrue(HistorySerializer.decode("{broken").isEmpty())
        assertTrue(HistorySerializer.decode(null).isEmpty())
        assertTrue(HistorySerializer.decode("").isEmpty())
    }
}
