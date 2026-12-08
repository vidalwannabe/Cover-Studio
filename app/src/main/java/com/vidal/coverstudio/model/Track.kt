package com.vidal.coverstudio.model

import android.net.Uri
import java.util.Locale

/** An album-folder entry discovered via MediaStore, carrying cover status and MediaStore tags. */
class Track(
    val tree: Uri,
    val dirId: String,
    @Volatile var docId: String,
    val name: String,
    /** Folder label ("Artist  ·  Album"). */
    val folder: String,
    @Volatile var staticCoverId: String? = null,
    @Volatile var staticCoverName: String? = null,
    @Volatile var animatedCoverId: String? = null,
    @Volatile var animatedCoverName: String? = null,
    @Volatile var mtime: Long = 0,
    val trackCount: Int = 1,
    @Volatile var staticMediaId: Long? = null,
    @Volatile var staticCoverWidth: Int = 0,
    @Volatile var staticCoverHeight: Int = 0,
    @Volatile var animatedCoverWidth: Int = 0,
    @Volatile var animatedCoverHeight: Int = 0,
    @Volatile var animatedCoverCodec: String? = null,
) {
    val coverId: String? get() = staticCoverId
    val hasStaticCover: Boolean get() = staticCoverId != null
    val hasAnimatedCover: Boolean get() = animatedCoverId != null
    val hasAnyCover: Boolean get() = hasStaticCover || hasAnimatedCover
    val staticCoverFormat: String? get() = normalizeFormat(staticCoverName)
    val animatedCoverFormat: String? get() = normalizeFormat(animatedCoverName)

    val base get() = name.substringBeforeLast('.')

    /** Every cover field of a track, to compare or copy them at once. */
    data class CoverFields(
        val staticCoverId: String?,
        val staticCoverName: String?,
        val staticMediaId: Long?,
        val staticCoverWidth: Int,
        val staticCoverHeight: Int,
        val animatedCoverId: String?,
        val animatedCoverName: String?,
        val animatedCoverWidth: Int,
        val animatedCoverHeight: Int,
        val animatedCoverCodec: String?,
    )

    fun coverFields() = CoverFields(
        staticCoverId, staticCoverName, staticMediaId, staticCoverWidth, staticCoverHeight,
        animatedCoverId, animatedCoverName, animatedCoverWidth, animatedCoverHeight, animatedCoverCodec,
    )

    fun applyCoverFields(f: CoverFields) {
        staticCoverId = f.staticCoverId
        staticCoverName = f.staticCoverName
        staticMediaId = f.staticMediaId
        staticCoverWidth = f.staticCoverWidth
        staticCoverHeight = f.staticCoverHeight
        animatedCoverId = f.animatedCoverId
        animatedCoverName = f.animatedCoverName
        animatedCoverWidth = f.animatedCoverWidth
        animatedCoverHeight = f.animatedCoverHeight
        animatedCoverCodec = f.animatedCoverCodec
    }

    fun clearStaticCover() {
        staticCoverId = null
        staticCoverName = null
        staticMediaId = null
        staticCoverWidth = 0
        staticCoverHeight = 0
    }

    fun clearAnimatedCover() {
        animatedCoverId = null
        animatedCoverName = null
        animatedCoverWidth = 0
        animatedCoverHeight = 0
        animatedCoverCodec = null
    }

    data class Media(
        val id: Long,
        val title: String?,
        val artist: String?,
        val albumArtist: String?,
        val album: String?,
        val track: Int?,
        val durationMs: Long?,
    )

    @Volatile var media: Media? = null
        private set

    fun setMedia(m: Media?) {
        if (m == media) return
        media = m
        group = null
        mediaSearchText = null
    }

    private class Group(
        val mediaRef: Media?,
        val albumName: String,
        val artistName: String,
        val albumKey: String,
        val albumSort: String,
        val artistSort: String,
    )

    @Volatile private var group: Group? = null

    private fun group(): Group {
        val m = media
        group?.takeIf { it.mediaRef === m }?.let { return it }
        val folderAlbum = folder.substringAfterLast("  ·  ")
        val folderArtist = if ("  ·  " in folder) folder.substringBefore("  ·  ") else ""
        val tagArt = m?.let { it.albumArtist ?: it.artist }
        val tagAlb = m?.album
        val hasTags = tagArt != null || tagAlb != null
        val artist = tagArt ?: folderArtist
        val album = tagAlb ?: folderAlbum
        val aKey = if (hasTags) "tags|" + norm(artist) + "|" + norm(album) else "$tree|$dirId"
        val g = Group(m, album, artist, aKey, norm(album), norm(artist.ifEmpty { "Unknown artist" }))
        group = g
        return g
    }

    val albumKey get() = group().albumKey
    val albumName get() = group().albumName
    val artistName get() = group().artistName
    val albumSort get() = group().albumSort
    val artistSort get() = group().artistSort

    private class MediaSearch(val mediaRef: Media, val text: String)

    private val fileSearchText by lazy { norm(base + "\n" + folder) }
    @Volatile private var mediaSearchText: MediaSearch? = null
    val searchText: String
        get() {
            val m = media ?: return fileSearchText
            mediaSearchText?.takeIf { it.mediaRef === m }?.let { return it.text }
            val built = buildString {
                append(fileSearchText)
                m.title?.let { append('\n').append(norm(it)) }
                m.artist?.let { append('\n').append(norm(it)) }
                m.albumArtist?.let { append('\n').append(norm(it)) }
                m.album?.let { append('\n').append(norm(it)) }
            }
            mediaSearchText = MediaSearch(m, built)
            return built
        }

    companion object {
        private val MARKS = Regex("\\p{M}")

        fun normalizeFormat(fileName: String?): String? {
            if (fileName.isNullOrBlank()) return null
            val dot = fileName.lastIndexOf('.')
            if (dot < 0 || dot == fileName.lastIndex) return null
            val ext = fileName.substring(dot + 1).trim().lowercase(Locale.ROOT)
            if (ext.isEmpty()) return null
            return if (ext == "jpeg") "jpg" else ext
        }

        fun formatLabel(formatKey: String): String = formatKey.uppercase(Locale.ROOT)

        fun norm(s: String): String {
            val lower = s.lowercase(Locale.ROOT)
            for (i in 0 until lower.length) {
                if (lower[i].code >= 128) {
                    return java.text.Normalizer.normalize(lower, java.text.Normalizer.Form.NFD).replace(MARKS, "")
                }
            }
            return lower
        }
    }
}
