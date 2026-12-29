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
import java.io.FileInputStream
import java.io.OutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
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

/** A static batch with pick-on-the-go waits on this album until the user picks or skips. */
data class BatchPick(
    val album: AlbumItem,
    val candidates: List<StaticCoverCandidate>,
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

/**
 * Bytes fetched while showing the pick grid (to read each cover's real size),
 * reused when the user picks one so the save starts without a second download.
 * Bounded by a 24 MB LRU budget and deduplicates concurrent fetches for the same URL.
 */
object StaticPrefetch {
    private const val MAX_BYTES = 24 * 1024 * 1024
    private val lock = Any()
    private val cache = object : LinkedHashMap<String, ByteArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ByteArray>?): Boolean = false
    }
    private val inFlight = ConcurrentHashMap<String, CompletableFuture<ByteArray?>>()
    private var totalBytes = 0

    fun fetch(url: String, label: String): ByteArray? {
        synchronized(lock) { cache[url] }?.let { return it }
        var created = false
        val future = inFlight.computeIfAbsent(url) {
            created = true
            CompletableFuture()
        }
        if (!created) return runCatching { future.get() }.getOrNull()
        return try {
            val data = Net.getBytes(url, label = label)
            if (data != null && data.size <= MAX_BYTES / 2) {
                synchronized(lock) {
                    cache.remove(url)?.let { totalBytes -= it.size }
                    cache[url] = data
                    totalBytes += data.size
                    val it = cache.entries.iterator()
                    while (totalBytes > MAX_BYTES && it.hasNext()) {
                        val oldest = it.next()
                        totalBytes -= oldest.value.size
                        it.remove()
                    }
                }
            }
            future.complete(data)
            data
        } catch (t: Throwable) {
            future.complete(null)
            throw t
        } finally {
            inFlight.remove(url, future)
        }
    }

    fun take(url: String): ByteArray? = synchronized(lock) {
        cache.remove(url)?.also { totalBytes -= it.size }
    }

    fun clear() = synchronized(lock) {
        cache.clear()
        totalBytes = 0
    }
}

data class BatchTaskState(
    val running: Boolean = false,
    val finished: Boolean = false,
    val mode: BatchCoverMode = BatchCoverMode.ANIMATED,
    val done: Int = 0,
    val total: Int = 0,
    val currentAlbum: String = "",
    val currentStep: String = "",
    val saved: Int = 0,
    val notFound: Int = 0,
    val failed: Int = 0,
    val cancelled: Boolean = false,
    /** Progress of the album being processed (0..1), so the overall bar moves inside each album. */
    val albumProgress: Float = 0f,
    val entries: List<ReportEntry> = emptyList(),
    val skipped: Int = 0,
    /** Non-null while the batch waits for the user to pick this album's cover. */
    val pick: BatchPick? = null,
    val runId: Long = 0L,
)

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

    /** How one queued album is processed: the batch kind it was added with, and its options. */
    private class BatchJob(
        val mode: BatchCoverMode,
        val searchingStep: String,
        val cleanStaleTemps: Boolean,
        val onFinish: () -> Unit,
        val step: (app: Context, album: AlbumItem, tally: BatchTally, flag: AtomicBoolean) -> Boolean,
    )

    private class PendingAlbum(val item: QueuedAlbum, val job: BatchJob)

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

    private fun animCoverFileName(ctx: Context): String {
        val prefs = ctx.applicationContext.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        return "${AppPrefs.animName(prefs)}.mp4"
    }

    private fun staticCoverFileName(ctx: Context, format: StaticFormat): String {
        val prefs = ctx.applicationContext.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        return "${AppPrefs.staticName(prefs)}.${format.ext}"
    }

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
            startProgress = 0f,
            startStatus = { verb -> "$verb ${variant.qualityLabel} ${variant.codecLabel} MP4…" },
            cleanStaleTemps = true,
            onCompleted = onCompleted,
        ) { app, isCancelled, onStep ->
            performAnimatedSave(
                app = app,
                album = album,
                variant = variant,
                fileName = fileName,
                covers = covers,
                isCancelled = isCancelled,
                onStep = onStep,
            )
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
        val dims = pick.dimensionsLabel?.let { "$it " }.orEmpty()
        runSingleDownload(
            ctx = ctx,
            album = album,
            mode = BatchCoverMode.ANIMATED,
            fileName = fileName,
            startProgress = 0f,
            startStatus = { verb -> "$verb ${dims}MP4…" },
            cleanStaleTemps = true,
            onCompleted = onCompleted,
        ) { app, isCancelled, onStep ->
            val uri = performAnimatedUrlSave(
                app = app,
                album = album,
                pick = pick,
                fileName = fileName,
                covers = covers,
                isCancelled = isCancelled,
                onStep = onStep,
            )
            AnimatedAvailability.markAvailable(album)
            uri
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
            startProgress = 0.2f,
            startStatus = { verb -> "$verb $fileName from ${candidate.source.label}…" },
            cleanStaleTemps = false,
            onCompleted = onCompleted,
        ) { app, isCancelled, onStep ->
            performStaticSave(
                app = app,
                album = album,
                candidate = candidate,
                quality = quality,
                format = format,
                fileName = fileName,
                covers = covers,
                isCancelled = isCancelled,
                onStep = onStep,
            )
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
        startProgress: Float,
        startStatus: (verb: String) -> String,
        cleanStaleTemps: Boolean,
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
                progress = startProgress,
                indeterminate = true,
                status = startStatus(verb),
                runId = runId,
            )
        }
        CoverDownloadService.start(app)
        Thread {
            if (cleanStaleTemps) cleanupStaleTemps(app)
            try {
                val uri = save(
                    app,
                    { flag.get() },
                    { p, indet, msg ->
                        _state.update { it.copy(progress = p, indeterminate = indet, status = msg) }
                        CoverDownloadService.update(app)
                    },
                )
                val kind = if (mode == BatchCoverMode.ANIMATED) ReportKind.ANIMATED else ReportKind.STATIC
                _state.value = CoverTaskState(
                    running = false,
                    albumKey = album.key,
                    mode = mode,
                    progress = 1f,
                    report = listOf(ReportEntry(album, kind, fileName, uri)),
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

    private fun failedState(
        app: Context,
        album: AlbumItem,
        mode: BatchCoverMode,
        cancelled: Boolean,
        e: Throwable,
        runId: Long,
    ): CoverTaskState {
        if (!cancelled) CrashLog.note(app, e)
        val msg = e.message ?: "Download failed"
        return CoverTaskState(
            running = false,
            albumKey = album.key,
            mode = mode,
            error = if (cancelled) "Cancelled" else msg,
            report = if (cancelled) null else listOf(ReportEntry(album, ReportKind.ERROR, note = msg)),
            runId = runId,
        )
    }

    fun startBatchAnimated(
        ctx: Context,
        albums: List<AlbumItem>,
        qualityPref: AnimatedQualityPref,
        preferTall: Boolean,
        fallbackUp: Boolean,
        deep: Boolean,
        covers: CoverLoader,
        onAlbumUpdated: () -> Unit,
    ) {
        // Same request pace as the availability check, so long batches don't hit the rate limit
        val pace = Net.pacer(ArtworkM8tecApi.REQUEST_INTERVAL_MS)
        runBatch(
            ctx = ctx,
            albums = albums,
            mode = BatchCoverMode.ANIMATED,
            searchingStep = "Searching artwork.m8tec.top…",
            cleanStaleTemps = true,
            onFinish = { AnimatedAvailability.flush() },
        ) { app, album, tally, flag ->
            // Albums already known to have no animated artwork aren't searched again
            val lookup = if (AnimatedAvailability.isMissing(album)) {
                ArtworkM8tecApi.Lookup.NotFound
            } else {
                ArtworkM8tecApi.lookup(album.artistName, album.albumName, deep = deep, isCancelled = { flag.get() }, pace = pace)
            }
            if (flag.get()) return@runBatch false
            if (lookup == ArtworkM8tecApi.Lookup.NotFound) AnimatedAvailability.markMissing(album)
            if (lookup is ArtworkM8tecApi.Lookup.Found) AnimatedAvailability.markAvailable(album)

            when (lookup) {
                ArtworkM8tecApi.Lookup.Failed -> {
                    tally.failed++
                    tally.entries += ReportEntry(album, ReportKind.ERROR, note = "Couldn't reach artwork.m8tec.top")
                }
                ArtworkM8tecApi.Lookup.NotFound -> {
                    tally.notFound++
                    tally.entries += ReportEntry(album, ReportKind.NOT_FOUND, note = "No animated artwork on artwork.m8tec.top")
                }
                is ArtworkM8tecApi.Lookup.Found -> {
                    val res = lookup.result
                    val tall = if (res.variantsFor(preferTall).isNotEmpty()) preferTall else !preferTall
                    val variant = AnimatedQualityPref.pickVariant(res.variantsFor(tall), qualityPref, tall, fallbackUp)
                    if (variant == null) {
                        tally.notFound++
                        tally.entries += ReportEntry(album, ReportKind.NOT_FOUND, note = "No animated artwork on artwork.m8tec.top")
                    } else {
                        val fileName = animCoverFileName(app)
                        val uri = performAnimatedSave(
                            app = app,
                            album = album,
                            variant = variant,
                            fileName = fileName,
                            covers = covers,
                            isCancelled = { flag.get() },
                            onStep = batchOnStep(app),
                        )
                        tally.saved++
                        tally.entries += ReportEntry(album, ReportKind.ANIMATED, fileName, uri)
                        onAlbumUpdated()
                    }
                }
            }
            true
        }
    }

    fun startBatchStatic(
        ctx: Context,
        albums: List<AlbumItem>,
        enabledSources: Set<StaticSource>,
        quality: StaticQuality,
        format: StaticFormat,
        covers: CoverLoader,
        onAlbumUpdated: () -> Unit,
        pickOnGo: Boolean = true,
        caaReleases: Boolean = false,
    ) {
        runBatch(
            ctx = ctx,
            albums = albums,
            mode = BatchCoverMode.STATIC,
            searchingStep = "Searching static covers…",
            cleanStaleTemps = false,
            onFinish = {
                pendingPick = null
                StaticPrefetch.clear()
            },
        ) { app, album, tally, flag ->
            val (candidates, hadError) = if (pickOnGo) {
                StaticCoverApi.searchAllCandidatesWithStatus(
                    album.artistName, album.albumName, enabledSources,
                    isCancelled = { flag.get() }, caaReleases = caaReleases,
                )
            } else {
                val list = StaticCoverApi.searchAll(album.artistName, album.albumName, enabledSources) { flag.get() }
                StaticCoverApi.StaticSearchResult(list, false)
            }
            if (flag.get()) return@runBatch false
            var cand: StaticCoverCandidate? = null
            if (candidates.isNotEmpty()) {
                cand = if (pickOnGo) waitForPick(app, album, candidates, flag) else candidates.first()
                if (flag.get()) return@runBatch false
                if (cand == null) {
                    tally.skipped++
                    tally.entries += ReportEntry(album, ReportKind.SKIPPED, note = "Skipped")
                }
            }
            if (cand == null) {
                if (candidates.isEmpty()) {
                    if (hadError) {
                        tally.failed++
                        tally.entries += ReportEntry(album, ReportKind.ERROR, note = "Couldn't reach static cover sources")
                    } else {
                        tally.notFound++
                        tally.entries += ReportEntry(album, ReportKind.NOT_FOUND, note = "No static cover found")
                    }
                }
            } else {
                val fileName = staticCoverFileName(app, format)
                val uri = performStaticSave(
                    app = app,
                    album = album,
                    candidate = cand,
                    quality = quality,
                    format = format,
                    fileName = fileName,
                    covers = covers,
                    isCancelled = { flag.get() },
                    onStep = batchOnStep(app),
                )
                tally.saved++
                tally.entries += ReportEntry(album, ReportKind.STATIC, fileName, uri)
                onAlbumUpdated()
            }
            true
        }
    }

    /** Counters and report entries of a batch run, filled album by album. */
    private class BatchTally(size: Int) {
        var done = 0
        var saved = 0
        var notFound = 0
        var failed = 0
        var skipped = 0
        val entries = ArrayList<ReportEntry>(size)
    }

    /** Progress callback for the album a batch is saving: moves the bar inside that album. */
    private fun batchOnStep(app: Context): (Float, Boolean, String) -> Unit = { p, _, msg ->
        _batchState.update { it.copy(currentStep = msg, albumProgress = p.coerceIn(0f, 1f)) }
        CoverDownloadService.update(app)
    }

    /**
     * Adds [albums] to the download queue, each processed by [step]. Albums already waiting or going
     * through the queue in the same [mode] aren't added twice. With no queue running, a new run
     * starts: it takes the start lock, keeps the foreground service up and, on its own thread, takes
     * albums until the queue empties or the user stops it. [step] fills the tally and returns false
     * to stop right away (the album isn't counted as done). An error thrown by [step] goes into the
     * report. Each finished album joins the session history. When the run ends, the [onFinish] of
     * every kind it went through runs, the state shows the totals and the notification a summary.
     */
    private fun runBatch(
        ctx: Context,
        albums: List<AlbumItem>,
        mode: BatchCoverMode,
        searchingStep: String,
        cleanStaleTemps: Boolean,
        onFinish: () -> Unit,
        step: (app: Context, album: AlbumItem, tally: BatchTally, flag: AtomicBoolean) -> Boolean,
    ) {
        if (albums.isEmpty()) return
        val job = BatchJob(mode, searchingStep, cleanStaleTemps, onFinish, step)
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
                .map { PendingAlbum(QueuedAlbum(queueSeq.incrementAndGet(), it, mode), job) }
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
                finished = false,
                mode = mode,
                done = 0,
                total = added.size,
                currentAlbum = added.first().item.album.albumName,
                currentStep = "Starting…",
                runId = runSeq.incrementAndGet(),
            )
            publishQueueLocked()
        }
        val app = ctx.applicationContext
        CoverDownloadService.start(app)
        Thread { runQueue(app, flag) }.start()
    }

    private fun runQueue(app: Context, flag: AtomicBoolean) {
        val tally = BatchTally(16)
        val jobs = LinkedHashSet<BatchJob>()
        var cleaned = false
        while (true) {
            val next = synchronized(startLock) {
                val n = if (flag.get()) null else pending.removeFirstOrNull()
                currentPending = n
                if (n == null) {
                    finishQueueLocked(app, tally, jobs, flag)
                    null
                } else {
                    publishQueueLocked()
                    n
                }
            } ?: break
            jobs += next.job
            if (next.job.cleanStaleTemps && !cleaned) {
                cleaned = true
                cleanupStaleTemps(app)
            }
            val album = next.item.album
            _batchState.update {
                it.copy(
                    mode = next.item.mode,
                    done = tally.done,
                    albumProgress = 0f,
                    currentAlbum = album.albumName,
                    currentStep = next.job.searchingStep,
                )
            }
            CoverDownloadService.update(app, force = true)
            val before = tally.entries.size
            var keepGoing = true
            try {
                keepGoing = next.job.step(app, album, tally, flag)
            } catch (e: Throwable) {
                if (flag.get()) {
                    keepGoing = false
                } else {
                    CrashLog.note(app, e)
                    tally.failed++
                    tally.entries += ReportEntry(album, ReportKind.ERROR, note = e.message ?: "Download failed")
                }
            }
            val newEntries = tally.entries.subList(before, tally.entries.size).toList()
            if (newEntries.isNotEmpty()) _session.update { it.copy(history = it.history + newEntries) }
            if (!keepGoing) {
                // Stopped mid-album: it isn't counted, and the loop ends the run on its next turn
                flag.set(true)
                continue
            }
            tally.done++
            _batchState.update {
                it.copy(
                    done = tally.done, albumProgress = 0f, saved = tally.saved, notFound = tally.notFound,
                    failed = tally.failed, skipped = tally.skipped, entries = tally.entries.toList(),
                )
            }
        }
        for (job in jobs) runCatching { job.onFinish() }
    }

    /** Ends the run once the queue is empty or stopped; holds startLock so a new run can't overlap. */
    private fun finishQueueLocked(app: Context, tally: BatchTally, jobs: Set<BatchJob>, flag: AtomicBoolean) {
        pending.clear()
        currentPending = null
        runnerActive = false
        publishQueueLocked()
        val cancelled = flag.get()
        _batchState.update {
            it.copy(
                running = false,
                finished = true,
                done = tally.done,
                total = maxOf(it.total, tally.done),
                currentAlbum = "",
                currentStep = "",
                saved = tally.saved,
                notFound = tally.notFound,
                failed = tally.failed,
                skipped = tally.skipped,
                cancelled = cancelled,
                albumProgress = 0f,
                entries = tally.entries.toList(),
                pick = null,
            )
        }
        val parts = mutableListOf("${tally.saved} saved")
        if (tally.skipped > 0) parts += "${tally.skipped} skipped"
        if (tally.notFound > 0) parts += "${tally.notFound} not found"
        if (tally.failed > 0) parts += "${tally.failed} failed"
        val modes = jobs.map { it.mode }.toSet()
        val what = when (modes.singleOrNull()) {
            BatchCoverMode.ANIMATED -> "Animated artwork"
            BatchCoverMode.STATIC -> "Static covers"
            null -> "Downloads"
        }
        CoverDownloadService.finish(
            app,
            doneTitle = if (cancelled) "$what stopped" else "$what finished",
            doneText = parts.joinToString("  ·  "),
            hasError = tally.failed > 0,
        )
    }

    /**
     * Shows [candidates] for [album] on the floating card and blocks this batch thread until the
     * user picks one (returned), skips (null) or stops the batch (null, with [flag] set).
     */
    private fun waitForPick(app: Context, album: AlbumItem, candidates: List<StaticCoverCandidate>, flag: AtomicBoolean): StaticCoverCandidate? {
        StaticPrefetch.clear()
        val answer = CompletableFuture<StaticCoverCandidate?>()
        pendingPick = answer
        _batchState.update { it.copy(pick = BatchPick(album, candidates), currentStep = "Waiting for your pick…") }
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
            _batchState.update { it.copy(pick = null, currentStep = "Saving your pick…") }
            CoverDownloadService.update(app, force = true)
        }
    }

    private fun performAnimatedSave(
        app: Context,
        album: AlbumItem,
        variant: AnimatedVariant,
        fileName: String,
        covers: CoverLoader,
        isCancelled: () -> Boolean,
        onStep: (Float, Boolean, String) -> Unit,
    ): Uri? = withTempMp4(app) { tmpMp4 ->
        ArtworkM8tecApi.downloadMp4(
            variant = variant,
            destFile = tmpMp4,
            onProgress = { p ->
                onStep(p * DOWNLOAD_SHARE, p <= 0.01f, "Downloading ${variant.qualityLabel} ${variant.codecLabel} MP4… ${(p * 100).toInt()}%")
            },
            isCancelled = isCancelled,
        )
        if (isCancelled()) error("Cancelled")
        finalizeAnimatedSave(
            app = app,
            album = album,
            tmpMp4 = tmpMp4,
            fileName = fileName,
            fallbackMeta = CoverMeta(variant.width, variant.height, variant.codecLabel),
            covers = covers,
            isCancelled = isCancelled,
            onStep = onStep,
        )
    }

    private fun performAnimatedUrlSave(
        app: Context,
        album: AlbumItem,
        pick: PickedAnimatedCover,
        fileName: String,
        covers: CoverLoader,
        isCancelled: () -> Boolean,
        onStep: (Float, Boolean, String) -> Unit,
    ): Uri? = withTempMp4(app) { tmpMp4 ->
        val dims = pick.dimensionsLabel?.let { "$it " }.orEmpty()
        Net.downloadToFile(
            url = pick.url,
            destFile = tmpMp4,
            label = "Animated Artwork MP4",
            onProgress = { done, total ->
                val p = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                val pct = if (total > 0) " ${(p * 100).toInt()}%" else ""
                onStep(p * DOWNLOAD_SHARE, total <= 0 || p <= 0.01f, "Downloading ${dims}MP4…$pct")
            },
            isCancelled = isCancelled,
        )
        if (isCancelled()) error("Cancelled")
        finalizeAnimatedSave(
            app = app,
            album = album,
            tmpMp4 = tmpMp4,
            fileName = fileName,
            fallbackMeta = CoverMeta(pick.width, pick.height),
            covers = covers,
            isCancelled = isCancelled,
            onStep = onStep,
        )
    }

    /** Runs [block] with a fresh temporary MP4 in the cache, deleted afterwards. */
    private inline fun <T> withTempMp4(app: Context, block: (File) -> T): T {
        val tmpMp4 = File(app.cacheDir, "anim_dl_${tmpSeq.incrementAndGet()}.mp4")
        try {
            return block(tmpMp4)
        } finally {
            tmpMp4.delete()
        }
    }

    /** Share of the progress bar the MP4 download takes; saving into the album folders gets the rest. */
    private const val DOWNLOAD_SHARE = 0.9f

    private fun finalizeAnimatedSave(
        app: Context,
        album: AlbumItem,
        tmpMp4: File,
        fileName: String,
        fallbackMeta: CoverMeta,
        covers: CoverLoader,
        isCancelled: () -> Boolean,
        onStep: (Float, Boolean, String) -> Unit,
    ): Uri? {
        val probed = CoverMetadata.probeVideoFile(tmpMp4)
        val meta = CoverMeta(
            width = if (probed.width > 0) probed.width else fallbackMeta.width,
            height = if (probed.height > 0) probed.height else fallbackMeta.height,
            codec = probed.codec ?: fallbackMeta.codec,
        )

        if (isCancelled()) error("Cancelled")
        onStep(0.92f, false, "Saving $fileName…")
        return writeCoverToDirs(
            app = app,
            album = album,
            fileName = fileName,
            animated = true,
            meta = meta,
            covers = covers,
            expectedSize = tmpMp4.length(),
            writeTo = { out ->
                FileInputStream(tmpMp4).use { input ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                    }
                }
            },
        )
    }

    private fun performStaticSave(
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
        return writeCoverToDirs(
            app = app,
            album = album,
            fileName = fileName,
            animated = false,
            meta = meta,
            covers = covers,
            expectedSize = encoded.size.toLong(),
            writeTo = { out -> out.write(encoded) },
        )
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
