package com.dragon.downloader

import com.dragon.downloader.data.BookmarkSerializer
import com.dragon.downloader.domain.model.BookmarkEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BookmarkSerializerTest {

    @Test
    fun roundTrip_preservesBookmarks() {
        val sample = listOf(
            BookmarkEntry(
                id = "b1",
                url = "https://www.youtube.com/watch?v=jNQXAC9IVRw",
                title = "Me at the zoo",
                savedAtMs = 1700000000000L,
            ),
            BookmarkEntry(
                id = "b2",
                url = "https://www.youtube.com/watch?v=abc123def45",
                title = "Second Saved Video",
                savedAtMs = 1700000005000L,
            ),
        )
        val encoded = BookmarkSerializer.encode(sample)
        val decoded = BookmarkSerializer.decode(encoded)
        assertEquals(sample, decoded)
    }

    @Test
    fun mergeUnique_skipsDuplicateUrls() {
        val existing = listOf(
            BookmarkEntry(
                id = "b1",
                url = "https://www.youtube.com/watch?v=jNQXAC9IVRw",
                title = "Me at the zoo",
                savedAtMs = 1L,
            )
        )
        val (updated, addedCount) = BookmarkSerializer.mergeUnique(
            existing = existing,
            incoming = listOf(
                "https://www.youtube.com/watch?v=jNQXAC9IVRw" to "Duplicate Title",
                "https://www.youtube.com/watch?v=xyz987uvw65" to "New Video",
            ),
            nowMs = 2L,
        )
        assertEquals(1, addedCount)
        assertEquals(2, updated.size)
        assertEquals("New Video", updated.first().title)
    }

    @Test
    fun decode_malformedJsonReturnsEmpty() {
        assertTrue(BookmarkSerializer.decode("{bad").isEmpty())
        assertTrue(BookmarkSerializer.decode(null).isEmpty())
    }
}
