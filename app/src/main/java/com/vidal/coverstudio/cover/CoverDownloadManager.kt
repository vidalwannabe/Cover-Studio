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
import com.vidal.coverstudio.net.StaticCoverApi
import com.vidal.coverstudio.net.StaticCoverCandidate
import com.vidal.coverstudio.net.StaticFormat
import com.vidal.coverstudio.net.StaticQuality
import com.vidal.coverstudio.net.StaticSource
import com.vidal.coverstudio.scan.PathDocMapper
import com.vidal.coverstudio.util.CrashLog
import com.vidal.coverstudio.util.SafeWrite
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
)

enum class BatchCoverMode { ANIMATED, STATIC }

enum class ReportKind { ANIMATED, STATIC, NOT_FOUND, SKIPPED, ERROR }

/** A static batch with "Pick up on the go" waits on this album until the user picks or skips. */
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
    val mime: String?
        get() = when (fileName?.substringAfterLast('.')?.lowercase()) {
            "mp4" -> "video/mp4"
            "webp" -> "image/webp"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            else -> null
        }
}

/**
 * Bytes fetched while showing the "pick on the go" grid (to read each cover's real size),
 * reused when the user picks one so the save starts without a second download.
 */
object StaticPrefetch {
    private val bytes = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()

    fun fetch(url: String, label: String): ByteArray? =
        bytes[url] ?: Net.getBytes(url, label = label)?.also { bytes[url] = it }

    fun take(url: String): ByteArray? = bytes.remove(url)

    fun clear() = bytes.clear()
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
        val cur = _state.value
        if (!cur.running) _state.value = cur.copy(error = null, completedMessage = null, status = "", report = null)
    }

    fun downloadAnimated(
        ctx: Context,
        album: AlbumItem,
        variant: AnimatedVariant,
        format: AnimatedFormat,
        covers: CoverLoader,
        onCompleted: () -> Unit,
    ) {
        if (_state.value.running || _batchState.value.running) return
        val app = ctx.applicationContext
        val flag = AtomicBoolean(false)
        cancelFlag = flag
        val fileName = "cover.${format.ext}"
        val verb = if (fileName.lowercase() in album.existingFileNames) "Replacing" else "Downloading"
        _state.value = CoverTaskState(
            running = true,
            albumKey = album.key,
            mode = BatchCoverMode.ANIMATED,
            progress = 0f,
            indeterminate = true,
            status = "$verb ${variant.qualityLabel} ${variant.codecLabel} ${format.label}…",
        )
        Thread {
            try {
                val uri = performAnimatedSave(
                    app = app,
                    album = album,
                    variant = variant,
                    format = format,
                    covers = covers,
                    isCancelled = { flag.get() },
                    onStep = { p, indet, msg ->
                        _state.value = _state.value.copy(progress = p, indeterminate = indet, status = msg)
                    },
                )
                _state.value = CoverTaskState(
                    running = false,
                    albumKey = album.key,
                    mode = BatchCoverMode.ANIMATED,
                    progress = 1f,
                    completedMessage = "Saved $fileName",
                    report = listOf(ReportEntry(album, ReportKind.ANIMATED, fileName, uri)),
                )
                onCompleted()
            } catch (e: Throwable) {
                _state.value = failedState(app, album, BatchCoverMode.ANIMATED, flag.get(), e)
            }
        }.start()
    }

    private fun failedState(app: Context, album: AlbumItem, mode: BatchCoverMode, cancelled: Boolean, e: Throwable): CoverTaskState {
        if (!cancelled) CrashLog.note(app, e)
        val msg = e.message ?: "Download failed"
        return CoverTaskState(
            running = false,
            albumKey = album.key,
            mode = mode,
            error = if (cancelled) "Cancelled" else msg,
            report = if (cancelled) null else listOf(ReportEntry(album, ReportKind.ERROR, note = msg)),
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
        if (_state.value.running || _batchState.value.running) return
        val app = ctx.applicationContext
        val flag = AtomicBoolean(false)
        cancelFlag = flag
        val fileName = "cover.${format.ext}"
        val verb = if (fileName.lowercase() in album.existingFileNames) "Replacing" else "Downloading"
        _state.value = CoverTaskState(
            running = true,
            albumKey = album.key,
            mode = BatchCoverMode.STATIC,
            progress = 0.2f,
            indeterminate = true,
            status = "$verb $fileName from ${candidate.source.label}…",
        )
        Thread {
            try {
                val uri = performStaticSave(
                    app = app,
                    album = album,
                    candidate = candidate,
                    quality = quality,
                    format = format,
                    covers = covers,
                    isCancelled = { flag.get() },
                    onStep = { p, indet, msg ->
                        _state.value = _state.value.copy(progress = p, indeterminate = indet, status = msg)
                    },
                )
                _state.value = CoverTaskState(
                    running = false,
                    albumKey = album.key,
                    mode = BatchCoverMode.STATIC,
                    progress = 1f,
                    completedMessage = "Saved $fileName",
                    report = listOf(ReportEntry(album, ReportKind.STATIC, fileName, uri)),
                )
                onCompleted()
            } catch (e: Throwable) {
                _state.value = failedState(app, album, BatchCoverMode.STATIC, flag.get(), e)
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
        if (albums.isEmpty() || _state.value.running || _batchState.value.running || AvailabilityChecker.state.value.running) return
        val app = ctx.applicationContext
        val flag = AtomicBoolean(false)
        batchCancelFlag = flag
        _batchState.value = BatchTaskState(
            running = true,
            finished = false,
            mode = BatchCoverMode.ANIMATED,
            done = 0,
            total = albums.size,
            currentAlbum = albums.first().albumName,
            currentStep = "Starting…",
        )
        Thread {
            var saved = 0
            var notFound = 0
            var failed = 0
            var done = 0
            val entries = ArrayList<ReportEntry>(albums.size)
            for (album in albums) {
                if (flag.get()) break
                _batchState.value = _batchState.value.copy(
                    done = done,
                    albumProgress = 0f,
                    currentAlbum = album.albumName,
                    currentStep = "Searching artwork.m8tec.top…",
                )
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
                    val res = (lookup as? ArtworkM8tecApi.Lookup.Found)?.result
                    val variants = res?.variantsFor(preferTall)?.ifEmpty { res.variantsFor(!preferTall) }.orEmpty()
                    val variant = AnimatedQualityPref.pickVariant(variants, qualityPref)
                    if (variant == null) {
                        notFound++
                        entries += ReportEntry(
                            album,
                            ReportKind.NOT_FOUND,
                            note = if (lookup == ArtworkM8tecApi.Lookup.Failed) "Couldn't reach artwork.m8tec.top" else "No animated cover on artwork.m8tec.top",
                        )
                    } else {
                        val uri = performAnimatedSave(
                            app = app,
                            album = album,
                            variant = variant,
                            format = format,
                            covers = covers,
                            isCancelled = { flag.get() },
                            onStep = { p, _, msg ->
                                _batchState.value = _batchState.value.copy(currentStep = msg, albumProgress = p.coerceIn(0f, 1f))
                            },
                        )
                        saved++
                        entries += ReportEntry(album, ReportKind.ANIMATED, "cover.${format.ext}", uri)
                        onAlbumUpdated()
                    }
                } catch (e: Throwable) {
                    if (flag.get()) break
                    CrashLog.note(app, e)
                    failed++
                    entries += ReportEntry(album, ReportKind.ERROR, note = e.message ?: "Download failed")
                }
                done++
                _batchState.value = _batchState.value.copy(done = done, albumProgress = 0f, saved = saved, notFound = notFound, failed = failed, entries = entries.toList())
            }
            _batchState.value = _batchState.value.copy(
                running = false,
                finished = true,
                done = done,
                currentAlbum = "",
                currentStep = "",
                saved = saved,
                notFound = notFound,
                failed = failed,
                cancelled = flag.get(),
                albumProgress = 0f,
                entries = entries.toList(),
            )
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
        pickOnGo: Boolean = false,
    ) {
        if (albums.isEmpty() || _state.value.running || _batchState.value.running || AvailabilityChecker.state.value.running) return
        val app = ctx.applicationContext
        val flag = AtomicBoolean(false)
        batchCancelFlag = flag
        _batchState.value = BatchTaskState(
            running = true,
            finished = false,
            mode = BatchCoverMode.STATIC,
            done = 0,
            total = albums.size,
            currentAlbum = albums.first().albumName,
            currentStep = "Starting…",
        )
        Thread {
            var saved = 0
            var notFound = 0
            var failed = 0
            var done = 0
            var skipped = 0
            val entries = ArrayList<ReportEntry>(albums.size)
            for (album in albums) {
                if (flag.get()) break
                _batchState.value = _batchState.value.copy(
                    done = done,
                    albumProgress = 0f,
                    currentAlbum = album.albumName,
                    currentStep = "Searching static covers…",
                )
                try {
                    val candidates = if (pickOnGo) {
                        StaticCoverApi.searchAllCandidates(album.artistName, album.albumName, enabledSources, isCancelled = { flag.get() })
                    } else {
                        StaticCoverApi.searchAll(album.artistName, album.albumName, enabledSources) { flag.get() }
                    }
                    if (flag.get()) break
                    var cand: StaticCoverCandidate? = null
                    if (candidates.isNotEmpty()) {
                        cand = if (pickOnGo) waitForPick(album, candidates, flag) else candidates.first()
                        if (flag.get()) break
                        if (cand == null) {
                            skipped++
                            entries += ReportEntry(album, ReportKind.SKIPPED, note = "Skipped")
                        }
                    }
                    if (cand == null) {
                        if (candidates.isEmpty()) {
                            notFound++
                            entries += ReportEntry(album, ReportKind.NOT_FOUND, note = "No static cover found")
                        }
                    } else {
                        val uri = performStaticSave(
                            app = app,
                            album = album,
                            candidate = cand,
                            quality = quality,
                            format = format,
                            covers = covers,
                            isCancelled = { flag.get() },
                            onStep = { p, _, msg ->
                                _batchState.value = _batchState.value.copy(currentStep = msg, albumProgress = p.coerceIn(0f, 1f))
                            },
                        )
                        saved++
                        entries += ReportEntry(album, ReportKind.STATIC, "cover.${format.ext}", uri)
                        onAlbumUpdated()
                    }
                } catch (e: Throwable) {
                    if (flag.get()) break
                    CrashLog.note(app, e)
                    failed++
                    entries += ReportEntry(album, ReportKind.ERROR, note = e.message ?: "Download failed")
                }
                done++
                _batchState.value = _batchState.value.copy(
                    done = done, albumProgress = 0f, saved = saved, notFound = notFound, failed = failed,
                    skipped = skipped, entries = entries.toList(),
                )
            }
            pendingPick = null
            StaticPrefetch.clear()
            _batchState.value = _batchState.value.copy(
                running = false,
                finished = true,
                done = done,
                currentAlbum = "",
                currentStep = "",
                saved = saved,
                notFound = notFound,
                failed = failed,
                skipped = skipped,
                cancelled = flag.get(),
                albumProgress = 0f,
                entries = entries.toList(),
                pick = null,
            )
        }.start()
    }

    /**
     * Shows [candidates] for [album] on the floating card and blocks this batch thread until the
     * user picks one (returned), skips (null) or stops the batch (null, with [flag] set).
     */
    private fun waitForPick(album: AlbumItem, candidates: List<StaticCoverCandidate>, flag: AtomicBoolean): StaticCoverCandidate? {
        StaticPrefetch.clear()
        val answer = CompletableFuture<StaticCoverCandidate?>()
        pendingPick = answer
        _batchState.value = _batchState.value.copy(pick = BatchPick(album, candidates), currentStep = "Waiting for your pick…")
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
            _batchState.value = _batchState.value.copy(pick = null, currentStep = "Saving your pick…")
        }
    }

    private fun performAnimatedSave(
        app: Context,
        album: AlbumItem,
        variant: AnimatedVariant,
        format: AnimatedFormat,
        covers: CoverLoader,
        isCancelled: () -> Boolean,
        onStep: (Float, Boolean, String) -> Unit,
    ): Uri? {
        val fileName = "cover.${format.ext}"
        var savedUri: Uri? = null
        val tmpMp4 = File(app.cacheDir, "anim_dl_${System.currentTimeMillis()}.mp4")
        val tmpWebp = File(app.cacheDir, "anim_dl_${System.currentTimeMillis()}.webp")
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

            val sourceFile = if (format == AnimatedFormat.WEBP) {
                onStep(0.35f, false, "Converting frames to animated WebP…")
                Mp4ToWebpConverter.convert(
                    mp4File = tmpMp4,
                    webpOut = tmpWebp,
                    maxDimension = minOf(maxOf(variant.width, variant.height), 1080),
                    onProgress = { p ->
                        onStep(0.35f + p * 0.55f, false, "Encoding WebP… ${(p * 100).toInt()}%")
                    },
                    isCancelled = isCancelled,
                )
                tmpWebp
            } else {
                tmpMp4
            }

            if (isCancelled()) error("Cancelled")
            onStep(0.92f, false, "Saving $fileName…")
            val scanPaths = mutableListOf<String>()
            for ((tree, dirId) in album.dirs) {
                val newId = SafeWrite.writeStream(
                    resolver = app.contentResolver,
                    tree = tree,
                    dirId = dirId,
                    name = fileName,
                    existingId = album.tracks.firstOrNull { it.dirId == dirId && it.animatedCoverName.equals(fileName, true) }?.animatedCoverId,
                    writer = { out ->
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
                for (t in album.tracks) {
                    if (t.tree == tree && t.dirId == dirId) {
                        t.animatedCoverId = newId
                        t.animatedCoverName = fileName
                        if (fileName.equals("cover.webp", true) && t.staticCoverName.equals("cover.webp", true)) {
                            t.staticCoverId = null
                            t.staticCoverName = null
                            t.staticMediaId = null
                        }
                    }
                }
                if (savedUri == null) savedUri = DocumentsContract.buildDocumentUriUsingTree(tree, newId)
                resolveSavedPath(newId, dirId, fileName)?.let { scanPaths += it }
            }
            indexSavedFiles(app, scanPaths)
            covers.forgetAlbum(album.key)
            return savedUri
        } finally {
            tmpMp4.delete()
            tmpWebp.delete()
        }
    }

    private fun performStaticSave(
        app: Context,
        album: AlbumItem,
        candidate: StaticCoverCandidate,
        quality: StaticQuality,
        format: StaticFormat,
        covers: CoverLoader,
        isCancelled: () -> Boolean,
        onStep: (Float, Boolean, String) -> Unit,
    ): Uri? {
        val fileName = "cover.${format.ext}"
        var savedUri: Uri? = null
        val url = candidate.urlFor(quality)
        val raw = StaticPrefetch.take(url)
            ?: Net.getBytes(url, label = candidate.source.label, isCancelled = isCancelled)
            ?: error("Cover image not found (${candidate.source.label})")
        if (isCancelled()) error("Cancelled")

        onStep(0.65f, false, "Preparing $fileName…")
        val encoded = encodeStaticCover(raw, quality, format)

        if (isCancelled()) error("Cancelled")
        onStep(0.85f, false, "Saving $fileName…")
        val scanPaths = mutableListOf<String>()
        for ((tree, dirId) in album.dirs) {
            val newId = SafeWrite.write(
                resolver = app.contentResolver,
                tree = tree,
                dirId = dirId,
                name = fileName,
                data = encoded,
                existingId = album.tracks.firstOrNull { it.dirId == dirId && it.staticCoverName.equals(fileName, true) }?.staticCoverId,
            )
            for (t in album.tracks) {
                if (t.tree == tree && t.dirId == dirId) {
                    t.staticCoverId = newId
                    t.staticCoverName = fileName
                    t.staticMediaId = null
                    if (fileName.equals("cover.webp", true) && t.animatedCoverName.equals("cover.webp", true)) {
                        t.animatedCoverId = null
                        t.animatedCoverName = null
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

    @Suppress("DEPRECATION")
    private fun encodeStaticCover(raw: ByteArray, quality: StaticQuality, format: StaticFormat): ByteArray {
        val rawFormat = detectImageFormat(raw)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        val targetMax = quality.maxPx
        val needsResize = targetMax != null && maxOf(bounds.outWidth, bounds.outHeight) > targetMax
        if (rawFormat == format && !needsResize) return raw

        val bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: error("Invalid image bytes")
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
