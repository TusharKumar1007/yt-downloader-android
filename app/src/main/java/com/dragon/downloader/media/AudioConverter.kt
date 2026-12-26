package com.dragon.downloader.media

import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Converts standalone downloaded audio streams to MP3 (192 kbps, libmp3lame)
 * using the maintained LGPL-compatible `ffmpeg-kit-audio` package.
 * Matches desktop Dragon v2.0.0 `_save_audio` behavior.
 */
object AudioConverter {

    @Volatile
    private var activeSessionId: Long? = null

    fun convertToMp3(
        inputFile: File,
        outputFile: File,
        bitrate: String = "192k",
        cancelled: AtomicBoolean,
    ) {
        if (cancelled.get()) throw InterruptedException("Conversion cancelled")
        if (outputFile.exists()) outputFile.delete()

        val cmd = listOf(
            "-y",
            "-threads", "0",
            "-i", inputFile.absolutePath,
            "-vn",
            "-c:a", "libmp3lame",
            "-b:a", bitrate,
            "-compression_level", "7",
            outputFile.absolutePath,
        ).toTypedArray()

        val session = FFmpegKit.executeWithArguments(cmd)
        activeSessionId = session.sessionId
        try {
            if (cancelled.get() || ReturnCode.isCancel(session.returnCode)) {
                if (outputFile.exists()) outputFile.delete()
                throw InterruptedException("Conversion cancelled")
            }
            if (!ReturnCode.isSuccess(session.returnCode)) {
                if (outputFile.exists()) outputFile.delete()
                val tail = session.output?.takeLast(600).orEmpty()
                throw IllegalStateException("MP3 conversion failed (code=${session.returnCode}): $tail")
            }
        } finally {
            activeSessionId = null
        }
    }

    fun cancelActive() {
        activeSessionId?.let { id ->
            runCatching { FFmpegKit.cancel(id) }
        }
    }
}
