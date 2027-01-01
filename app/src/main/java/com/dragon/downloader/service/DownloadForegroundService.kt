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
import kotlinx.coroutines.CancellationException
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
    private val pausedFlag = AtomicBoolean(false)

    @Volatile
    private var activeJobToken: String = ""

    @Volatile
    private var currentParams: ActiveJobParams? = null

    @Volatile
    private var lastProgressPercent: Int = -1

    @Volatile
    private var lastProgressPhase: String = "Downloading…"

    @Volatile
    private var lastProgressDetail: String = ""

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
            ACTION_PAUSE -> {
                DevLogger.i(TAG, "Pause requested.")
                pausedFlag.set(true)
                pythonEngine.pauseActive()
                val params = currentParams ?: DownloadController.pausedJob
                val pct = if (lastProgressPercent >= 0) lastProgressPercent else DownloadController.lastProgressPercent
                DownloadController.pausedJob = params
                DownloadController.update(
                    DownloadStatus.Paused(
                        phase = lastProgressPhase,
                        progressPercent = pct,
                        detail = if (lastProgressDetail.isNotBlank()) "Paused • $lastProgressDetail" else "Paused",
                        title = params?.titleHint.orEmpty(),
                    )
                )
                notificationManager.cancel(NOTIFICATION_ID_PROGRESS)
                if (activeJob == null || activeJob?.isActive != true) {
                    stopForegroundCompat()
                    showPausedNotification(
                        title = params?.titleHint.orEmpty().ifBlank { "Download paused" },
                        progress = pct,
                    )
                    stopSelf()
                }
                return START_NOT_STICKY
            }

            ACTION_CANCEL -> {
                DevLogger.i(TAG, "Cancel requested via notification/UI.")
                cancelledFlag.set(true)
                pausedFlag.set(false)
                activeJobToken = ""
                pythonEngine.cancelActive()
                AudioConverter.cancelActive()
                val params = currentParams ?: DownloadController.pausedJob
                DownloadController.pausedJob = null
                params?.let { MediaStoreExporter.cleanupDir(jobWorkDir(it.jobId)) }
                lastProgressPercent = -1
                lastProgressDetail = ""
                notificationManager.cancel(NOTIFICATION_ID_PROGRESS)
                notificationManager.cancel(NOTIFICATION_ID_PAUSED)
                DownloadController.update(DownloadStatus.Cancelled())
                stopForegroundCompat()
                showResultNotification("Download cancelled", "Partial files were cleaned up.")
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_RESUME -> {
                val intentUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
                val params = DownloadController.pausedJob ?: if (intentUrl.isNotBlank()) {
                    ActiveJobParams(
                        jobId = intent.getStringExtra(EXTRA_JOB_ID) ?: UUID.randomUUID().toString(),
                        url = intentUrl,
                        mode = runCatching {
                            DownloadMode.valueOf(intent.getStringExtra(EXTRA_MODE) ?: DownloadMode.VIDEO.name)
                        }.getOrDefault(DownloadMode.VIDEO),
                        resolution = intent.getStringExtra(EXTRA_RESOLUTION) ?: "720p",
                        itag = intent.getIntExtra(EXTRA_ITAG, 0),
                        titleHint = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
                    )
                } else {
                    null
                }
                if (params == null) {
                    // Always satisfy startForegroundService contract before stopping.
                    startForegroundCompat(
                        buildProgressNotification(
                            title = "Dragon",
                            text = "Nothing to resume",
                            progress = -1,
                            canPause = false,
                        )
                    )
                    notificationManager.cancel(NOTIFICATION_ID_PROGRESS)
                    stopForegroundCompat()
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                val resumePct = DownloadController.lastProgressPercent
                lastProgressPercent = resumePct
                notificationManager.cancel(NOTIFICATION_ID_PAUSED)
                pausedFlag.set(false)
                cancelledFlag.set(false)
                DownloadController.update(
                    DownloadStatus.Running(
                        phase = "Resuming…",
                        progressPercent = resumePct,
                        detail = "Continuing download",
                        title = params.titleHint,
                        canPause = true,
                    )
                )
                startForegroundCompat(
                    buildProgressNotification(
                        title = params.titleHint.ifBlank { "Resuming download…" },
                        text = "Resuming where you left off…",
                        progress = resumePct,
                        canPause = true,
                    )
                )
                runDownloadJob(params)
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

                // Clean up any previous paused job dir when starting a fresh download.
                DownloadController.pausedJob?.let { MediaStoreExporter.cleanupDir(jobWorkDir(it.jobId)) }
                DownloadController.pausedJob = null
                DownloadController.lastProgressPercent = -1
                lastProgressPercent = -1
                lastProgressPhase = "Connecting…"
                lastProgressDetail = ""
                notificationManager.cancel(NOTIFICATION_ID_PAUSED)

                val params = ActiveJobParams(
                    jobId = UUID.randomUUID().toString(),
                    url = url,
                    mode = mode,
                    resolution = resolution,
                    itag = itag,
                    titleHint = titleHint,
                )

                startForegroundCompat(
                    buildProgressNotification(
                        title = titleHint.ifBlank { "Preparing download…" },
                        text = "Connecting to YouTube…",
                        progress = -1,
                        canPause = true,
                    )
                )
                runDownloadJob(params)
            }
        }
        return START_NOT_STICKY
    }

    private fun jobWorkDir(jobId: String): File =
        File(filesDir, "dragon_work/$jobId").apply { mkdirs() }

    private fun runDownloadJob(params: ActiveJobParams) {
        val jobToken = UUID.randomUUID().toString()
        activeJobToken = jobToken
        activeJob?.cancel()
        currentParams = params
        cancelledFlag.set(false)
        pausedFlag.set(false)
        val workDir = jobWorkDir(params.jobId)

        activeJob = serviceScope.launch {
            var keepWorkDir = false
            try {
                DownloadController.update(
                    DownloadStatus.Running(
                        phase = "Resolving stream…",
                        progressPercent = lastProgressPercent.coerceAtLeast(-1),
                        detail = "",
                        title = params.titleHint,
                        canPause = true,
                    )
                )

                var activeTitle = params.titleHint
                val progressListener = DownloadProgressListener { phase, done, total, detail ->
                    if (cancelledFlag.get() || pausedFlag.get()) return@DownloadProgressListener
                    if (phase == "title") {
                        if (detail.isNotBlank()) {
                            activeTitle = detail
                            currentParams = currentParams?.copy(titleHint = detail)
                            if (DownloadController.pausedJob?.jobId == params.jobId) {
                                DownloadController.pausedJob = DownloadController.pausedJob?.copy(titleHint = detail)
                            }
                            DownloadController.update(
                                DownloadStatus.Running(
                                    phase = lastProgressPhase,
                                    progressPercent = lastProgressPercent,
                                    detail = lastProgressDetail,
                                    title = activeTitle,
                                    canPause = true,
                                )
                            )
                        }
                        return@DownloadProgressListener
                    }
                    val pct = if (total > 0) ((done * 100L) / total).toInt().coerceIn(0, 100) else -1
                    val label = when (phase) {
                        "resolving" -> "Connecting…"
                        "downloading_video" -> "Downloading video…"
                        "downloading_audio" -> "Downloading audio…"
                        else -> "Downloading…"
                    }
                    lastProgressPhase = label
                    lastProgressPercent = pct
                    lastProgressDetail = detail
                    DownloadController.update(
                        DownloadStatus.Running(
                            phase = label,
                            progressPercent = pct,
                            detail = detail,
                            title = activeTitle,
                            canPause = true,
                        )
                    )
                    maybeUpdateProgressNotification(
                        title = activeTitle.ifBlank { "Dragon download" },
                        text = "$label $detail".trim(),
                        progress = pct,
                        canPause = true,
                    )
                }

                val rawResult = if (params.mode == DownloadMode.AUDIO) {
                    pythonEngine.downloadAudio(params.url, params.itag, workDir.absolutePath, progressListener)
                } else {
                    pythonEngine.downloadVideo(params.url, params.resolution, workDir.absolutePath, progressListener)
                }

                if (activeJobToken != jobToken) return@launch

                if (pausedFlag.get()) {
                    keepWorkDir = true
                    DownloadController.pausedJob = params
                    DownloadController.update(
                        DownloadStatus.Paused(
                            phase = lastProgressPhase,
                            progressPercent = lastProgressPercent,
                            detail = "Paused",
                            title = activeTitle,
                        )
                    )
                    showPausedNotification(
                        title = activeTitle.ifBlank { "Download paused" },
                        progress = lastProgressPercent,
                    )
                    return@launch
                }

                if (activeJobToken != jobToken) return@launch

                if (cancelledFlag.get()) {
                    DownloadController.update(DownloadStatus.Cancelled())
                    return@launch
                }

                val raw = when (rawResult) {
                    is BridgeResult.Success -> rawResult.data
                    is BridgeResult.Failure -> {
                        if (activeJobToken != jobToken) return@launch
                        when (rawResult.error.errorType) {
                            "PausedError" -> {
                                keepWorkDir = true
                                DownloadController.pausedJob = params
                                DownloadController.update(
                                    DownloadStatus.Paused(
                                        phase = lastProgressPhase,
                                        progressPercent = lastProgressPercent,
                                        detail = "Paused",
                                        title = params.titleHint,
                                    )
                                )
                                showPausedNotification(
                                    title = params.titleHint.ifBlank { "Download paused" },
                                    progress = lastProgressPercent,
                                )
                            }

                            "CancelledError" -> DownloadController.update(DownloadStatus.Cancelled())

                            else -> {
                                DownloadController.update(DownloadStatus.Failed(rawResult.error))
                                showResultNotification("Download failed", rawResult.error.userMessage)
                            }
                        }
                        return@launch
                    }
                }

                // Post-processing phase (mux or MP3 encode) — Pause is disabled here.
                var exportExt = raw.ext
                val finalFile: File = when {
                    raw.mode == "mux" -> {
                        DownloadController.update(
                            DownloadStatus.Running(
                                phase = "Merging video & audio…",
                                progressPercent = -1,
                                detail = "Lossless MP4 mux",
                                title = raw.title,
                                canPause = false,
                            )
                        )
                        updateProgressNotificationNow(raw.title, "Merging video & audio…", -1, canPause = false)
                        val merged = File(workDir, "merged.mp4")
                        Mp4Muxer.mux(
                            videoFile = File(raw.videoPath),
                            audioFile = File(raw.audioPath),
                            outputFile = merged,
                            cancelled = cancelledFlag,
                        )
                        merged
                    }

                    params.mode == DownloadMode.AUDIO -> {
                        DownloadController.update(
                            DownloadStatus.Running(
                                phase = "Converting to MP3 (192 kbps)…",
                                progressPercent = -1,
                                detail = "Encoding audio with LAME",
                                title = raw.title,
                                canPause = false,
                            )
                        )
                        updateProgressNotificationNow(raw.title, "Converting to MP3…", -1, canPause = false)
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
                        detail = if (params.mode == DownloadMode.AUDIO) "Music/Dragon" else "Downloads/Dragon",
                        title = raw.title,
                        canPause = false,
                    )
                )
                updateProgressNotificationNow(raw.title, "Saving to device…", -1, canPause = false)

                val exported = MediaStoreExporter.exportMedia(
                    context = applicationContext,
                    sourceFile = finalFile,
                    baseName = raw.outputName,
                    ext = exportExt,
                    isAudio = params.mode == DownloadMode.AUDIO,
                )

                val completed = CompletedDownload(
                    title = raw.title,
                    displayName = exported.displayName,
                    qualityLabel = raw.resolution,
                    contentUri = exported.contentUri,
                    mimeType = exported.mimeType,
                    locationLabel = exported.locationLabel,
                )
                DownloadController.pausedJob = null
                lastProgressPercent = -1
                lastProgressDetail = ""
                DevLogger.i(TAG, "Saved '${exported.displayName}' to ${exported.locationLabel}")
                DownloadController.update(DownloadStatus.Completed(completed))
                showResultNotification("Saved to ${exported.locationLabel}", exported.displayName)
            } catch (_: InterruptedException) {
                if (activeJobToken != jobToken) return@launch
                if (pausedFlag.get()) {
                    keepWorkDir = true
                    DownloadController.pausedJob = params
                } else {
                    DownloadController.update(DownloadStatus.Cancelled())
                    showResultNotification("Download cancelled", "Partial files were cleaned up.")
                }
            } catch (_: CancellationException) {
                if (activeJobToken != jobToken) return@launch
                if (pausedFlag.get()) {
                    keepWorkDir = true
                    DownloadController.pausedJob = params
                }
                // Expected when pausing/cancelling service; never report as an error.
            } catch (exc: Exception) {
                if (activeJobToken != jobToken) return@launch
                if (pausedFlag.get()) {
                    keepWorkDir = true
                    DownloadController.pausedJob = params
                } else if (cancelledFlag.get()) {
                    DownloadController.update(DownloadStatus.Cancelled())
                } else {
                    DevLogger.e(TAG, "Download/mux/export failed", exc)
                    val friendly = if (exc is SecurityException && !exc.message.isNullOrBlank()) {
                        exc.message!!
                    } else {
                        "Could not finish saving the media file on this device."
                    }
                    val err = AppError(
                        userMessage = friendly,
                        errorType = exc::class.java.simpleName,
                        techDetails = exc.stackTraceToString(),
                    )
                    DownloadController.update(DownloadStatus.Failed(err))
                    showResultNotification("Download failed", err.userMessage)
                }
            } finally {
                if (activeJobToken == jobToken) {
                    if (!keepWorkDir && !pausedFlag.get()) {
                        MediaStoreExporter.cleanupDir(workDir)
                    }
                    notificationManager.cancel(NOTIFICATION_ID_PROGRESS)
                    stopForegroundCompat()
                    stopSelf()
                }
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

    private fun maybeUpdateProgressNotification(title: String, text: String, progress: Int, canPause: Boolean) {
        if (cancelledFlag.get() || pausedFlag.get()) return
        val now = System.currentTimeMillis()
        if (now - lastNotificationMs < 450L) return
        lastNotificationMs = now
        updateProgressNotificationNow(title, text, progress, canPause)
    }

    private fun updateProgressNotificationNow(title: String, text: String, progress: Int, canPause: Boolean) {
        if (cancelledFlag.get() || pausedFlag.get()) return
        notificationManager.notify(
            NOTIFICATION_ID_PROGRESS,
            buildProgressNotification(title, text, progress, canPause),
        )
    }

    private fun buildProgressNotification(
        title: String,
        text: String,
        progress: Int,
        canPause: Boolean,
    ): Notification {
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
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dragon_logo)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .setProgress(100, progress.coerceAtLeast(0), progress < 0)
        if (canPause) {
            val pauseIntent = PendingIntent.getService(
                this,
                3,
                Intent(this, DownloadForegroundService::class.java).setAction(ACTION_PAUSE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            builder.addAction(0, "Pause", pauseIntent)
        }
        builder.addAction(0, "Cancel", cancelIntent)
        return builder.build()
    }

    private fun showPausedNotification(title: String, progress: Int) {
        val openIntent = PendingIntent.getActivity(
            this,
            4,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val resumeIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                this,
                5,
                Intent(this, DownloadForegroundService::class.java).setAction(ACTION_RESUME),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        } else {
            PendingIntent.getService(
                this,
                5,
                Intent(this, DownloadForegroundService::class.java).setAction(ACTION_RESUME),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val cancelIntent = PendingIntent.getService(
            this,
            6,
            Intent(this, DownloadForegroundService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pctText = if (progress >= 0) "Paused at $progress%" else "Paused"
        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_dragon_logo)
            .setContentTitle(title)
            .setContentText(pctText)
            .setOngoing(false)
            .setAutoCancel(false)
            .setContentIntent(openIntent)
            .setProgress(100, progress.coerceAtLeast(0), false)
            .addAction(0, "Resume", resumeIntent)
            .addAction(0, "Cancel", cancelIntent)
            .build()
        notificationManager.notify(NOTIFICATION_ID_PAUSED, notif)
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
        private const val NOTIFICATION_ID_PAUSED = 1003

        const val ACTION_START = "com.dragon.downloader.action.START"
        const val ACTION_PAUSE = "com.dragon.downloader.action.PAUSE"
        const val ACTION_RESUME = "com.dragon.downloader.action.RESUME"
        const val ACTION_CANCEL = "com.dragon.downloader.action.CANCEL"

        const val EXTRA_URL = "extra_url"
        const val EXTRA_JOB_ID = "extra_job_id"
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

        fun pauseDownload(context: Context) {
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_PAUSE
            }
            context.startService(intent)
        }

        fun resumeDownload(context: Context, fallback: ActiveJobParams? = null) {
            val p = DownloadController.pausedJob ?: fallback
            val intent = Intent(context, DownloadForegroundService::class.java).apply {
                action = ACTION_RESUME
                if (p != null) {
                    putExtra(EXTRA_JOB_ID, p.jobId)
                    putExtra(EXTRA_URL, p.url)
                    putExtra(EXTRA_MODE, p.mode.name)
                    putExtra(EXTRA_RESOLUTION, p.resolution)
                    putExtra(EXTRA_ITAG, p.itag)
                    putExtra(EXTRA_TITLE, p.titleHint)
                }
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
