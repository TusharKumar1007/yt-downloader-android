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
              "pytubefix_version": "8.12.0",
              "message": "Python runtime is ready."
            }
        """.trimIndent()

        val result = PythonPayloadParser.parsePing(raw)
        assertTrue(result is BridgeResult.Success)
        val data = (result as BridgeResult.Success).data
        assertEquals("3.11.9", data.pythonVersion)
        assertEquals("8.12.0", data.pytubefixVersion)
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
    fun parseMetadata_malformedJsonReturnsFailure() {
        val result = PythonPayloadParser.parseMetadata("{not json")
        assertTrue(result is BridgeResult.Failure)
    }
}
