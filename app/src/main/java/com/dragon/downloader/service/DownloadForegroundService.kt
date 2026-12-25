package com.dragon.downloader.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.dragon.downloader.MainActivity
import com.dragon.downloader.R
import com.dragon.downloader.bridge.ChaquopyPythonEngine
import com.dragon.downloader.domain.model.AppError
import com.dragon.downloader.domain.model.BridgeResult
import com.dragon.downloader.domain.model.CompletedDownload
import com.dragon.downloader.domain.model.DownloadMode
import com.dragon.downloader.domain.model.DownloadStatus
import com.dragon.downloader.domain.repository.DownloadProgressListener
import com.dragon.downloader.logging.DevLogger
import com.dragon.downloader.media.AudioConverter
import com.dragon.downloader.media.Mp4Muxer
import com.dragon.downloader.storage.MediaStoreExporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

class DownloadForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var pythonEngine: ChaquopyPythonEngine
    private lateinit var notificationManager: NotificationManager

    private var activeJob: Job? = null
    private val cancelledFlag = AtomicBoolean(false)

    @Volatile
    private var lastNotificationMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        pythonEngine = ChaquopyPythonEngine(applicationContext)
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> {
                DevLogger.i(TAG, "Cancel requested via notification/UI.")
                cancelledFlag.set(true)
                pythonEngine.cancelActive()
                AudioConverter.cancelActive()
                DownloadController.update(DownloadStatus.Cancelled())
                stopForegroundCompat()
                showResultNotification("Download cancelled", "Partial files were cleaned up.")
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                val modeName = intent.getStringExtra(EXTRA_MODE) ?: DownloadMode.VIDEO.name
                val mode = runCatching { DownloadMode.valueOf(modeName) }.getOrDefault(DownloadMode.VIDEO)
                val resolution = intent.getStringExtra(EXTRA_RESOLUTION) ?: "720p"
                val itag = intent.getIntExtra(EXTRA_ITAG, 0)
                val titleHint = intent.getStringExtra(EXTRA_TITLE).orEmpty()

                if (url.isBlank()) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }

                startForegroundCompat(
                    buildProgressNotification(
                        title = titleHint.ifBlank { "Preparing download…" },
                        text = "Connecting to YouTube…",
                        progress = -1,
                    )
                )
                runDownloadJob(url, mode, resolution, itag, titleHint)
            }
        }
        return START_NOT_STICKY
    }

    private fun runDownloadJob(
        url: String,
        mode: DownloadMode,
        resolution: String,
        itag: Int,
        titleHint: String,
    ) {
        activeJob?.cancel()
        cancelledFlag.set(false)
        val workDir = File(cacheDir, "dragon_work/${UUID.randomUUID()}").apply { mkdirs() }

        activeJob = serviceScope.launch {
            try {
                DownloadController.update(
                    DownloadStatus.Running(
                        phase = "Resolving stream…",
                        progressPercent = -1,
                        detail = "",
                        title = titleHint,
                    )
                )

                val progressListener = DownloadProgressListener { phase, done, total, detail ->
                    if (cancelledFlag.get()) return@DownloadProgressListener
                    val pct = if (total > 0) ((done * 100L) / total).toInt().coerceIn(0, 100) else -1
                    val label = when (phase) {
                        "resolving" -> "Connecting…"
                        "downloading_video" -> "Downloading video…"
                        "downloading_audio" -> "Downloading audio…"
                        else -> "Downloading…"
                    }
                    DownloadController.update(
                        DownloadStatus.Running(
                            phase = label,
                            progressPercent = pct,
                            detail = detail,
                            title = titleHint,
                        )
                    )
                    maybeUpdateProgressNotification(titleHint.ifBlank { "Dragon download" }, "$label $detail".trim(), pct)
                }

                val rawResult = if (mode == DownloadMode.AUDIO) {
                    pythonEngine.downloadAudio(url, itag, workDir.absolutePath, progressListener)
                } else {
                    pythonEngine.downloadVideo(url, resolution, workDir.absolutePath, progressListener)
                }

                if (cancelledFlag.get()) {
                    DownloadController.update(DownloadStatus.Cancelled())
                    return@launch
                }

                val raw = when (rawResult) {
                    is BridgeResult.Success -> rawResult.data
                    is BridgeResult.Failure -> {
                        if (rawResult.error.errorType == "CancelledError") {
                            DownloadController.update(DownloadStatus.Cancelled())
                        } else {
                            DownloadController.update(DownloadStatus.Failed(rawResult.error))
                            showResultNotification("Download failed", rawResult.error.userMessage)
                        }
                        return@launch
                    }
                }

                // Mux video+audio OR convert standalone audio to MP3 (192 kbps)
                var exportExt = raw.ext
                val finalFile: File = when {
                    raw.mode == "mux" -> {
                        DownloadController.update(
                            DownloadStatus.Running(
                                phase = "Merging video & audio…",
                                progressPercent = -1,
                                detail = "Lossless MP4 mux",
                                title = raw.title,
                            )
                        )
                        updateProgressNotificationNow(raw.title, "Merging video & audio…", -1)
                        val merged = File(workDir, "merged.mp4")
                        Mp4Muxer.mux(
                            videoFile = File(raw.videoPath),
                            audioFile = File(raw.audioPath),
                            outputFile = merged,
                            cancelled = cancelledFlag,
                        )
                        merged
                    }

                    mode == DownloadMode.AUDIO -> {
                        DownloadController.update(
                            DownloadStatus.Running(
                                phase = "Converting to MP3 (192 kbps)…",
                                progressPercent = -1,
                                detail = "Encoding audio with LAME",
                                title = raw.title,
                            )
                        )
                        updateProgressNotificationNow(raw.title, "Converting to MP3…", -1)
                        val mp3File = File(workDir, "output.mp3")
                        AudioConverter.convertToMp3(
                            inputFile = File(raw.audioPath),
                            outputFile = mp3File,
                            bitrate = "192k",
                            cancelled = cancelledFlag,
                        )
                        exportExt = "mp3"
                        mp3File
                    }

                    else -> {
                        val path = if (raw.videoPath.isNotBlank()) raw.videoPath else raw.audioPath
                        File(path)
                    }
                }

                if (cancelledFlag.get()) {
                    DownloadController.update(DownloadStatus.Cancelled())
                    return@launch
                }

                DownloadController.update(
                    DownloadStatus.Running(
                        phase = "Saving to device…",
                        progressPercent = -1,
                        detail = if (mode == DownloadMode.AUDIO) "Music/Dragon" else "Downloads/Dragon",
                        title = raw.title,
                    )
                )
                updateProgressNotificationNow(raw.title, "Saving to device…", -1)

                val exported = MediaStoreExporter.exportMedia(
                    context = applicationContext,
                    sourceFile = finalFile,
                    baseName = raw.outputName,
                    ext = exportExt,
                    isAudio = mode == DownloadMode.AUDIO,
                )

                val completed = CompletedDownload(
                    title = raw.title,
                    displayName = exported.displayName,
                    qualityLabel = raw.resolution,
                    contentUri = exported.contentUri,
                    mimeType = exported.mimeType,
                    locationLabel = exported.locationLabel,
                )
                DevLogger.i(TAG, "Saved '${exported.displayName}' to ${exported.locationLabel}")
                DownloadController.update(DownloadStatus.Completed(completed))
                showResultNotification("Saved to ${exported.locationLabel}", exported.displayName)
            } catch (_: InterruptedException) {
                DownloadController.update(DownloadStatus.Cancelled())
                showResultNotification("Download cancelled", "Partial files were cleaned up.")
            } catch (exc: Exception) {
                DevLogger.e(TAG, "Download/mux/export failed", exc)
                val err = AppError(
                    userMessage = "Could not finish saving the media file on this device.",
                    errorType = exc::class.java.simpleName,
                    techDetails = exc.stackTraceToString(),
                )
                DownloadController.update(DownloadStatus.Failed(err))
                showResultNotification("Download failed", err.userMessage)
            } finally {
                MediaStoreExporter.cleanupDir(workDir)
                stopForegroundCompat()
                stopSelf()
            }
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID_PROGRESS,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID_PROGRESS, notification)
        }
    }

    private fun stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun maybeUpdateProgressNotification(title: String, text: String, progress: Int) {
        val now = System.currentTimeMillis()
        if (now - lastNotificationMs < 450L) return
        lastNotificationMs = now
        updateProgressNotificationNow(title, text, progress)
    }

    private fun updateProgressNotificationNow(title: String, text: String, progress: Int) {
        notificationManager.notify(
            NOTIFICATION_ID_PROGRESS,
            buildProgressNotification(title, text, progress),
        )
    }

    private fun buildProgressNotification(title: String, text: String, progress: Int): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val cancelIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, DownloadForegroundService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dragon_logo)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .setProgress(100, progress.coerceAtLeast(0), progress < 0)
            .addAction(0, "Cancel", cancelIntent)
            .build()
    }

    private fun showResultNotification(title: String, text: String) {
        val openIntent = PendingIntent.getActivity(
            this,
            2,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dragon_logo)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openIntent)
            .build()
        notificationManager.notify(NOTIFICATION_ID_RESULT, notif)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Dragon Downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shows progress and completion status for active downloads."
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "DragonDownloadService"
        private const val CHANNEL_ID = "dragon_downloads"
        private const val NOTIFICATION_ID_PROGRESS = 1001
        private const val NOTIFICATION_ID_RESULT = 1002

        const val ACTION_START = "com.dragon.downloader.action.START"
        const val ACTION_CANCEL = "com.dragon.downloader.action.CANCEL"

        const val EXTRA_URL = "extra_url"
        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_RESOLUTION = "extra_resolution"
        const val EXTRA_ITAG = "extra_itag"
        const val EXTRA_TITLE = "extra_title"

        fun startDownload(
            context: Context,
            url: String,
            mode: DownloadMode,
            resolution: String,
            itag: Int,
            titleHint: String,
        ) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_MODE, mode.name)
                putExtra(EXTRA_RESOLUTION, resolution)
                putExtra(EXTRA_ITAG, itag)
                putExtra(EXTRA_TITLE, titleHint)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancelDownload(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_CANCEL
            }
            context.startService(intent)
        }
    }
}
