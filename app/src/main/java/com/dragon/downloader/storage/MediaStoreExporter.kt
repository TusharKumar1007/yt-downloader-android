package com.dragon.downloader.storage

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File

data class ExportResult(
    val contentUri: String,
    val displayName: String,
    val locationLabel: String,
    val mimeType: String,
)

/**
 * Exports completed media files into public Android collections:
 * - Video (.mp4) -> `Downloads/Dragon/`
 * - Audio (.m4a) -> `Music/Dragon/`
 * Uses Scoped Storage (`MediaStore`) on Android 10+ with legacy fallback on API 24–28.
 */
object MediaStoreExporter {

    private const val APP_FOLDER = "Dragon"

    fun exportMedia(
        context: Context,
        sourceFile: File,
        baseName: String,
        ext: String,
        isAudio: Boolean,
    ): ExportResult {
        val safeBase = sanitizeDisplayName(baseName)
        val cleanExt = ext.lowercase().trimStart('.')
        val uniqueName = "$safeBase.$cleanExt"
        val mimeType = when (cleanExt) {
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            else -> if (isAudio) "audio/mpeg" else "video/mp4"
        }
        val folderName = if (isAudio) "Music/$APP_FOLDER" else "Downloads/$APP_FOLDER"

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportScopedStorage(context, sourceFile, uniqueName, mimeType, isAudio, folderName)
        } else {
            exportLegacy(context, sourceFile, uniqueName, mimeType, isAudio, folderName)
        }
    }

    private fun exportScopedStorage(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        isAudio: Boolean,
        folderLabel: String,
    ): ExportResult {
        val resolver = context.contentResolver
        val collection = if (isAudio) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val relativePath = if (isAudio) {
            "${Environment.DIRECTORY_MUSIC}/$APP_FOLDER"
        } else {
            "${Environment.DIRECTORY_DOWNLOADS}/$APP_FOLDER"
        }

        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }

        val uri = resolver.insert(collection, values)
            ?: error("Could not create MediaStore entry for $displayName")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(out, bufferSize = 128 * 1024)
                }
            } ?: error("Could not open output stream for $displayName")

            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (exc: Exception) {
            resolver.delete(uri, null, null)
            throw exc
        }

        return ExportResult(
            contentUri = uri.toString(),
            displayName = displayName,
            locationLabel = folderLabel,
            mimeType = mimeType,
        )
    }

    @Suppress("DEPRECATION")
    private fun exportLegacy(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        isAudio: Boolean,
        folderLabel: String,
    ): ExportResult {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            throw SecurityException(
                "Storage permission is required on Android 9 and earlier. Please allow Storage permission in App Settings and try again."
            )
        }
        val rootDir = if (isAudio) {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
        } else {
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        }
        val targetDir = File(rootDir, APP_FOLDER)
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            throw SecurityException(
                "Could not create $folderLabel folder. Please allow Storage permission in App Settings and try again."
            )
        }
        val target = resolveUniqueFile(targetDir, displayName)
        sourceFile.copyTo(target, overwrite = false)
        MediaScannerConnection.scanFile(
            context,
            arrayOf(target.absolutePath),
            arrayOf(mimeType),
            null,
        )
        val contentUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            target,
        )
        return ExportResult(
            contentUri = contentUri.toString(),
            displayName = target.name,
            locationLabel = folderLabel,
            mimeType = mimeType,
        )
    }

    private fun resolveUniqueFile(dir: File, name: String): File {
        val candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var counter = 1
        while (true) {
            val next = File(dir, "$stem ($counter)$ext")
            if (!next.exists()) return next
            counter++
        }
    }

    private fun sanitizeDisplayName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|]"), "").trim()
        return cleaned.ifBlank { "dragon_media" }.take(120)
    }

    fun cleanupDir(dir: File) {
        runCatching {
            if (dir.exists()) dir.deleteRecursively()
        }
    }
}
