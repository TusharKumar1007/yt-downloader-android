package com.dragon.downloader

import com.dragon.downloader.bridge.PythonPayloadParser
import com.dragon.downloader.domain.model.BridgeResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PythonPayloadParserTest {

    @Test
    fun parsePing_success() {
        val raw = """
            {
              "ok": true,
              "python_version": "3.11.9",
              "platform": "Linux-aarch64",
              "pytubefix_version": "11.5.0",
              "message": "Python runtime is ready."
            }
        """.trimIndent()

        val result = PythonPayloadParser.parsePing(raw)
        assertTrue(result is BridgeResult.Success)
        val data = (result as BridgeResult.Success).data
        assertEquals("3.11.9", data.pythonVersion)
        assertEquals("11.5.0", data.pytubefixVersion)
    }

    @Test
    fun parsePing_error() {
        val raw = """
            {
              "ok": false,
              "error_type": "ModuleNotFoundError",
              "user_message": "Required module missing.",
              "tech_details": "No module named pytubefix"
            }
        """.trimIndent()

        val result = PythonPayloadParser.parsePing(raw)
        assertTrue(result is BridgeResult.Failure)
        val error = (result as BridgeResult.Failure).error
        assertEquals("ModuleNotFoundError", error.errorType)
    }

    @Test
    fun parseMetadata_success() {
        val raw = """
            {
              "ok": true,
              "video_id": "jNQXAC9IVRw",
              "title": "Me at the zoo",
              "author": "jawed",
              "length_seconds": 19,
              "views": 300000000,
              "thumbnail_url": "https://example.com/thumb.jpg",
              "client_used": "default",
              "video_resolutions": ["240p", "144p"],
              "audio_bitrates": ["128kbps", "48kbps"],
              "stream_count": 6,
              "attempts": ["default: ok"]
            }
        """.trimIndent()

        val result = PythonPayloadParser.parseMetadata(raw)
        assertTrue(result is BridgeResult.Success)
        val meta = (result as BridgeResult.Success).data
        assertEquals("jNQXAC9IVRw", meta.videoId)
        assertEquals(listOf("240p", "144p"), meta.videoResolutions)
        assertEquals(listOf("128kbps", "48kbps"), meta.audioBitrates)
    }

    @Test
    fun parseStreamInfo_success() {
        val raw = """
            {
              "ok": true,
              "video_id": "jNQXAC9IVRw",
              "title": "Me at the zoo",
              "author": "jawed",
              "length_seconds": 19,
              "views": 300000000,
              "thumbnail_url": "https://example.com/thumb.jpg",
              "client_used": "default",
              "video_options": [
                {"itag": 18, "resolution": "360p", "fps": 15, "size_bytes": 1200000, "progressive": true, "mime": "video/mp4"}
              ],
              "audio_options": [
                {"itag": 140, "abr": "128kbps", "codec": "mp4a.40.2", "size_bytes": 320000, "ext": "m4a"}
              ]
            }
        """.trimIndent()

        val result = PythonPayloadParser.parseStreamInfo(raw)
        assertTrue(result is BridgeResult.Success)
        val info = (result as BridgeResult.Success).data
        assertEquals(1, info.videoOptions.size)
        assertEquals("360p", info.videoOptions.first().resolution)
        assertEquals(1, info.audioOptions.size)
        assertEquals("128kbps", info.audioOptions.first().abr)
    }

    @Test
    fun parseRawDownload_muxSuccess() {
        val raw = """
            {
              "ok": true,
              "mode": "mux",
              "title": "Sample Video",
              "resolution": "720p",
              "video_path": "/cache/video_track.mp4",
              "audio_path": "/cache/audio_track.m4a",
              "output_name": "Sample Video (720p)",
              "ext": "mp4",
              "client_used": "default"
            }
        """.trimIndent()

        val result = PythonPayloadParser.parseRawDownload(raw)
        assertTrue(result is BridgeResult.Success)
        val output = (result as BridgeResult.Success).data
        assertEquals("mux", output.mode)
        assertEquals("720p", output.resolution)
        assertEquals("/cache/video_track.mp4", output.videoPath)
    }

    @Test
    fun parsePlaylist_success() {
        val raw = """
            {
              "ok": true,
              "playlist_id": "PL123",
              "title": "My Playlist",
              "entries": [
                {"video_id": "abc123def45", "url": "https://www.youtube.com/watch?v=abc123def45", "title": "Track 1"},
                {"video_id": "xyz987uvw65", "url": "https://www.youtube.com/watch?v=xyz987uvw65", "title": "Track 2"}
              ]
            }
        """.trimIndent()

        val result = PythonPayloadParser.parsePlaylist(raw)
        assertTrue(result is BridgeResult.Success)
        val playlist = (result as BridgeResult.Success).data
        assertEquals("My Playlist", playlist.title)
        assertEquals(2, playlist.entries.size)
        assertEquals("Track 1", playlist.entries.first().title)
    }

    @Test
    fun parseMetadata_malformedJsonReturnsFailure() {
        val result = PythonPayloadParser.parseMetadata("{not json")
        assertTrue(result is BridgeResult.Failure)
    }
}
