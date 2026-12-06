package com.vidal.coverstudio.model

import android.net.Uri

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
) {
    var root: String = ""

    val coverId: String? get() = staticCoverId
    val hasStaticCover: Boolean get() = staticCoverId != null
    val hasAnimatedCover: Boolean get() = animatedCoverId != null
    val hasAnyCover: Boolean get() = hasStaticCover || hasAnimatedCover
    val hasAnimatedMp4: Boolean get() = animatedCoverName?.endsWith(".mp4", ignoreCase = true) == true
    val hasAnimatedWebp: Boolean get() = animatedCoverName?.endsWith(".webp", ignoreCase = true) == true

    val base get() = name.substringBeforeLast('.')
    val key by lazy { "$tree|$docId" }

    data class Media(
        val id: Long,
        val title: String?,
        val artist: String?,
        val albumArtist: String?,
        val album: String?,
        val track: Int?,
        val durationMs: Long?,
    ) {
        val disc get() = track?.let { it / 1000 }
        val number get() = track?.let { it % 1000 }?.takeIf { it > 0 }
    }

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

        fun norm(s: String): String {
            for (i in 0 until s.length) {
                if (s[i].code >= 128) {
                    return java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(MARKS, "")
                }
            }
            return s.lowercase()
        }
    }
}
