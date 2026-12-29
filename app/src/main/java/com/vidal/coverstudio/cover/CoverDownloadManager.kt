package com.vidal.coverstudio.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.net.AnimatedQualityPref
import com.vidal.coverstudio.net.AnimatedVariant
import com.vidal.coverstudio.net.ArtworkM8tecApi
import com.vidal.coverstudio.net.Net
import com.vidal.coverstudio.net.PickedAnimatedCover
import com.vidal.coverstudio.net.StaticCoverApi
import com.vidal.coverstudio.net.StaticCoverCandidate
import com.vidal.coverstudio.net.StaticFormat
import com.vidal.coverstudio.net.StaticQuality
import com.vidal.coverstudio.net.StaticSource
import com.vidal.coverstudio.scan.CoverFiles
import com.vidal.coverstudio.scan.CoverMeta
import com.vidal.coverstudio.scan.CoverMetadata
import com.vidal.coverstudio.scan.PathDocMapper
import com.vidal.coverstudio.util.AppPrefs
import com.vidal.coverstudio.util.CrashLog
import com.vidal.coverstudio.util.SafeWrite
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class CoverTaskState(
    val running: Boolean = false,
    val albumKey: String? = null,
    val mode: BatchCoverMode = BatchCoverMode.ANIMATED,
    val progress: Float = 0f,
    val indeterminate: Boolean = false,
    val status: String = "",
    val error: String? = null,
    /** Set when a single download ends (saved or failed, not cancelled): drives the card's report. */
    val report: List<ReportEntry>? = null,
    val runId: Long = 0L,
)

enum class BatchCoverMode { ANIMATED, STATIC }

enum class ReportKind { ANIMATED, STATIC, NOT_FOUND, SKIPPED, ERROR }

/**
 * A static batch with pick-on-the-go waits on this album until the user picks or skips. The pick is
 * saved with the [quality] and [format] the album was queued with.
 */
data class BatchPick(
    val album: AlbumItem,
    val candidates: List<StaticCoverCandidate>,
    val quality: StaticQuality,
    val format: StaticFormat,
)

/** One album in a download report; [fileUri] opens the saved cover in another app. */
data class ReportEntry(
    val album: AlbumItem,
    val kind: ReportKind,
    val fileName: String? = null,
    val fileUri: Uri? = null,
    val note: String? = null,
) {
    val mime: String? get() = CoverFiles.mimeOrNull(fileName)
}

data class BatchTaskState(
    val running: Boolean = false,
    val finished: Boolean = false,
    val mode: BatchCoverMode = BatchCoverMode.ANIMATED,
    val done: Int = 0,
    val total: Int = 0,
    val currentAlbum: String = "",
    val cancelled: Boolean = false,
    /** Progress of the album being processed (0..1), so the overall bar moves inside each album. */
    val albumProgress: Float = 0f,
    val entries: List<ReportEntry> = emptyList(),
    /** Non-null while the batch waits for the user to pick this album's cover. */
    val pick: BatchPick? = null,
    val runId: Long = 0L,
) {
    /** Progress of the whole queue, 0..1. */
    val fraction: Float get() = if (total == 0) 0f else ((done + albumProgress) / total).coerceIn(0f, 1f)

    /** Nothing downloaded yet, so there's no progress to show. */
    val starting: Boolean get() = done == 0 && albumProgress <= 0.01f
}

/** One album waiting in, or going through, the download queue. */
data class QueuedAlbum(val id: Long, val album: AlbumItem, val mode: BatchCoverMode)

/**
 * Everything downloaded since the app opened, for the Downloads screen: finished albums in
 * [history] (oldest first), the album going through the queue in [current] and the rest in [queue].
 */
data class DownloadSession(
    val history: List<ReportEntry> = emptyList(),
    val current: QueuedAlbum? = null,
    val queue: List<QueuedAlbum> = emptyList(),
)

/**
 * Coordinates single-album and batch cover downloads, atomic replacement in SAF album folders, and MediaStore indexing.
 */
object CoverDownloadManager {
    private val _state = MutableStateFlow(CoverTaskState())
    val state: StateFlow<CoverTaskState> = _state.asStateFlow()

    private val _batchState = MutableStateFlow(BatchTaskState())
    val batchState: StateFlow<BatchTaskState> = _batchState.asStateFlow()

    private val _session = MutableStateFlow(DownloadSession())
    val session: StateFlow<DownloadSession> = _session.asStateFlow()

    /**
     * An album in the queue and how it's processed: [step] saves its cover and returns the album's
     * report entry, or null when the user stopped the batch halfway (the album isn't counted as done).
     */
    private class PendingAlbum(
        val item: QueuedAlbum,
        val step: (app: Context, album: AlbumItem, flag: AtomicBoolean) -> ReportEntry?,
    )

    // Guarded by startLock
    private val pending = ArrayDeque<PendingAlbum>()
    private var currentPending: PendingAlbum? = null
    private var runnerActive = false
    private val queueSeq = AtomicLong(0L)

    private fun publishQueueLocked() {
        _session.update { it.copy(current = currentPending?.item, queue = pending.map { p -> p.item }) }
    }

    internal val startLock = Any()
    fun isBusy(): Boolean = _state.value.running || _batchState.value.running

    private val tmpSeq = AtomicLong(0L)
    private val runSeq = AtomicLong(0L)

    @Volatile private var cancelFlag = AtomicBoolean(false)
    @Volatile private var batchCancelFlag = AtomicBoolean(false)

    /** Answer for the album the batch is waiting on; completed with null to skip it. */
    @Volatile private var pendingPick: CompletableFuture<StaticCoverCandidate?>? = null

    fun cancel() {
        cancelFlag.set(true)
    }

    /** Stops the album going through the queue and drops the albums still waiting. */
    fun stopBatch() {
        synchronized(startLock) {
            batchCancelFlag.set(true)
            pending.clear()
            publishQueueLocked()
            _batchState.update { if (it.running) it.copy(total = it.done + if (currentPending != null) 1 else 0) else it }
        }
        pendingPick?.complete(null)
    }

    /** Saves [candidate] for the album the batch is waiting on. */
    fun pickBatchCover(candidate: StaticCoverCandidate) {
        pendingPick?.complete(candidate)
    }

    /** Leaves the album the batch is waiting on without a cover and moves to the next one. */
    fun skipBatchCover() {
        pendingPick?.complete(null)
    }

    fun dismissBatchReport() {
        if (!_batchState.value.running) {
            _batchState.value = BatchTaskState()
        }
    }

    fun clearOutcome() {
        _state.update { cur ->
            if (!cur.running) cur.copy(error = null, status = "", report = null) else cur
        }
    }

    private fun animCoverFileName(ctx: Context) = "${AppPrefs.animName(AppPrefs.of(ctx))}.mp4"

    private fun staticCoverFileName(ctx: Context, format: StaticFormat) =
        "${AppPrefs.staticName(AppPrefs.of(ctx))}.${format.ext}"

    fun downloadAnimated(
        ctx: Context,
        album: AlbumItem,
        variant: AnimatedVariant,
        covers: CoverLoader,
        onCompleted: () -> Unit,
    ) {
        val fileName = animCoverFileName(ctx)
        runSingleDownload(
            ctx = ctx,
            album = album,
            mode = BatchCoverMode.ANIMATED,
            fileName = fileName,
            startStatus = { verb -> "$verb ${variant.qualityLabel} ${variant.codecLabel} MP4…" },
            onCompleted = onCompleted,
        ) { app, isCancelled, onStep ->
            saveVariant(app, album, variant, fileName, covers, isCancelled, onStep)
        }
    }

    fun downloadAnimatedFromUrl(
        ctx: Context,
        album: AlbumItem,
        pick: PickedAnimatedCover,
        covers: CoverLoader,
        onCompleted: () -> Unit,
    ) {
        val fileName = animCoverFileName(ctx)
        val what = listOfNotNull(pick.dimensionsLabel, "MP4").joinToString(" ")
        runSingleDownload(
            ctx = ctx,
            album = album,
            mode = BatchCoverMode.ANIMATED,
            fileName = fileName,
            startStatus = { verb -> "$verb $what…" },
            onCompleted = onCompleted,
        ) { app, isCancelled, onStep ->
            saveAnimated(app, album, fileName, what, CoverMeta(pick.width, pick.height), covers, isCancelled, onStep) { dest, onProgress ->
                Net.downloadToFile(pick.url, dest, label = "Animated Artwork MP4", onProgress = onProgress, isCancelled = isCancelled)
            }.also { AnimatedAvailability.markAvailable(album) }
        }
    }

    fun downloadStatic(
        ctx: Context,
        album: AlbumItem,
        candidate: StaticCoverCandidate,
        quality: StaticQuality,
        format: StaticFormat,
        covers: CoverLoader,
        onCompleted: () -> Unit,
    ) {
        val fileName = staticCoverFileName(ctx, format)
        runSingleDownload(
            ctx = ctx,
            album = album,
            mode = BatchCoverMode.STATIC,
            fileName = fileName,
            startStatus = { verb -> "$verb $fileName from ${candidate.source.label}…" },
            onCompleted = onCompleted,
        ) { app, isCancelled, onStep ->
            saveStatic(app, album, candidate, quality, format, fileName, covers, isCancelled, onStep)
        }
    }

    /**
     * Shared run of a single-album download: takes the start lock, shows the starting state with
     * [startStatus] (given "Downloading" or "Replacing"), keeps the foreground service up, runs
     * [save] on its own thread and leaves the saved or failed state for the card's report.
     */
    private fun runSingleDownload(
        ctx: Context,
        album: AlbumItem,
        mode: BatchCoverMode,
        fileName: String,
        startStatus: (verb: String) -> String,
        onCompleted: () -> Unit,
        save: (app: Context, isCancelled: () -> Boolean, onStep: (Float, Boolean, String) -> Unit) -> Uri?,
    ) {
        val flag = AtomicBoolean(false)
        val app = ctx.applicationContext
        val runId: Long
        synchronized(startLock) {
            if (isBusy() || AvailabilityChecker.state.value.running) return
            cancelFlag = flag
            runId = runSeq.incrementAndGet()
            val verb = if (fileName.lowercase() in album.existingFileNames) "Replacing" else "Downloading"
            _state.value = CoverTaskState(
                running = true,
                albumKey = album.key,
                mode = mode,
                indeterminate = true,
                status = startStatus(verb),
                runId = runId,
            )
        }
        CoverDownloadService.start(app)
        Thread {
            if (mode == BatchCoverMode.ANIMATED) cleanupStaleTemps(app)
            try {
                val uri = save(
                    app,
                    flag::get,
                    { p, indet, msg ->
                        _state.update { it.copy(progress = p, indeterminate = indet, status = msg) }
                        CoverDownloadService.update(app)
                    },
                )
                _state.value = CoverTaskState(
                    running = false,
                    albumKey = album.key,
                    mode = mode,
                    progress = 1f,
                    report = listOf(savedEntry(album, mode, fileName, uri)),
                    runId = runId,
                )
                onCompleted()
            } catch (e: Throwable) {
                _state.value = failedState(app, album, mode, flag.get(), e, runId)
            } finally {
                CoverDownloadService.finish(app)
            }
        }.start()
    }

    private fun savedEntry(album: AlbumItem, mode: BatchCoverMode, fileName: String, uri: Uri?) = ReportEntry(
        album = album,
        kind = if (mode == BatchCoverMode.ANIMATED) ReportKind.ANIMATED else ReportKind.STATIC,
        fileName = fileName,
        fileUri = uri,
    )

    /** Notes [e] in the crash log and turns it into the album's report entry. */
    private fun errorEntry(app: Context, album: AlbumItem, e: Throwable): ReportEntry {
        CrashLog.note(app, e)
        return ReportEntry(album, ReportKind.ERROR, note = e.message ?: "Download failed")
    }

    private fun failedState(
        app: Context,
        album: AlbumItem,
        mode: BatchCoverMode,
        cancelled: Boolean,
        e: Throwable,
        runId: Long,
    ): CoverTaskState {
        val entry = if (cancelled) null else errorEntry(app, album, e)
        return CoverTaskState(
            albumKey = album.key,
            mode = mode,
            error = entry?.note ?: "Cancelled",
            report = entry?.let(::listOf),
            runId = runId,
        )
    }

    fun startBatchAnimated(
        ctx: Context,
        albums: List<AlbumItem>,
        qualityPref: AnimatedQualityPref,
        preferTall: Boolean,
        fallbackUp: Boolean,
        covers: CoverLoader,
        onAlbumUpdated: () -> Unit,
    ) {
        // Same request pace as the availability check, so long batches don't hit the rate limit
        val pace = Net.pacer(ArtworkM8tecApi.REQUEST_INTERVAL_MS)
        enqueue(ctx, albums, BatchCoverMode.ANIMATED) { app, album, flag ->
            // Albums already known to have no animated artwork aren't searched again
            val lookup = if (AnimatedAvailability.isMissing(album)) {
                ArtworkM8tecApi.Lookup.NotFound
            } else {
                ArtworkM8tecApi.lookup(album.artistName, album.albumName, isCancelled = flag::get, pace = pace)
            }
            if (flag.get()) return@enqueue null
            when (lookup) {
                ArtworkM8tecApi.Lookup.Failed ->
                    ReportEntry(album, ReportKind.ERROR, note = "Couldn't reach artwork.m8tec.top")
                ArtworkM8tecApi.Lookup.NotFound -> {
                    AnimatedAvailability.markMissing(album)
                    ReportEntry(album, ReportKind.NOT_FOUND, note = "No animated artwork on artwork.m8tec.top")
                }
                is ArtworkM8tecApi.Lookup.Found -> {
                    AnimatedAvailability.markAvailable(album)
                    val tall = lookup.result.aspectFor(preferTall)
                    val variant = AnimatedQualityPref.pickVariant(lookup.result.variantsFor(tall), qualityPref, tall, fallbackUp)
                        ?: return@enqueue ReportEntry(album, ReportKind.NOT_FOUND, note = "No animated artwork on artwork.m8tec.top")
                    val fileName = animCoverFileName(app)
                    val uri = saveVariant(app, album, variant, fileName, covers, flag::get, batchOnStep(app))
                    onAlbumUpdated()
                    savedEntry(album, BatchCoverMode.ANIMATED, fileName, uri)
                }
            }
        }
    }

    /** With [pickOnGo] the queue stops on each album so the user chooses among every cover found. */
    fun startBatchStatic(
        ctx: Context,
        albums: List<AlbumItem>,
        enabledSources: Set<StaticSource>,
        quality: StaticQuality,
        format: StaticFormat,
        covers: CoverLoader,
        onAlbumUpdated: () -> Unit,
        pickOnGo: Boolean,
        caaReleases: Boolean,
    ) {
        enqueue(ctx, albums, BatchCoverMode.STATIC) { app, album, flag ->
            val (candidates, hadError) = if (pickOnGo) {
                StaticCoverApi.searchAllCandidates(album.artistName, album.albumName, enabledSources, flag::get, caaReleases)
            } else {
                StaticCoverApi.searchBest(album.artistName, album.albumName, enabledSources, flag::get)
            }
            if (flag.get()) return@enqueue null
            if (candidates.isEmpty()) {
                return@enqueue if (hadError) {
                    ReportEntry(album, ReportKind.ERROR, note = "Couldn't reach static cover sources")
                } else {
                    ReportEntry(album, ReportKind.NOT_FOUND, note = "No static cover found")
                }
            }
            val cand = if (pickOnGo) waitForPick(app, BatchPick(album, candidates, quality, format), flag) else candidates.first()
            if (flag.get()) return@enqueue null
            if (cand == null) return@enqueue ReportEntry(album, ReportKind.SKIPPED, note = "Skipped")
            val fileName = staticCoverFileName(app, format)
            val uri = saveStatic(app, album, cand, quality, format, fileName, covers, flag::get, batchOnStep(app))
            onAlbumUpdated()
            savedEntry(album, BatchCoverMode.STATIC, fileName, uri)
        }
    }

    /** Progress callback for the album a batch is saving: moves the bar inside that album. */
    private fun batchOnStep(app: Context): (Float, Boolean, String) -> Unit = { p, _, _ ->
        _batchState.update { it.copy(albumProgress = p.coerceIn(0f, 1f)) }
        CoverDownloadService.update(app)
    }

    /**
     * Adds [albums] to the download queue, each processed by [step]. Albums already waiting or going
     * through the queue in the same [mode] aren't added twice. With no queue running, a new run
     * starts: it keeps the foreground service up and, on its own thread, takes albums until the queue
     * empties or the user stops it. Each finished album joins the session history; an error thrown by
     * [step] becomes its report entry. When the run ends, the state shows the totals and the
     * notification a summary.
     */
    private fun enqueue(
        ctx: Context,
        albums: List<AlbumItem>,
        mode: BatchCoverMode,
        step: (app: Context, album: AlbumItem, flag: AtomicBoolean) -> ReportEntry?,
    ) {
        val flag: AtomicBoolean
        synchronized(startLock) {
            if (_state.value.running || AvailabilityChecker.state.value.running) return
            val busy = buildSet {
                currentPending?.let { add(it.item.album.key to it.item.mode) }
                for (p in pending) add(p.item.album.key to p.item.mode)
            }
            val added = albums
                .filter { (it.key to mode) !in busy }
                .distinctBy { it.key }
                .map { PendingAlbum(QueuedAlbum(queueSeq.incrementAndGet(), it, mode), step) }
            if (added.isEmpty()) return
            pending.addAll(added)
            if (runnerActive) {
                _batchState.update { it.copy(total = it.total + added.size) }
                publishQueueLocked()
                return
            }
            runnerActive = true
            flag = AtomicBoolean(false)
            batchCancelFlag = flag
            _batchState.value = BatchTaskState(
                running = true,
                mode = mode,
                total = added.size,
                currentAlbum = added.first().item.album.albumName,
                runId = runSeq.incrementAndGet(),
            )
            publishQueueLocked()
        }
        val app = ctx.applicationContext
        CoverDownloadService.start(app)
        Thread { runQueue(app, flag) }.start()
    }

    private fun runQueue(app: Context, flag: AtomicBoolean) {
        val entries = ArrayList<ReportEntry>()
        val modes = LinkedHashSet<BatchCoverMode>()
        while (true) {
            val next = synchronized(startLock) {
                currentPending = if (flag.get()) null else pending.removeFirstOrNull()
                if (currentPending == null) finishQueueLocked(app, entries, modes, flag.get()) else publishQueueLocked()
                currentPending
            } ?: break
            val album = next.item.album
            val mode = next.item.mode
            if (modes.add(mode) && mode == BatchCoverMode.ANIMATED) cleanupStaleTemps(app)
            _batchState.update { it.copy(mode = mode, albumProgress = 0f, currentAlbum = album.albumName) }
            CoverDownloadService.update(app, force = true)
            val entry = try {
                next.step(app, album, flag)
            } catch (e: Throwable) {
                if (flag.get()) null else errorEntry(app, album, e)
            }
            // Null: stopped mid-album. It isn't counted, and the next turn of the loop ends the run
            if (entry == null) {
                flag.set(true)
                continue
            }
            entries += entry
            _session.update { it.copy(history = it.history + entry) }
            _batchState.update { it.copy(done = entries.size, albumProgress = 0f, entries = entries.toList()) }
        }
        AnimatedAvailability.flush()
        StaticPrefetch.clear()
    }

    /** Ends the run once the queue is empty or stopped; holds startLock so a new run can't overlap. */
    private fun finishQueueLocked(app: Context, entries: List<ReportEntry>, modes: Set<BatchCoverMode>, cancelled: Boolean) {
        pending.clear()
        runnerActive = false
        publishQueueLocked()
        _batchState.update {
            it.copy(
                running = false,
                finished = true,
                total = maxOf(it.total, it.done),
                currentAlbum = "",
                cancelled = cancelled,
                albumProgress = 0f,
                pick = null,
            )
        }
        val counts = entries.groupingBy { it.kind }.eachCount()
        fun count(vararg kinds: ReportKind) = kinds.sumOf { counts[it] ?: 0 }
        val failed = count(ReportKind.ERROR)
        val summary = listOf(
            count(ReportKind.ANIMATED, ReportKind.STATIC) to "saved",
            count(ReportKind.SKIPPED) to "skipped",
            count(ReportKind.NOT_FOUND) to "not found",
            failed to "failed",
        ).filterIndexed { i, (n, _) -> i == 0 || n > 0 }
        val what = when (modes.singleOrNull()) {
            BatchCoverMode.ANIMATED -> "Animated artwork"
            BatchCoverMode.STATIC -> "Static covers"
            null -> "Downloads"
        }
        CoverDownloadService.finish(
            app,
            doneTitle = if (cancelled) "$what stopped" else "$what finished",
            doneText = summary.joinToString("  ·  ") { (n, label) -> "$n $label" },
            hasError = failed > 0,
        )
    }

    /**
     * Shows [pick] on the floating card and blocks this batch thread until the user picks a cover
     * (returned), skips (null) or stops the batch (null, with [flag] set).
     */
    private fun waitForPick(app: Context, pick: BatchPick, flag: AtomicBoolean): StaticCoverCandidate? {
        StaticPrefetch.clear()
        val answer = CompletableFuture<StaticCoverCandidate?>()
        pendingPick = answer
        _batchState.update { it.copy(pick = pick) }
        CoverDownloadService.update(app, force = true)
        try {
            while (!flag.get()) {
                try {
                    return answer.get(250, TimeUnit.MILLISECONDS)
                } catch (_: TimeoutException) {
                }
            }
            return null
        } finally {
            pendingPick = null
            _batchState.update { it.copy(pick = null) }
            CoverDownloadService.update(app, force = true)
        }
    }

    private fun saveVariant(
        app: Context,
        album: AlbumItem,
        variant: AnimatedVariant,
        fileName: String,
        covers: CoverLoader,
        isCancelled: () -> Boolean,
        onStep: (Float, Boolean, String) -> Unit,
    ): Uri? = saveAnimated(
        app, album, fileName,
        what = "${variant.qualityLabel} ${variant.codecLabel} MP4",
        fallbackMeta = CoverMeta(variant.width, variant.height, variant.codecLabel),
        covers, isCancelled, onStep,
    ) { dest, onProgress -> ArtworkM8tecApi.downloadMp4(variant, dest, onProgress, isCancelled) }

    /** Share of the progress bar the MP4 download takes; saving into the album folders gets the rest. */
    private const val DOWNLOAD_SHARE = 0.9f

    /**
     * Runs [download] into a temporary MP4 and saves it as [fileName] in the album folders. [what]
     * names the file in the progress text; [fallbackMeta] fills in what the file itself doesn't tell.
     */
    private fun saveAnimated(
        app: Context,
        album: AlbumItem,
        fileName: String,
        what: String,
        fallbackMeta: CoverMeta,
        covers: CoverLoader,
        isCancelled: () -> Boolean,
        onStep: (Float, Boolean, String) -> Unit,
        download: (dest: File, onProgress: (Float) -> Unit) -> Unit,
    ): Uri? {
        checkFoldersReadable(app, album)
        val tmp = File(app.cacheDir, "anim_dl_${tmpSeq.incrementAndGet()}.mp4")
        try {
            // Progress comes with every 16 KB read; the screen only needs each new percent
            var shownPct = -1
            download(tmp) { p ->
                val pct = (p * 100).toInt()
                if (pct != shownPct) {
                    shownPct = pct
                    onStep(p * DOWNLOAD_SHARE, pct < 1, "Downloading $what… $pct%")
                }
            }
            if (isCancelled()) error("Cancelled")
            val probed = CoverMetadata.probeVideoFile(tmp)
            val meta = CoverMeta(
                width = if (probed.width > 0) probed.width else fallbackMeta.width,
                height = if (probed.height > 0) probed.height else fallbackMeta.height,
                codec = probed.codec ?: fallbackMeta.codec,
            )
            onStep(0.92f, false, "Saving $fileName…")
            return writeCoverToDirs(app, album, fileName, animated = true, meta, covers, expectedSize = tmp.length()) { out ->
                tmp.inputStream().use { it.copyTo(out) }
            }
        } finally {
            tmp.delete()
        }
    }

    /** Fails before anything is downloaded when Android can't read the folders the cover goes to. */
    private fun checkFoldersReadable(app: Context, album: AlbumItem) {
        for ((tree, dirId) in album.dirs) SafeWrite.listChildren(app.contentResolver, tree, dirId)
    }

    private fun saveStatic(
        app: Context,
        album: AlbumItem,
        candidate: StaticCoverCandidate,
        quality: StaticQuality,
        format: StaticFormat,
        fileName: String,
        covers: CoverLoader,
        isCancelled: () -> Boolean,
        onStep: (Float, Boolean, String) -> Unit,
    ): Uri? {
        checkFoldersReadable(app, album)
        val url = candidate.urlFor(quality)
        val raw = StaticPrefetch.take(url)
            ?: Net.getBytes(url, label = candidate.source.label, isCancelled = isCancelled)
            ?: error("Cover image not found (${candidate.source.label})")
        if (isCancelled()) error("Cancelled")

        onStep(0.65f, false, "Preparing $fileName…")
        val encoded = encodeStaticCover(raw, quality, format)
        val meta = CoverMetadata.probeImageBytes(encoded)

        if (isCancelled()) error("Cancelled")
        onStep(0.85f, false, "Saving $fileName…")
        return writeCoverToDirs(app, album, fileName, animated = false, meta, covers, expectedSize = encoded.size.toLong()) { out ->
            out.write(encoded)
        }
    }

    private fun writeCoverToDirs(
        app: Context,
        album: AlbumItem,
        fileName: String,
        animated: Boolean,
        meta: CoverMeta,
        covers: CoverLoader,
        expectedSize: Long,
        writeTo: (OutputStream) -> Unit,
    ): Uri? {
        var savedUri: Uri? = null
        val scanPaths = mutableListOf<String>()
        for ((tree, dirId) in album.dirs) {
            val existingId = album.tracks.firstOrNull { t ->
                t.dirId == dirId && if (animated) t.animatedCoverName.equals(fileName, true) else t.staticCoverName.equals(fileName, true)
            }?.let { if (animated) it.animatedCoverId else it.staticCoverId }

            val newId = SafeWrite.writeStream(
                resolver = app.contentResolver,
                tree = tree,
                dirId = dirId,
                name = fileName,
                existingId = existingId,
                writer = writeTo,
                verify = { part ->
                    if (expectedSize <= 0L) true
                    else {
                        val actual = app.contentResolver.query(
                            part,
                            arrayOf(DocumentsContract.Document.COLUMN_SIZE),
                            null,
                            null,
                            null,
                        )?.use { if (it.moveToFirst()) it.getLong(0) else -1L } ?: -1L
                        actual == expectedSize || actual <= 0L
                    }
                },
            )
            for (t in album.tracks) {
                if (t.tree == tree && t.dirId == dirId) {
                    if (animated) {
                        t.animatedCoverId = newId
                        t.animatedCoverName = fileName
                        t.animatedCoverWidth = meta.width
                        t.animatedCoverHeight = meta.height
                        t.animatedCoverCodec = meta.codec
                    } else {
                        t.staticCoverId = newId
                        t.staticCoverName = fileName
                        t.staticMediaId = null
                        t.staticCoverWidth = meta.width
                        t.staticCoverHeight = meta.height
                    }
                }
            }
            if (savedUri == null) savedUri = DocumentsContract.buildDocumentUriUsingTree(tree, newId)
            resolveSavedPath(newId, dirId, fileName)?.let { scanPaths += it }
        }
        indexSavedFiles(app, scanPaths)
        covers.forgetAlbum(album.key)
        return savedUri
    }

    private fun cleanupStaleTemps(app: Context) {
        runCatching {
            app.cacheDir.listFiles { _, name -> name.startsWith("anim_dl_") }?.forEach { it.delete() }
        }
    }

    private fun encodeStaticCover(raw: ByteArray, quality: StaticQuality, format: StaticFormat): ByteArray {
        val rawFormat = detectImageFormat(raw)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val targetMax = quality.maxPx
        val needsResize = targetMax != null && maxOf(bounds.outWidth, bounds.outHeight) > targetMax
        if (rawFormat == format && !needsResize) return raw

        val bmp = if (targetMax != null) {
            CoverFiles.decodeSampled(raw, targetMax)
        } else {
            BitmapFactory.decodeByteArray(raw, 0, raw.size)
        } ?: error("Invalid image bytes")

        val finalBmp = if (targetMax != null && maxOf(bmp.width, bmp.height) > targetMax) {
            val scale = targetMax.toFloat() / maxOf(bmp.width, bmp.height).toFloat()
            val nw = (bmp.width * scale).toInt().coerceAtLeast(1)
            val nh = (bmp.height * scale).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(bmp, nw, nh, true).also { bmp.recycle() }
        } else {
            bmp
        }
        try {
            val baos = ByteArrayOutputStream(256 * 1024)
            val ok = when (format) {
                StaticFormat.JPG -> finalBmp.compress(Bitmap.CompressFormat.JPEG, 95, baos)
                StaticFormat.PNG -> finalBmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
            }
            if (!ok) error("Failed to encode ${format.label}")
            return baos.toByteArray()
        } finally {
            finalBmp.recycle()
        }
    }

    /** Format of [b] when it is one the app saves; null (e.g. a WebP source) means re-encode. */
    private fun detectImageFormat(b: ByteArray): StaticFormat? {
        if (b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()) {
            return StaticFormat.JPG
        }
        if (b.size >= 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() &&
            b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()
        ) {
            return StaticFormat.PNG
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun resolveSavedPath(newId: String, dirId: String, fileName: String): String? {
        val extRoot = Environment.getExternalStorageDirectory().absolutePath
        val docsRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS).absolutePath
        return PathDocMapper.docIdToFsPath(newId, extRoot, docsRoot)
            ?: PathDocMapper.docIdToFsPath(dirId, extRoot, docsRoot)?.let { "$it/$fileName" }
    }

    /** Re-scans a deleted file's path so the media index stops listing it. */
    fun forgetIndexedFile(ctx: Context, docId: String, dirId: String, fileName: String) {
        resolveSavedPath(docId, dirId, fileName)?.let { indexSavedFiles(ctx, listOf(it)) }
    }

    private fun indexSavedFiles(ctx: Context, paths: List<String>) {
        if (paths.isEmpty()) return
        try {
            MediaScannerConnection.scanFile(ctx, paths.toTypedArray(), null, null)
        } catch (_: Exception) { }
    }
}
