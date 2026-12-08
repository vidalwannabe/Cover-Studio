package com.vidal.coverstudio.cover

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
import android.os.PowerManager
import com.vidal.coverstudio.R
import com.vidal.coverstudio.ui.main.MainActivity
import java.util.concurrent.atomic.AtomicInteger

/**
 * Foreground service that keeps cover downloads and availability checks alive with CPU + network
 * unrestricted when the user leaves the app or locks the screen.
 */
class CoverDownloadService : Service() {

    private lateinit var nm: NotificationManager
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NotificationManager::class.java)
        ensureChannels(nm)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            CoverDownloadManager.stopBatch()
            CoverDownloadManager.cancel()
            AvailabilityChecker.stop()
            MusicHoardersPicker.cancel()
            if (isWorkActive()) notifyProgress(this, nm)
            else stopCleanly(startId)
            return START_NOT_STICKY
        }

        pendingStarts.updateAndGet { if (it > 0) it - 1 else 0 }
        // Promote immediately to foreground before checking active state so Android never throws FGS timeout
        val ok = try {
            val n = progressNotification(this)
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(ID, n)
            true
        } catch (_: Throwable) {
            false
        }
        if (!ok) {
            foreground = false
            if (pendingStarts.get() == 0) started = false
            runCatching { nm.cancel(ID) }
            stopSelf(startId)
            return START_NOT_STICKY
        }

        foreground = true
        if (wake == null) {
            wake = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ArtworkFetcher:download")
                .apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        }
        if (!isWorkActive() && pendingStarts.get() == 0) stopCleanly(startId)
        return START_NOT_STICKY
    }

    private fun stopCleanly(startId: Int? = null) {
        started = false
        foreground = false
        releaseWake()
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (startId != null) stopSelf(startId) else stopSelf()
    }

    private fun releaseWake() {
        runCatching { wake?.release() }
        wake = null
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        CoverDownloadManager.stopBatch()
        CoverDownloadManager.cancel()
        AvailabilityChecker.stop()
        MusicHoardersPicker.cancel()
        stopCleanly(startId)
    }

    override fun onDestroy() {
        if (isWorkActive()) {
            CoverDownloadManager.stopBatch()
            CoverDownloadManager.cancel()
            AvailabilityChecker.stop()
            MusicHoardersPicker.cancel()
        }
        foreground = false
        if (pendingStarts.get() == 0) started = false
        releaseWake()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.vidal.coverstudio.STOP_DOWNLOAD"
        private const val CHANNEL = "downloads"
        private const val CHANNEL_DONE = "done"
        private const val ID = 1
        private const val ID_DONE = 2

        @Volatile private var started = false
        @Volatile private var foreground = false
        private val pendingStarts = AtomicInteger(0)
        @Volatile private var lastUpdateMs = 0L

        private fun isWorkActive(): Boolean =
            CoverDownloadManager.isBusy() || AvailabilityChecker.state.value.running || MusicHoardersPicker.isWaiting()

        private fun ensureChannels(nm: NotificationManager) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Progress while covers are downloading"
                    setShowBadge(false)
                },
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_DONE, "Finished downloads", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Summary when a cover task finishes"
                },
            )
        }

        private fun openAppIntent(ctx: Context): PendingIntent {
            val launch = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
                ?: Intent(ctx, MainActivity::class.java)
            return PendingIntent.getActivity(ctx, 0, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }

        private fun progressNotification(ctx: Context): Notification {
            val batch = CoverDownloadManager.batchState.value
            val single = CoverDownloadManager.state.value
            val check = AvailabilityChecker.state.value
            val title: String
            val text: String
            val max: Int
            val progress: Int
            val indet: Boolean
            when {
                batch.running -> {
                    title = when {
                        batch.pick != null -> "Waiting for cover pick"
                        batch.mode == BatchCoverMode.ANIMATED -> "Downloading animated artwork"
                        else -> "Downloading static covers"
                    }
                    text = "${batch.done} of ${batch.total}" +
                        batch.currentAlbum.takeIf { it.isNotBlank() }?.let { "  ·  $it" }.orEmpty()
                    max = maxOf(batch.total * 100, 1)
                    progress = (batch.done * 100 + (batch.albumProgress * 100).toInt()).coerceIn(0, max)
                    indet = false
                }
                single.running -> {
                    title = if (single.mode == BatchCoverMode.ANIMATED) "Downloading animated artwork" else "Downloading static cover"
                    text = single.status.ifBlank { "Downloading…" }
                    max = 100
                    progress = (single.progress * 100).toInt().coerceIn(0, 100)
                    indet = single.indeterminate
                }
                check.running -> {
                    title = if (check.stopping) "Stopping check…" else "Checking animated artwork"
                    text = "${check.done} of ${check.total}" +
                        check.currentAlbum.takeIf { it.isNotBlank() }?.let { "  ·  $it" }.orEmpty()
                    max = maxOf(check.total, 1)
                    progress = check.done.coerceIn(0, max)
                    indet = check.done == 0
                }
                MusicHoardersPicker.isWaiting() -> {
                    title = "Waiting for animated cover pick"
                    text = MusicHoardersPicker.waitingAlbumName.orEmpty()
                    max = 1
                    progress = 0
                    indet = true
                }
                else -> {
                    title = "Cover task"
                    text = ""
                    max = 1
                    progress = 0
                    indet = true
                }
            }
            val stopPi = PendingIntent.getService(
                ctx,
                1,
                Intent(ctx, CoverDownloadService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return Notification.Builder(ctx, CHANNEL)
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(title)
                .setContentText(text)
                .setProgress(max, progress, indet)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(openAppIntent(ctx))
                .apply {
                    addAction(Notification.Action.Builder(null, "Stop", stopPi).build())
                    if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
                .build()
        }

        private fun notifyProgress(ctx: Context, nm: NotificationManager) {
            runCatching { nm.notify(ID, progressNotification(ctx)) }
        }

        fun start(ctx: Context) {
            pendingStarts.incrementAndGet()
            try {
                ctx.startForegroundService(Intent(ctx, CoverDownloadService::class.java))
                started = true
            } catch (_: Throwable) {
                pendingStarts.updateAndGet { if (it > 0) it - 1 else 0 }
            }
        }

        fun update(ctx: Context, force: Boolean = false) {
            if (!started || !foreground || !isWorkActive()) return
            val now = System.currentTimeMillis()
            if (!force && now - lastUpdateMs < 500L) return
            lastUpdateMs = now
            val nm = ctx.getSystemService(NotificationManager::class.java)
            ensureChannels(nm)
            notifyProgress(ctx, nm)
        }

        fun finish(ctx: Context, doneTitle: String? = null, doneText: String? = null, hasError: Boolean = false) {
            if (doneTitle != null && doneText != null) {
                runCatching {
                    val nm = ctx.getSystemService(NotificationManager::class.java)
                    ensureChannels(nm)
                    val n = Notification.Builder(ctx, CHANNEL_DONE)
                        .setSmallIcon(if (hasError) R.drawable.ic_error else R.drawable.ic_check)
                        .setContentTitle(doneTitle)
                        .setContentText(doneText)
                        .setAutoCancel(true)
                        .setContentIntent(openAppIntent(ctx))
                        .build()
                    nm.notify(ID_DONE, n)
                }
            }
            if (!started || isWorkActive()) return
            started = false
            if (foreground && pendingStarts.get() == 0) {
                foreground = false
                runCatching { ctx.stopService(Intent(ctx, CoverDownloadService::class.java)) }
            }
        }
    }
}
