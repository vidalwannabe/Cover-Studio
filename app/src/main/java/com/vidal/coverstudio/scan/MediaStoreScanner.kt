package com.vidal.coverstudio.scan

import android.content.ContentUris
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.vidal.coverstudio.model.MusicFolder
import com.vidal.coverstudio.model.Track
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
        var staticPriority: Int = Int.MAX_VALUE

        var animatedCoverId: String? = null
        var animatedCoverName: String? = null
        var animatedPriority: Int = Int.MAX_VALUE

        var track: Track? = null

        fun resetCovers() {
            staticCoverId = null; staticCoverName = null; staticMediaId = null; staticPriority = Int.MAX_VALUE
            animatedCoverId = null; animatedCoverName = null; animatedPriority = Int.MAX_VALUE
        }
    }

    /** A cover-named image row. [animated] is null for a WebP whose header was not read yet. */
    private class ImageRow(
        val id: Long,
        val docId: String,
        val name: String,
        val nameLower: String,
        val cacheKey: String,
        val buckets: List<Bucket>,
        @Volatile var animated: Boolean?,
    )

    private class VideoRow(val docId: String, val name: String, val nameLower: String, val buckets: List<Bucket>)

    private val webpCacheFile = File(ctx.filesDir, "webp_anim_cache.json")

    private companion object {
        const val WEBP_THREADS = 4
    }

    @Suppress("DEPRECATION")
    fun scan(folders: List<MusicFolder>, onFound: ((Int) -> Unit)? = null): ScannerResult {
        if (folders.isEmpty()) return ScannerResult(emptyList(), emptyMap(), emptyList())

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
        if (bucketsByDir.isNotEmpty()) {
            if (MediaPermissions.hasImages(ctx)) {
                queryCoverImages(bucketsByDir, extRoot, docsRoot, webpCache, imageRows)
            }
            if (MediaPermissions.hasVideo(ctx)) {
                queryCoverVideos(bucketsByDir, extRoot, docsRoot, videoRows)
            }
        }
        // WebP files not in the cache count as static for now, so the list shows right away
        assignCovers(buckets.values, imageRows, videoRows)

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
            )
            t.root = b.rootDocId
            t.setMedia(b.repMedia)
            b.track = t
            tracks += t
        }
        val pending = imageRows.filter { it.animated == null }
        val refine = if (pending.isEmpty()) null else {
            { refineWebp(pending, webpCache, buckets.values, imageRows, videoRows) }
        }
        return ScannerResult(tracks, countsByRoot, emptyList(), refine)
    }

    private fun assignCovers(buckets: Collection<Bucket>, images: List<ImageRow>, videos: List<VideoRow>) {
        for (b in buckets) b.resetCovers()
        for (r in images) {
            if (r.animated == true) {
                val prio = CoverFiles.ANIMATED_COVER_NAMES.indexOf(r.nameLower)
                if (prio < 0) continue
                for (b in r.buckets) {
                    if (prio < b.animatedPriority) {
                        b.animatedPriority = prio
                        b.animatedCoverId = r.docId
                        b.animatedCoverName = r.name
                    }
                }
            } else {
                val prio = CoverFiles.STATIC_COVER_NAMES.indexOf(r.nameLower)
                if (prio < 0) continue
                for (b in r.buckets) {
                    if (prio < b.staticPriority) {
                        b.staticPriority = prio
                        b.staticCoverId = r.docId
                        b.staticCoverName = r.name
                        b.staticMediaId = r.id
                    }
                }
            }
        }
        for (r in videos) {
            val prio = CoverFiles.ANIMATED_COVER_NAMES.indexOf(r.nameLower)
            if (prio < 0) continue
            for (b in r.buckets) {
                if (prio < b.animatedPriority) {
                    b.animatedPriority = prio
                    b.animatedCoverId = r.docId
                    b.animatedCoverName = r.name
                }
            }
        }
    }

    private fun refineWebp(
        pending: List<ImageRow>,
        webpCache: MutableMap<String, Boolean>,
        buckets: Collection<Bucket>,
        images: List<ImageRow>,
        videos: List<VideoRow>,
    ): Boolean {
        val pool = Executors.newFixedThreadPool(WEBP_THREADS) { r ->
            Thread(r, "webp-header").apply { priority = Thread.NORM_PRIORITY - 1 }
        }
        try {
            pending.map { row -> pool.submit { row.animated = checkImageAnimWebp(row.id) } }.forEach { it.get() }
        } finally {
            pool.shutdown()
        }
        synchronized(webpCache) {
            for (row in pending) webpCache[row.cacheKey] = row.animated == true
            saveWebpCache(webpCache)
        }
        if (pending.none { it.animated == true }) return false
        assignCovers(buckets, images, videos)
        var changed = false
        for (b in buckets) {
            val t = b.track ?: continue
            if (t.staticCoverId != b.staticCoverId || t.animatedCoverId != b.animatedCoverId || t.staticMediaId != b.staticMediaId) {
                t.staticCoverId = b.staticCoverId
                t.staticCoverName = b.staticCoverName
                t.staticMediaId = b.staticMediaId
                t.animatedCoverId = b.animatedCoverId
                t.animatedCoverName = b.animatedCoverName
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
                val dirDocId = PathDocMapper.fsPathToDocId(dirPath, extRoot, docsRoot) ?: continue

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
                val docId = PathDocMapper.fsPathToDocId(path, extRoot, docsRoot) ?: "$dirDocId/$fileName"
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
        extRoot: String,
        docsRoot: String,
        webpCache: Map<String, Boolean>,
        out: MutableList<ImageRow>,
    ) {
        val cols = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DATA,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_MODIFIED,
        )
        val placeholders = CoverFiles.STATIC_COVER_NAMES.joinToString(",") { "'$it'" }
        val sel = "LOWER(${MediaStore.Images.Media.DISPLAY_NAME}) IN ($placeholders)"
        val cursor = try {
            ctx.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cols, sel, null, null)
        } catch (_: Exception) {
            null
        } ?: return

        cursor.use { c ->
            val idCol = c.getColumnIndex(MediaStore.Images.Media._ID)
            val dataCol = c.getColumnIndex(MediaStore.Images.Media.DATA)
            val nameCol = c.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
            val modCol = c.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)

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
                val docId = PathDocMapper.fsPathToDocId(path, extRoot, docsRoot) ?: continue
                val ck = "$imgId|$modSec"
                val animated = if (nameLower.endsWith(".webp")) webpCache[ck] else false
                out += ImageRow(imgId, docId, name, nameLower, ck, list, animated)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun queryCoverVideos(
        bucketsByDir: Map<String, List<Bucket>>,
        extRoot: String,
        docsRoot: String,
        out: MutableList<VideoRow>,
    ) {
        val cols = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DATA,
            MediaStore.Video.Media.DISPLAY_NAME,
        )
        val sel = "LOWER(${MediaStore.Video.Media.DISPLAY_NAME}) IN ('cover.mp4','folder.mp4')"
        val cursor = try {
            ctx.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols, sel, null, null)
        } catch (_: Exception) {
            null
        } ?: return

        cursor.use { c ->
            val dataCol = c.getColumnIndex(MediaStore.Video.Media.DATA)
            val nameCol = c.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
            while (c.moveToNext()) {
                val path = c.getString(dataCol) ?: continue
                val slash = path.lastIndexOf('/')
                if (slash <= 0) continue
                val dirLower = path.substring(0, slash).lowercase(Locale.ROOT)
                val list = bucketsByDir[dirLower] ?: continue
                val name = c.getString(nameCol) ?: path.substring(slash + 1)
                val docId = PathDocMapper.fsPathToDocId(path, extRoot, docsRoot) ?: continue
                out += VideoRow(docId, name, name.lowercase(Locale.ROOT), list)
            }
        }
    }

    private fun checkImageAnimWebp(imageId: Long): Boolean = try {
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, imageId)
        ctx.contentResolver.openInputStream(uri)?.use { stream ->
            val buf = ByteArray(32)
            var total = 0
            while (total < buf.size) {
                val n = stream.read(buf, total, buf.size - total)
                if (n <= 0) break
                total += n
            }
            CoverFiles.isAnimatedWebpHeader(buf, total)
        } ?: false
    } catch (_: Exception) {
        false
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
}
