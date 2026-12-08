package com.vidal.coverstudio.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import com.vidal.coverstudio.media.Mp4ToWebpConverter
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.net.AnimatedFormat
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
    val completedMessage: String? = null,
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

/**
 * Coordinates single-album and batch cover downloads, optional MP4->WebP conversion,
 * atomic replacement in SAF album folders, and MediaStore indexing.
 */
object CoverDownloadManager {
    private val _state = MutableStateFlow(CoverTaskState())
    val state: StateFlow<CoverTaskState> = _state.asStateFlow()

    private val _batchState = MutableStateFlow(BatchTaskState())
    val batchState: StateFlow<BatchTaskState> = _batchState.asStateFlow()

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

    fun stopBatch() {
        batchCancelFlag.set(true)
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
            if (!cur.running) cur.copy(error = null, completedMessage = null, status = "", report = null) else cur
        }
    }

    private fun animCoverFileName(ctx: Context, format: AnimatedFormat): String {
        val prefs = ctx.applicationContext.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        return "${AppPrefs.animName(prefs)}.${format.ext}"
    }

    private fun staticCoverFileName(ctx: Context, format: StaticFormat): String {
        val prefs = ctx.applicationContext.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        return "${AppPrefs.staticName(prefs)}.${format.ext}"
    }

    fun downloadAnimated(
        ctx: Context,
        album: AlbumItem,
        variant: AnimatedVariant,
        format: AnimatedFormat,
        covers: CoverLoader,
        onCompleted: () -> Unit,
    ) {
        val flag = AtomicBoolean(false)
        val app = ctx.applicationContext
        val fileName = animCoverFileName(app, format)
        val runId: Long
        synchronized(startLock) {
            if (isBusy() || AvailabilityChecker.state.value.running) return
            cancelFlag = flag
            runId = runSeq.incrementAndGet()
            val verb = if (fileName.lowercase() in album.existingFileNames) "Replacing" else "Downloading"
            _state.value = CoverTaskState(
                running = true,
                albumKey = album.key,
                mode = BatchCoverMode.ANIMATED,
                progress = 0f,
                indeterminate = true,
                status = "$verb ${variant.qualityLabel} ${variant.codecLabel} ${format.label}…",
                runId = runId,
            )
        }
        CoverDownloadService.start(app)
        Thread {
            cleanupStaleTemps(app)
            try {
                val uri = performAnimatedSave(
                    app = app,
                    album = album,
                    variant = variant,
                    format = format,
                    fileName = fileName,
                    covers = covers,
                    isCancelled = { flag.get() },
                    onStep = { p, indet, msg ->
                        _state.update { it.copy(progress = p, indeterminate = indet, status = msg) }
                        CoverDownloadService.update(app)
                    },
                )
                _state.value = CoverTaskState(
                    running = false,
                    albumKey = album.key,
                    mode = BatchCoverMode.ANIMATED,
                    progress = 1f,
                    completedMessage = "Saved $fileName",
                    report = listOf(ReportEntry(album, ReportKind.ANIMATED, fileName, uri)),
                    runId = runId,
                )
                onCompleted()
            } catch (e: Throwable) {
                _state.value = failedState(app, album, BatchCoverMode.ANIMATED, flag.get(), e, runId)
            } finally {
                CoverDownloadService.finish(app)
            }
        }.start()
    }

    fun downloadAnimatedFromUrl(
        ctx: Context,
        album: AlbumItem,
        pick: PickedAnimatedCover,
        format: AnimatedFormat,
        covers: CoverLoader,
        onCompleted: () -> Unit,
    ) {
        val flag = AtomicBoolean(false)
        val app = ctx.applicationContext
        val fileName = animCoverFileName(app, format)
        val runId: Long
        synchronized(startLock) {
            if (isBusy() || AvailabilityChecker.state.value.running) return
            cancelFlag = flag
            runId = runSeq.incrementAndGet()
            val verb = if (fileName.lowercase() in album.existingFileNames) "Replacing" else "Downloading"
            val dims = pick.dimensionsLabel?.let { "$it " }.orEmpty()
            _state.value = CoverTaskState(
                running = true,
                albumKey = album.key,
                mode = BatchCoverMode.ANIMATED,
                progress = 0f,
                indeterminate = true,
                status = "$verb $dims${format.label}…",
                runId = runId,
            )
        }
        CoverDownloadService.start(app)
        Thread {
            cleanupStaleTemps(app)
            try {
                val uri = performAnimatedUrlSave(
                    app = app,
                    album = album,
                    pick = pick,
                    format = format,
                    fileName = fileName,
                    covers = covers,
                    isCancelled = { flag.get() },
                    onStep = { p, indet, msg ->
                        _state.update { it.copy(progress = p, indeterminate = indet, status = msg) }
                        CoverDownloadService.update(app)
                    },
                )
                AnimatedAvailability.markAvailable(album)
                _state.value = CoverTaskState(
                    running = false,
                    albumKey = album.key,
                    mode = BatchCoverMode.ANIMATED,
                    progress = 1f,
                    completedMessage = "Saved $fileName",
                    report = listOf(ReportEntry(album, ReportKind.ANIMATED, fileName, uri)),
                    runId = runId,
                )
                onCompleted()
            } catch (e: Throwable) {
                _state.value = failedState(app, album, BatchCoverMode.ANIMATED, flag.get(), e, runId)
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

    fun downloadStatic(
        ctx: Context,
        album: AlbumItem,
        candidate: StaticCoverCandidate,
        quality: StaticQuality,
        format: StaticFormat,
        covers: CoverLoader,
        onCompleted: () -> Unit,
    ) {
        val flag = AtomicBoolean(false)
        val app = ctx.applicationContext
        val fileName = staticCoverFileName(app, format)
        val runId: Long
        synchronized(startLock) {
            if (isBusy() || AvailabilityChecker.state.value.running) return
            cancelFlag = flag
            runId = runSeq.incrementAndGet()
            val verb = if (fileName.lowercase() in album.existingFileNames) "Replacing" else "Downloading"
            _state.value = CoverTaskState(
                running = true,
                albumKey = album.key,
                mode = BatchCoverMode.STATIC,
                progress = 0.2f,
                indeterminate = true,
                status = "$verb $fileName from ${candidate.source.label}…",
                runId = runId,
            )
        }
        CoverDownloadService.start(app)
        Thread {
            try {
                val uri = performStaticSave(
                    app = app,
                    album = album,
                    candidate = candidate,
                    quality = quality,
                    format = format,
                    fileName = fileName,
                    covers = covers,
                    isCancelled = { flag.get() },
                    onStep = { p, indet, msg ->
                        _state.update { it.copy(progress = p, indeterminate = indet, status = msg) }
                        CoverDownloadService.update(app)
                    },
                )
                _state.value = CoverTaskState(
                    running = false,
                    albumKey = album.key,
                    mode = BatchCoverMode.STATIC,
                    progress = 1f,
                    completedMessage = "Saved $fileName",
                    report = listOf(ReportEntry(album, ReportKind.STATIC, fileName, uri)),
                    runId = runId,
                )
                onCompleted()
            } catch (e: Throwable) {
                _state.value = failedState(app, album, BatchCoverMode.STATIC, flag.get(), e, runId)
            } finally {
                CoverDownloadService.finish(app)
            }
        }.start()
    }

    fun startBatchAnimated(
        ctx: Context,
        albums: List<AlbumItem>,
        qualityPref: AnimatedQualityPref,
        format: AnimatedFormat,
        preferTall: Boolean,
        covers: CoverLoader,
        onAlbumUpdated: () -> Unit,
    ) {
        if (albums.isEmpty()) return
        val flag = AtomicBoolean(false)
        val runId: Long
        synchronized(startLock) {
            if (isBusy() || AvailabilityChecker.state.value.running) return
            batchCancelFlag = flag
            runId = runSeq.incrementAndGet()
            _batchState.value = BatchTaskState(
                running = true,
                finished = false,
                mode = BatchCoverMode.ANIMATED,
                done = 0,
                total = albums.size,
                currentAlbum = albums.first().albumName,
                currentStep = "Starting…",
                runId = runId,
            )
        }
        val app = ctx.applicationContext
        CoverDownloadService.start(app)
        Thread {
            cleanupStaleTemps(app)
            var saved = 0
            var notFound = 0
            var failed = 0
            var done = 0
            val entries = ArrayList<ReportEntry>(albums.size)
            try {
                for (album in albums) {
                    if (flag.get()) break
                    _batchState.update {
                        it.copy(
                            done = done,
                            albumProgress = 0f,
                            currentAlbum = album.albumName,
                            currentStep = "Searching artwork.m8tec.top…",
                        )
                    }
                    CoverDownloadService.update(app, force = true)
                    try {
                        // Albums already known to have no animated artwork aren't searched again
                        val lookup = if (AnimatedAvailability.isMissing(album)) {
                            ArtworkM8tecApi.Lookup.NotFound
                        } else {
                            ArtworkM8tecApi.lookup(album.artistName, album.albumName) { flag.get() }
                        }
                        if (flag.get()) break
                        if (lookup == ArtworkM8tecApi.Lookup.NotFound) AnimatedAvailability.markMissing(album)
                        if (lookup is ArtworkM8tecApi.Lookup.Found) AnimatedAvailability.markAvailable(album)

                        when (lookup) {
                            ArtworkM8tecApi.Lookup.Failed -> {
                                failed++
                                entries += ReportEntry(album, ReportKind.ERROR, note = "Couldn't reach artwork.m8tec.top")
                            }
                            ArtworkM8tecApi.Lookup.NotFound -> {
                                notFound++
                                entries += ReportEntry(album, ReportKind.NOT_FOUND, note = "No animated artwork on artwork.m8tec.top")
                            }
                            is ArtworkM8tecApi.Lookup.Found -> {
                                val res = lookup.result
                                val variants = res.variantsFor(preferTall).ifEmpty { res.variantsFor(!preferTall) }
                                val variant = AnimatedQualityPref.pickVariant(variants, qualityPref)
                                if (variant == null) {
                                    notFound++
                                    entries += ReportEntry(album, ReportKind.NOT_FOUND, note = "No animated artwork on artwork.m8tec.top")
                                } else {
                                    val fileName = animCoverFileName(app, format)
                                    val uri = performAnimatedSave(
                                        app = app,
                                        album = album,
                                        variant = variant,
                                        format = format,
                                        fileName = fileName,
                                        covers = covers,
                                        isCancelled = { flag.get() },
                                        onStep = { p, _, msg ->
                                            _batchState.update { it.copy(currentStep = msg, albumProgress = p.coerceIn(0f, 1f)) }
                                            CoverDownloadService.update(app)
                                        },
                                    )
                                    saved++
                                    entries += ReportEntry(album, ReportKind.ANIMATED, fileName, uri)
                                    onAlbumUpdated()
                                }
                            }
                        }
                    } catch (e: Throwable) {
                        if (flag.get()) break
                        CrashLog.note(app, e)
                        failed++
                        entries += ReportEntry(album, ReportKind.ERROR, note = e.message ?: "Download failed")
                    }
                    done++
                    _batchState.update {
                        it.copy(done = done, albumProgress = 0f, saved = saved, notFound = notFound, failed = failed, entries = entries.toList())
                    }
                }
            } finally {
                AnimatedAvailability.flush()
                val cancelled = flag.get()
                _batchState.update {
                    it.copy(
                        running = false,
                        finished = true,
                        done = done,
                        currentAlbum = "",
                        currentStep = "",
                        saved = saved,
                        notFound = notFound,
                        failed = failed,
                        cancelled = cancelled,
                        albumProgress = 0f,
                        entries = entries.toList(),
                    )
                }
                val parts = mutableListOf("$saved saved")
                if (notFound > 0) parts += "$notFound not found"
                if (failed > 0) parts += "$failed failed"
                CoverDownloadService.finish(
                    app,
                    doneTitle = if (cancelled) "Animated artwork stopped" else "Animated artwork finished",
                    doneText = parts.joinToString("  ·  "),
                    hasError = failed > 0,
                )
            }
        }.start()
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
        if (albums.isEmpty()) return
        val flag = AtomicBoolean(false)
        val runId: Long
        synchronized(startLock) {
            if (isBusy() || AvailabilityChecker.state.value.running) return
            batchCancelFlag = flag
            runId = runSeq.incrementAndGet()
            _batchState.value = BatchTaskState(
                running = true,
                finished = false,
                mode = BatchCoverMode.STATIC,
                done = 0,
                total = albums.size,
                currentAlbum = albums.first().albumName,
                currentStep = "Starting…",
                runId = runId,
            )
        }
        val app = ctx.applicationContext
        CoverDownloadService.start(app)
        Thread {
            var saved = 0
            var notFound = 0
            var failed = 0
            var done = 0
            var skipped = 0
            val entries = ArrayList<ReportEntry>(albums.size)
            try {
                for (album in albums) {
                    if (flag.get()) break
                    _batchState.update {
                        it.copy(
                            done = done,
                            albumProgress = 0f,
                            currentAlbum = album.albumName,
                            currentStep = "Searching static covers…",
                        )
                    }
                    CoverDownloadService.update(app, force = true)
                    try {
                        val (candidates, hadError) = if (pickOnGo) {
                            StaticCoverApi.searchAllCandidatesWithStatus(
                                album.artistName, album.albumName, enabledSources,
                                isCancelled = { flag.get() }, caaReleases = caaReleases,
                            )
                        } else {
                            val list = StaticCoverApi.searchAll(album.artistName, album.albumName, enabledSources) { flag.get() }
                            StaticCoverApi.StaticSearchResult(list, false)
                        }
                        if (flag.get()) break
                        var cand: StaticCoverCandidate? = null
                        if (candidates.isNotEmpty()) {
                            cand = if (pickOnGo) waitForPick(app, album, candidates, flag) else candidates.first()
                            if (flag.get()) break
                            if (cand == null) {
                                skipped++
                                entries += ReportEntry(album, ReportKind.SKIPPED, note = "Skipped")
                            }
                        }
                        if (cand == null) {
                            if (candidates.isEmpty()) {
                                if (hadError) {
                                    failed++
                                    entries += ReportEntry(album, ReportKind.ERROR, note = "Couldn't reach static cover sources")
                                } else {
                                    notFound++
                                    entries += ReportEntry(album, ReportKind.NOT_FOUND, note = "No static cover found")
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
                                onStep = { p, _, msg ->
                                    _batchState.update { it.copy(currentStep = msg, albumProgress = p.coerceIn(0f, 1f)) }
                                    CoverDownloadService.update(app)
                                },
                            )
                            saved++
                            entries += ReportEntry(album, ReportKind.STATIC, fileName, uri)
                            onAlbumUpdated()
                        }
                    } catch (e: Throwable) {
                        if (flag.get()) break
                        CrashLog.note(app, e)
                        failed++
                        entries += ReportEntry(album, ReportKind.ERROR, note = e.message ?: "Download failed")
                    }
                    done++
                    _batchState.update {
                        it.copy(
                            done = done, albumProgress = 0f, saved = saved, notFound = notFound, failed = failed,
                            skipped = skipped, entries = entries.toList(),
                        )
                    }
                }
            } finally {
                pendingPick = null
                StaticPrefetch.clear()
                val cancelled = flag.get()
                _batchState.update {
                    it.copy(
                        running = false,
                        finished = true,
                        done = done,
                        currentAlbum = "",
                        currentStep = "",
                        saved = saved,
                        notFound = notFound,
                        failed = failed,
                        skipped = skipped,
                        cancelled = cancelled,
                        albumProgress = 0f,
                        entries = entries.toList(),
                        pick = null,
                    )
                }
                val parts = mutableListOf("$saved saved")
                if (skipped > 0) parts += "$skipped skipped"
                if (notFound > 0) parts += "$notFound not found"
                if (failed > 0) parts += "$failed failed"
                CoverDownloadService.finish(
                    app,
                    doneTitle = if (cancelled) "Static covers stopped" else "Static covers finished",
                    doneText = parts.joinToString("  ·  "),
                    hasError = failed > 0,
                )
            }
        }.start()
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
        format: AnimatedFormat,
        fileName: String,
        covers: CoverLoader,
        isCancelled: () -> Boolean,
        onStep: (Float, Boolean, String) -> Unit,
    ): Uri? {
        val seq = tmpSeq.incrementAndGet()
        val tmpMp4 = File(app.cacheDir, "anim_dl_$seq.mp4")
        try {
            ArtworkM8tecApi.downloadMp4(
                variant = variant,
                destFile = tmpMp4,
                onProgress = { p ->
                    val scaled = if (format == AnimatedFormat.MP4) p * 0.9f else p * 0.35f
                    onStep(scaled, p <= 0.01f, "Downloading ${variant.qualityLabel} ${variant.codecLabel} MP4… ${(p * 100).toInt()}%")
                },
                isCancelled = isCancelled,
            )
            if (isCancelled()) error("Cancelled")
            return finalizeAnimatedSave(
                app = app,
                album = album,
                tmpMp4 = tmpMp4,
                format = format,
                fileName = fileName,
                maxDimension = minOf(maxOf(variant.width, variant.height), 1080),
                fallbackMeta = CoverMeta(variant.width, variant.height, variant.codecLabel),
                covers = covers,
                isCancelled = isCancelled,
                onStep = onStep,
            )
        } finally {
            tmpMp4.delete()
        }
    }

    private fun performAnimatedUrlSave(
        app: Context,
        album: AlbumItem,
        pick: PickedAnimatedCover,
        format: AnimatedFormat,
        fileName: String,
        covers: CoverLoader,
        isCancelled: () -> Boolean,
        onStep: (Float, Boolean, String) -> Unit,
    ): Uri? {
        val seq = tmpSeq.incrementAndGet()
        val tmpMp4 = File(app.cacheDir, "anim_dl_$seq.mp4")
        try {
            val dims = pick.dimensionsLabel?.let { "$it " }.orEmpty()
            Net.downloadToFile(
                url = pick.url,
                destFile = tmpMp4,
                label = "Animated Artwork MP4",
                onProgress = { done, total ->
                    val p = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    val scaled = if (format == AnimatedFormat.MP4) p * 0.9f else p * 0.35f
                    val pct = if (total > 0) " ${(p * 100).toInt()}%" else ""
                    onStep(scaled, total <= 0 || p <= 0.01f, "Downloading ${dims}MP4…$pct")
                },
                isCancelled = isCancelled,
            )
            if (isCancelled()) error("Cancelled")
            val maxDim = if (pick.width > 0 || pick.height > 0) {
                minOf(maxOf(pick.width, pick.height), 1080)
            } else {
                1080
            }
            return finalizeAnimatedSave(
                app = app,
                album = album,
                tmpMp4 = tmpMp4,
                format = format,
                fileName = fileName,
                maxDimension = maxDim,
                fallbackMeta = CoverMeta(pick.width, pick.height),
                covers = covers,
                isCancelled = isCancelled,
                onStep = onStep,
            )
        } finally {
            tmpMp4.delete()
        }
    }

    private fun finalizeAnimatedSave(
        app: Context,
        album: AlbumItem,
        tmpMp4: File,
        format: AnimatedFormat,
        fileName: String,
        maxDimension: Int,
        fallbackMeta: CoverMeta,
        covers: CoverLoader,
        isCancelled: () -> Boolean,
        onStep: (Float, Boolean, String) -> Unit,
    ): Uri? {
        val seq = tmpSeq.incrementAndGet()
        val tmpWebp = File(app.cacheDir, "anim_dl_$seq.webp")
        try {
            val sourceFile: File
            val meta: CoverMeta
            if (format == AnimatedFormat.WEBP) {
                onStep(0.35f, false, "Converting frames to animated WebP…")
                Mp4ToWebpConverter.convert(
                    mp4File = tmpMp4,
                    webpOut = tmpWebp,
                    maxDimension = maxDimension,
                    onProgress = { p ->
                        onStep(0.35f + p * 0.55f, false, "Encoding WebP… ${(p * 100).toInt()}%")
                    },
                    isCancelled = isCancelled,
                )
                sourceFile = tmpWebp
                meta = CoverMetadata.probeImageFile(tmpWebp)
            } else {
                sourceFile = tmpMp4
                val probed = CoverMetadata.probeVideoFile(tmpMp4)
                meta = CoverMeta(
                    width = if (probed.width > 0) probed.width else fallbackMeta.width,
                    height = if (probed.height > 0) probed.height else fallbackMeta.height,
                    codec = probed.codec ?: fallbackMeta.codec,
                )
            }

            if (isCancelled()) error("Cancelled")
            onStep(0.92f, false, "Saving $fileName…")
            val expectedLen = sourceFile.length()
            return writeCoverToDirs(
                app = app,
                album = album,
                fileName = fileName,
                animated = true,
                meta = meta,
                covers = covers,
                expectedSize = expectedLen,
                writeTo = { out ->
                    FileInputStream(sourceFile).use { input ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                        }
                    }
                },
            )
        } finally {
            tmpWebp.delete()
        }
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
        val isWebp = fileName.endsWith(".webp", ignoreCase = true)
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
                        if (isWebp && t.staticCoverName.equals(fileName, true)) {
                            t.staticCoverId = null
                            t.staticCoverName = null
                            t.staticMediaId = null
                            t.staticCoverWidth = 0
                            t.staticCoverHeight = 0
                        }
                    } else {
                        t.staticCoverId = newId
                        t.staticCoverName = fileName
                        t.staticMediaId = null
                        t.staticCoverWidth = meta.width
                        t.staticCoverHeight = meta.height
                        if (isWebp && t.animatedCoverName.equals(fileName, true)) {
                            t.animatedCoverId = null
                            t.animatedCoverName = null
                            t.animatedCoverWidth = 0
                            t.animatedCoverHeight = 0
                            t.animatedCoverCodec = null
                        }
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

    @Suppress("DEPRECATION")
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
                StaticFormat.WEBP -> {
                    val fmt = if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                    finalBmp.compress(fmt, 92, baos)
                }
            }
            if (!ok) error("Failed to encode ${format.label}")
            return baos.toByteArray()
        } finally {
            finalBmp.recycle()
        }
    }

    private fun detectImageFormat(b: ByteArray): StaticFormat? {
        if (b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()) {
            return StaticFormat.JPG
        }
        if (b.size >= 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() &&
            b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte()
        ) {
            return StaticFormat.PNG
        }
        if (b.size >= 12 && b[0] == 'R'.code.toByte() && b[1] == 'I'.code.toByte() &&
            b[8] == 'W'.code.toByte() && b[9] == 'E'.code.toByte()
        ) {
            return StaticFormat.WEBP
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
