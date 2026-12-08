package com.vidal.coverstudio.scan

import android.content.ContentUris
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.vidal.coverstudio.model.MusicFolder
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.util.AppPrefs
import com.vidal.coverstudio.util.SafeWrite
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONObject

class ScannerResult(
    val tracks: List<Track>,
    val counts: Map<String, Int>,
    val errors: List<String>,
    /**
     * Reads the headers of the cover WebP files not in the cache yet, in parallel, and moves the
     * animated ones to the animated slot of their tracks (in place). Null when nothing is pending.
     * Returns true when any track changed.
     */
    val refine: (() -> Boolean)? = null,
)

/**
 * Fast album & cover scanner backed by 3 MediaStore SQL queries (Audio, Images, Video).
 * Aggregates audio rows directly per album folder in ~100-300 ms with zero recursive SAF IPC.
 */
class MediaStoreScanner(private val ctx: Context) {

    private class Bucket(
        val tree: android.net.Uri,
        val dirId: String,
        val dirLower: String,
        val folderLabel: String,
        val rootDocId: String,
        var trackCount: Int,
        var maxMtimeMs: Long,
        val repDocId: String,
        val repName: String,
        val repMedia: Track.Media,
    ) {
        var staticCoverId: String? = null
        var staticCoverName: String? = null
        var staticMediaId: Long? = null
        var staticCoverWidth: Int = 0
        var staticCoverHeight: Int = 0
        var staticPriority: Int = Int.MAX_VALUE

        var animatedCoverId: String? = null
        var animatedCoverName: String? = null
        var animatedCoverWidth: Int = 0
        var animatedCoverHeight: Int = 0
        var animatedCoverCodec: String? = null
        var animatedPriority: Int = Int.MAX_VALUE

        var track: Track? = null

        fun resetCovers() {
            staticCoverId = null; staticCoverName = null; staticMediaId = null
            staticCoverWidth = 0; staticCoverHeight = 0; staticPriority = Int.MAX_VALUE
            animatedCoverId = null; animatedCoverName = null
            animatedCoverWidth = 0; animatedCoverHeight = 0; animatedCoverCodec = null; animatedPriority = Int.MAX_VALUE
        }
    }

    /** A cover-named image row. [animated] is null for a WebP whose header was not read yet. */
    private class ImageRow(
        val id: Long,
        val name: String,
        val nameLower: String,
        val cacheKey: String,
        val metaKey: String,
        val buckets: List<Bucket>,
        @Volatile var animated: Boolean?,
        @Volatile var width: Int,
        @Volatile var height: Int,
    )

    private class VideoRow(
        val id: Long,
        val name: String,
        val nameLower: String,
        val metaKey: String,
        val buckets: List<Bucket>,
        @Volatile var width: Int,
        @Volatile var height: Int,
        @Volatile var codec: String?,
    )

    private val webpCacheFile = File(ctx.filesDir, "webp_anim_cache.json")
    private val metaCacheFile = File(ctx.filesDir, "cover_meta_cache.json")

    private companion object {
        const val WEBP_THREADS = 4
    }

    @Suppress("DEPRECATION")
    fun scan(folders: List<MusicFolder>, onFound: ((Int) -> Unit)? = null): ScannerResult {
        if (folders.isEmpty()) return ScannerResult(emptyList(), emptyMap(), emptyList())

        val prefs = ctx.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        val staticNames = CoverFiles.staticCoverNames(prefs)
        val animNames = CoverFiles.animatedCoverNames(prefs)

        val extRoot = Environment.getExternalStorageDirectory().absolutePath
        val docsRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS).absolutePath
        val prefixes = PathDocMapper.buildPrefixes(folders, extRoot, docsRoot)
        if (prefixes.isEmpty()) return ScannerResult(emptyList(), emptyMap(), emptyList())

        val buckets = LinkedHashMap<String, Bucket>(512)
        val bucketsByDir = HashMap<String, MutableList<Bucket>>(512)
        val countsByRoot = HashMap<String, Int>(folders.size)

        queryAudio(prefixes, extRoot, docsRoot, buckets, bucketsByDir, countsByRoot, onFound)

        val imageRows = ArrayList<ImageRow>()
        val videoRows = ArrayList<VideoRow>()
        val webpCache = loadWebpCache()
        val metaCache = loadMetaCache()
        if (bucketsByDir.isNotEmpty()) {
            val queryImages = (staticNames + animNames).filter { !it.endsWith(".mp4") }.distinct()
            val queryVideos = animNames.filter { it.endsWith(".mp4") }.distinct()
            if (MediaPermissions.hasImages(ctx) && queryImages.isNotEmpty()) {
                queryCoverImages(bucketsByDir, queryImages, webpCache, metaCache, imageRows)
            }
            if (MediaPermissions.hasVideo(ctx) && queryVideos.isNotEmpty()) {
                queryCoverVideos(bucketsByDir, queryVideos, metaCache, videoRows)
            }
        }
        // WebP files not in the cache count as static for now, so the list shows right away
        assignCovers(buckets.values, imageRows, videoRows, staticNames, animNames)

        val tracks = ArrayList<Track>(buckets.size)
        for (b in buckets.values) {
            val t = Track(
                tree = b.tree,
                dirId = b.dirId,
                docId = b.repDocId,
                name = b.repName,
                folder = b.folderLabel,
                staticCoverId = b.staticCoverId,
                staticCoverName = b.staticCoverName,
                animatedCoverId = b.animatedCoverId,
                animatedCoverName = b.animatedCoverName,
                mtime = b.maxMtimeMs,
                trackCount = b.trackCount,
                staticMediaId = b.staticMediaId,
                staticCoverWidth = b.staticCoverWidth,
                staticCoverHeight = b.staticCoverHeight,
                animatedCoverWidth = b.animatedCoverWidth,
                animatedCoverHeight = b.animatedCoverHeight,
                animatedCoverCodec = b.animatedCoverCodec,
            )
            t.root = b.rootDocId
            t.setMedia(b.repMedia)
            b.track = t
            tracks += t
        }
        val pendingWebp = imageRows.filter { it.animated == null }
        val pendingImgMeta = imageRows.filter { it.width <= 0 || it.height <= 0 }
        val pendingVidMeta = videoRows.filter { it.width <= 0 || it.height <= 0 || it.codec == null }
        val refine = if (pendingWebp.isEmpty() && pendingImgMeta.isEmpty() && pendingVidMeta.isEmpty()) null else {
            {
                refineCovers(
                    pendingWebp = pendingWebp,
                    pendingImgMeta = pendingImgMeta,
                    pendingVidMeta = pendingVidMeta,
                    webpCache = webpCache,
                    metaCache = metaCache,
                    buckets = buckets.values,
                    images = imageRows,
                    videos = videoRows,
                    staticNames = staticNames,
                    animNames = animNames,
                )
            }
        }
        return ScannerResult(tracks, countsByRoot, emptyList(), refine)
    }

    private fun assignCovers(
        buckets: Collection<Bucket>,
        images: List<ImageRow>,
        videos: List<VideoRow>,
        staticNames: List<String>,
        animNames: List<String>,
    ) {
        for (b in buckets) b.resetCovers()
        for (r in images) {
            if (r.animated == true) {
                val prio = animNames.indexOf(r.nameLower)
                if (prio < 0) continue
                for (b in r.buckets) {
                    if (prio < b.animatedPriority) {
                        b.animatedPriority = prio
                        b.animatedCoverId = "${b.dirId}/${r.name}"
                        b.animatedCoverName = r.name
                        b.animatedCoverWidth = r.width
                        b.animatedCoverHeight = r.height
                        b.animatedCoverCodec = null
                    }
                }
            } else {
                val prio = staticNames.indexOf(r.nameLower)
                if (prio < 0) continue
                for (b in r.buckets) {
                    if (prio < b.staticPriority) {
                        b.staticPriority = prio
                        b.staticCoverId = "${b.dirId}/${r.name}"
                        b.staticCoverName = r.name
                        b.staticMediaId = r.id
                        b.staticCoverWidth = r.width
                        b.staticCoverHeight = r.height
                    }
                }
            }
        }
        for (r in videos) {
            val prio = animNames.indexOf(r.nameLower)
            if (prio < 0) continue
            for (b in r.buckets) {
                if (prio < b.animatedPriority) {
                    b.animatedPriority = prio
                    b.animatedCoverId = "${b.dirId}/${r.name}"
                    b.animatedCoverName = r.name
                    b.animatedCoverWidth = r.width
                    b.animatedCoverHeight = r.height
                    b.animatedCoverCodec = r.codec
                }
            }
        }
    }

    private fun refineCovers(
        pendingWebp: List<ImageRow>,
        pendingImgMeta: List<ImageRow>,
        pendingVidMeta: List<VideoRow>,
        webpCache: MutableMap<String, Boolean>,
        metaCache: MutableMap<String, CoverMeta>,
        buckets: Collection<Bucket>,
        images: List<ImageRow>,
        videos: List<VideoRow>,
        staticNames: List<String>,
        animNames: List<String>,
    ): Boolean {
        val pool = Executors.newFixedThreadPool(WEBP_THREADS) { r ->
            Thread(r, "cover-refine").apply { priority = Thread.NORM_PRIORITY - 1 }
        }
        try {
            val tasks = ArrayList<java.util.concurrent.Future<*>>(pendingWebp.size + pendingImgMeta.size + pendingVidMeta.size)
            for (row in pendingWebp) {
                tasks += pool.submit { row.animated = checkImageAnimWebp(row.id) }
            }
            for (row in pendingImgMeta) {
                tasks += pool.submit {
                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, row.id)
                    val m = CoverMetadata.probeImage(ctx.contentResolver, uri)
                    if (m.width > 0 && m.height > 0) {
                        row.width = m.width
                        row.height = m.height
                    }
                }
            }
            for (row in pendingVidMeta) {
                tasks += pool.submit {
                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, row.id)
                    val m = CoverMetadata.probeVideo(ctx, uri)
                    if (m.width > 0 && m.height > 0) {
                        row.width = m.width
                        row.height = m.height
                    }
                    if (!m.codec.isNullOrBlank()) {
                        row.codec = m.codec
                    }
                }
            }
            tasks.forEach { it.get() }
        } finally {
            pool.shutdown()
        }
        if (pendingWebp.isNotEmpty()) {
            synchronized(webpCache) {
                for (row in pendingWebp) webpCache[row.cacheKey] = row.animated == true
                saveWebpCache(webpCache)
            }
        }
        if (pendingImgMeta.isNotEmpty() || pendingVidMeta.isNotEmpty()) {
            synchronized(metaCache) {
                for (row in pendingImgMeta) {
                    if (row.width > 0 && row.height > 0) {
                        metaCache[row.metaKey] = CoverMeta(row.width, row.height)
                    }
                }
                for (row in pendingVidMeta) {
                    if (row.width > 0 && row.height > 0 || !row.codec.isNullOrBlank()) {
                        metaCache[row.metaKey] = CoverMeta(row.width, row.height, row.codec)
                    }
                }
                saveMetaCache(metaCache)
            }
        }
        assignCovers(buckets, images, videos, staticNames, animNames)
        var changed = false
        for (b in buckets) {
            val t = b.track ?: continue
            if (t.staticCoverId != b.staticCoverId ||
                t.staticCoverName != b.staticCoverName ||
                t.staticMediaId != b.staticMediaId ||
                t.staticCoverWidth != b.staticCoverWidth ||
                t.staticCoverHeight != b.staticCoverHeight ||
                t.animatedCoverId != b.animatedCoverId ||
                t.animatedCoverName != b.animatedCoverName ||
                t.animatedCoverWidth != b.animatedCoverWidth ||
                t.animatedCoverHeight != b.animatedCoverHeight ||
                t.animatedCoverCodec != b.animatedCoverCodec
            ) {
                t.staticCoverId = b.staticCoverId
                t.staticCoverName = b.staticCoverName
                t.staticMediaId = b.staticMediaId
                t.staticCoverWidth = b.staticCoverWidth
                t.staticCoverHeight = b.staticCoverHeight
                t.animatedCoverId = b.animatedCoverId
                t.animatedCoverName = b.animatedCoverName
                t.animatedCoverWidth = b.animatedCoverWidth
                t.animatedCoverHeight = b.animatedCoverHeight
                t.animatedCoverCodec = b.animatedCoverCodec
                changed = true
            }
        }
        return changed
    }

    private fun cleanTag(s: String?): String? =
        s?.trim()?.takeIf { it.isNotEmpty() && it != MediaStore.UNKNOWN_STRING }

    @Suppress("DEPRECATION")
    private fun queryAudio(
        prefixes: List<FolderPrefix>,
        extRoot: String,
        docsRoot: String,
        buckets: MutableMap<String, Bucket>,
        bucketsByDir: MutableMap<String, MutableList<Bucket>>,
        countsByRoot: MutableMap<String, Int>,
        onFound: ((Int) -> Unit)?,
    ) {
        val base = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DATA,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_MODIFIED,
        )
        val cursor = try {
            ctx.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, base + "album_artist", null, null, null)
        } catch (_: Exception) {
            ctx.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, base, null, null, null)
        } ?: return

        var totalMatched = 0
        cursor.use { c ->
            val idCol = c.getColumnIndex(MediaStore.Audio.Media._ID)
            val dataCol = c.getColumnIndex(MediaStore.Audio.Media.DATA)
            val titleCol = c.getColumnIndex(MediaStore.Audio.Media.TITLE)
            val artistCol = c.getColumnIndex(MediaStore.Audio.Media.ARTIST)
            val albumCol = c.getColumnIndex(MediaStore.Audio.Media.ALBUM)
            val trackCol = c.getColumnIndex(MediaStore.Audio.Media.TRACK)
            val durationCol = c.getColumnIndex(MediaStore.Audio.Media.DURATION)
            val modCol = c.getColumnIndex(MediaStore.Audio.Media.DATE_MODIFIED)
            val albumArtistCol = c.getColumnIndex("album_artist")

            while (c.moveToNext()) {
                val path = c.getString(dataCol) ?: continue
                val slash = path.lastIndexOf('/')
                if (slash <= 0) continue
                val fileName = path.substring(slash + 1)
                if (!AudioExt.isAudio(fileName)) continue
                val dirPath = path.substring(0, slash)
                val prefix = PathDocMapper.matchFolder(dirPath, prefixes) ?: continue
                val preferHome = prefix.folder.docId.startsWith("home:", ignoreCase = true)
                val dirDocId = PathDocMapper.fsPathToDocId(dirPath, extRoot, docsRoot, preferHome) ?: continue

                totalMatched++
                if (totalMatched == 1 || totalMatched % 200 == 0) {
                    onFound?.invoke(totalMatched)
                }
                countsByRoot[prefix.folder.docId] = (countsByRoot[prefix.folder.docId] ?: 0) + 1

                val artistVal = cleanTag(c.getString(artistCol))
                val albumArtistVal = if (albumArtistCol >= 0) cleanTag(c.getString(albumArtistCol)) else null
                val albumVal = cleanTag(c.getString(albumCol))
                val mtimeMs = if (c.isNull(modCol)) 0L else c.getLong(modCol) * 1000L

                val dirLower = dirPath.lowercase(Locale.ROOT)
                val tagArt = albumArtistVal ?: artistVal ?: ""
                val tagAlb = albumVal ?: ""
                val bucketKey = "$dirLower|${Track.norm(tagArt)}|${Track.norm(tagAlb)}"

                val existing = buckets[bucketKey]
                if (existing != null) {
                    existing.trackCount++
                    if (mtimeMs > existing.maxMtimeMs) existing.maxMtimeMs = mtimeMs
                    continue
                }

                val trackVal = if (c.isNull(trackCol)) null else c.getInt(trackCol).takeIf { it > 0 }
                val fileBase = fileName.substringBeforeLast('.')
                val hasOtherTags = artistVal != null || albumArtistVal != null || albumVal != null || trackVal != null
                val media = Track.Media(
                    id = c.getLong(idCol),
                    title = cleanTag(c.getString(titleCol))?.takeIf { hasOtherTags || it != fileBase },
                    artist = artistVal,
                    albumArtist = albumArtistVal,
                    album = albumVal,
                    track = trackVal,
                    durationMs = if (c.isNull(durationCol)) null else c.getLong(durationCol).takeIf { it > 0 },
                )
                val docId = PathDocMapper.fsPathToDocId(path, extRoot, docsRoot, preferHome) ?: "$dirDocId/$fileName"
                val label = PathDocMapper.folderLabel(dirPath, prefix)
                val b = Bucket(
                    tree = prefix.folder.tree,
                    dirId = dirDocId,
                    dirLower = dirLower,
                    folderLabel = label,
                    rootDocId = prefix.folder.docId,
                    trackCount = 1,
                    maxMtimeMs = mtimeMs,
                    repDocId = docId,
                    repName = fileName,
                    repMedia = media,
                )
                buckets[bucketKey] = b
                bucketsByDir.getOrPut(dirLower) { mutableListOf() }.add(b)
            }
        }
        onFound?.invoke(totalMatched)
    }

    @Suppress("DEPRECATION")
    private fun queryCoverImages(
        bucketsByDir: Map<String, List<Bucket>>,
        names: List<String>,
        webpCache: Map<String, Boolean>,
        metaCache: Map<String, CoverMeta>,
        out: MutableList<ImageRow>,
    ) {
        val cols = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATA,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_MODIFIED,
            MediaStore.Images.Media.WIDTH,
            MediaStore.Images.Media.HEIGHT,
        )
        val placeholders = names.joinToString(",") { "?" }
        val sel = "LOWER(${MediaStore.Images.Media.DISPLAY_NAME}) IN ($placeholders)"
        val args = names.toTypedArray()
        val cursor = try {
            ctx.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, sel, args, null)
        } catch (_: Exception) {
            null
        } ?: return

        cursor.use { c ->
            val idCol = c.getColumnIndex(MediaStore.Images.Media._ID)
            val dataCol = c.getColumnIndex(MediaStore.Images.Media.DATA)
            val nameCol = c.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
            val modCol = c.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
            val wCol = c.getColumnIndex(MediaStore.Images.Media.WIDTH)
            val hCol = c.getColumnIndex(MediaStore.Images.Media.HEIGHT)

            while (c.moveToNext()) {
                val path = c.getString(dataCol) ?: continue
                val slash = path.lastIndexOf('/')
                if (slash <= 0) continue
                val dirLower = path.substring(0, slash).lowercase(Locale.ROOT)
                val list = bucketsByDir[dirLower] ?: continue

                val imgId = c.getLong(idCol)
                val name = c.getString(nameCol) ?: path.substring(slash + 1)
                val nameLower = name.lowercase(Locale.ROOT)
                val modSec = if (c.isNull(modCol)) 0L else c.getLong(modCol)
                val ck = "$imgId|$modSec"
                val mk = "i|$ck"
                val msW = if (wCol >= 0 && !c.isNull(wCol)) c.getInt(wCol).coerceAtLeast(0) else 0
                val msH = if (hCol >= 0 && !c.isNull(hCol)) c.getInt(hCol).coerceAtLeast(0) else 0
                val cachedMeta = if (msW <= 0 || msH <= 0) metaCache[mk] else null
                val w = if (msW > 0) msW else (cachedMeta?.width ?: 0)
                val h = if (msH > 0) msH else (cachedMeta?.height ?: 0)
                val animated = if (nameLower.endsWith(".webp")) webpCache[ck] else false
                out += ImageRow(imgId, name, nameLower, ck, mk, list, animated, w, h)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun queryCoverVideos(
        bucketsByDir: Map<String, List<Bucket>>,
        names: List<String>,
        metaCache: Map<String, CoverMeta>,
        out: MutableList<VideoRow>,
    ) {
        val cols = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_MODIFIED,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
        )
        val placeholders = names.joinToString(",") { "?" }
        val sel = "LOWER(${MediaStore.Video.Media.DISPLAY_NAME}) IN ($placeholders)"
        val args = names.toTypedArray()
        val cursor = try {
            ctx.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols, sel, args, null)
        } catch (_: Exception) {
            null
        } ?: return

        cursor.use { c ->
            val idCol = c.getColumnIndex(MediaStore.Video.Media._ID)
            val dataCol = c.getColumnIndex(MediaStore.Video.Media.DATA)
            val nameCol = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
            val modCol = c.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
            val wCol = c.getColumnIndex(MediaStore.Video.Media.WIDTH)
            val hCol = c.getColumnIndex(MediaStore.Video.Media.HEIGHT)
            while (c.moveToNext()) {
                val path = c.getString(dataCol) ?: continue
                val slash = path.lastIndexOf('/')
                if (slash <= 0) continue
                val dirLower = path.substring(0, slash).lowercase(Locale.ROOT)
                val list = bucketsByDir[dirLower] ?: continue
                val vidId = c.getLong(idCol)
                val name = c.getString(nameCol) ?: path.substring(slash + 1)
                val modSec = if (modCol >= 0 && !c.isNull(modCol)) c.getLong(modCol) else 0L
                val mk = "v|$vidId|$modSec"
                val cachedMeta = metaCache[mk]
                val msW = if (wCol >= 0 && !c.isNull(wCol)) c.getInt(wCol).coerceAtLeast(0) else 0
                val msH = if (hCol >= 0 && !c.isNull(hCol)) c.getInt(hCol).coerceAtLeast(0) else 0
                val w = if (msW > 0) msW else (cachedMeta?.width ?: 0)
                val h = if (msH > 0) msH else (cachedMeta?.height ?: 0)
                out += VideoRow(vidId, name, name.lowercase(Locale.ROOT), mk, list, w, h, cachedMeta?.codec)
            }
        }
    }

    private fun checkImageAnimWebp(imageId: Long): Boolean {
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, imageId)
        return CoverFiles.isAnimatedWebp(ctx.contentResolver, uri)
    }

    private fun loadWebpCache(): MutableMap<String, Boolean> {
        if (!webpCacheFile.isFile) return HashMap()
        return try {
            val o = JSONObject(webpCacheFile.readText())
            val out = HashMap<String, Boolean>(o.length())
            for (k in o.keys()) out[k] = o.optBoolean(k, false)
            out
        } catch (_: Exception) {
            HashMap()
        }
    }

    private fun saveWebpCache(map: Map<String, Boolean>) {
        try {
            val o = JSONObject()
            for ((k, v) in map) o.put(k, v)
            SafeWrite.writeLocal(webpCacheFile) { it.writeText(o.toString()) }
        } catch (_: Exception) { }
    }

    private fun loadMetaCache(): MutableMap<String, CoverMeta> {
        if (!metaCacheFile.isFile) return HashMap()
        return try {
            val o = JSONObject(metaCacheFile.readText())
            val out = HashMap<String, CoverMeta>(o.length())
            for (k in o.keys()) {
                val entry = o.optJSONObject(k) ?: continue
                out[k] = CoverMeta(
                    width = entry.optInt("w", 0).coerceAtLeast(0),
                    height = entry.optInt("h", 0).coerceAtLeast(0),
                    codec = entry.optString("c", "").takeIf { it.isNotEmpty() },
                )
            }
            out
        } catch (_: Exception) {
            HashMap()
        }
    }

    private fun saveMetaCache(map: Map<String, CoverMeta>) {
        try {
            val o = JSONObject()
            for ((k, m) in map) {
                val entry = JSONObject()
                    .put("w", m.width)
                    .put("h", m.height)
                if (!m.codec.isNullOrBlank()) entry.put("c", m.codec)
                o.put(k, entry)
            }
            SafeWrite.writeLocal(metaCacheFile) { it.writeText(o.toString()) }
        } catch (_: Exception) { }
    }
}
