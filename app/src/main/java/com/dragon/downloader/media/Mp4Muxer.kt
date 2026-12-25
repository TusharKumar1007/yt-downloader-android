package com.dragon.downloader.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lossless MP4 video + M4A audio stream-copy muxer using Android's built-in `MediaMuxer`.
 * Zero external binary dependencies, zero re-encoding, API 24+.
 */
object Mp4Muxer {

    private const val DEFAULT_BUFFER_SIZE = 2 * 1024 * 1024 // 2 MB

    fun mux(
        videoFile: File,
        audioFile: File,
        outputFile: File,
        cancelled: AtomicBoolean,
    ) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            val videoTrackIdx = findTrack(videoExtractor, "video/")
                ?: error("No video track found in downloaded file.")
            val audioTrackIdx = findTrack(audioExtractor, "audio/")
                ?: error("No audio track found in downloaded file.")

            videoExtractor.selectTrack(videoTrackIdx)
            audioExtractor.selectTrack(audioTrackIdx)

            val videoFormat = videoExtractor.getTrackFormat(videoTrackIdx)
            val audioFormat = audioExtractor.getTrackFormat(audioTrackIdx)
            val videoMime = videoFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val audioMime = audioFormat.getString(MediaFormat.KEY_MIME).orEmpty()

            if (outputFile.exists()) outputFile.delete()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val outVideoTrack = try {
                muxer.addTrack(videoFormat)
            } catch (exc: Exception) {
                throw IllegalStateException("Unsupported video codec for MP4 muxing: $videoMime", exc)
            }
            val outAudioTrack = try {
                muxer.addTrack(audioFormat)
            } catch (exc: Exception) {
                throw IllegalStateException("Unsupported audio codec for MP4 muxing: $audioMime", exc)
            }
            muxer.start()

            val bufferSize = maxOf(
                DEFAULT_BUFFER_SIZE,
                videoFormat.safeMaxInputSize(),
                audioFormat.safeMaxInputSize(),
            )
            val buffer = ByteBuffer.allocate(bufferSize)
            val bufferInfo = MediaCodec.BufferInfo()

            copyTrack(videoExtractor, muxer, outVideoTrack, buffer, bufferInfo, cancelled)
            copyTrack(audioExtractor, muxer, outAudioTrack, buffer, bufferInfo, cancelled)

            muxer.stop()
        } catch (exc: Exception) {
            if (outputFile.exists()) outputFile.delete()
            throw exc
        } finally {
            try {
                videoExtractor.release()
            } catch (_: Exception) {}
            try {
                audioExtractor.release()
            } catch (_: Exception) {}
            try {
                muxer?.release()
            } catch (_: Exception) {}
        }
    }

    private fun findTrack(extractor: MediaExtractor, mimePrefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) return i
        }
        return null
    }

    private fun MediaFormat.safeMaxInputSize(): Int =
        if (containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            runCatching { getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(0)
        } else {
            0
        }

    private fun copyTrack(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        outputTrackIndex: Int,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
        cancelled: AtomicBoolean,
    ) {
        extractor.seekTo(0, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        while (true) {
            if (cancelled.get()) {
                throw InterruptedException("Mux cancelled")
            }
            buffer.clear()
            val sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize < 0) break

            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = extractor.sampleTime
            info.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                MediaCodec.BUFFER_FLAG_KEY_FRAME
            } else {
                0
            }
            muxer.writeSampleData(outputTrackIndex, buffer, info)
            extractor.advance()
        }
    }
}
