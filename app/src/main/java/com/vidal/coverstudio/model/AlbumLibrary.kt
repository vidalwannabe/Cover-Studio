package com.vidal.coverstudio.model

import com.vidal.coverstudio.cover.AnimatedAvailability
import android.net.Uri

data class AlbumItem(
    val key: String,
    val albumName: String,
    val artistName: String,
    val tracks: List<Track>,
    val dirs: List<Pair<Uri, String>>,
    val representative: Track,
    val hasStaticCover: Boolean,
    val hasAnimatedCover: Boolean,
    val staticCoverName: String?,
    val animatedCoverName: String?,
    val existingFileNames: Set<String>,
) {
    val hasAnyCover: Boolean get() = hasStaticCover || hasAnimatedCover
}

/**
 * Grouping, filtering, sorting, and search ranking for albums.
 * Filter chip counts are computed per album so numbers match the album list directly.
 */
class AlbumLibrary {

    sealed class Row {
        abstract val stableKey: String

        class Group(
            val key: String,
            val tracks: List<Track>,
            val depth: Int,
            val artist: Boolean,
            val parent: String?,
            val shown: List<Track>,
            val open: Boolean,
        ) : Row() {
            override val stableKey get() = "g:$key"
        }
    }

    class GroupNode(
        val row: Row.Group,
        val children: List<GroupNode>,
    )

    @Volatile var filter: Filter = Filter.ALL
        private set
    @Volatile var multi: List<Filter> = emptyList()
        private set
    /** "None of": the list shows albums that match none of the selected chips, instead of all of them. */
    @Volatile var noneOf: Boolean = false
        private set
    @Volatile private var multiGrouped: List<List<Filter>> = emptyList()
    @Volatile var query: String = ""
        private set
    @Volatile private var normQuery: String = ""
    @Volatile var sort: Sort = Sort.ALBUM
        private set
    @Volatile var ascending: Boolean = true
        private set
    @Volatile var groupByArtist: Boolean = false
        private set

    private val lock = Any()

    private class ViewSnap(
        val effectiveSort: Sort,
        val narrowed: Boolean,
    )

    @Volatile private var viewSnap = ViewSnap(Sort.ALBUM, false)

    private fun refreshSnapLocked() {
        val effSort = if (groupByArtist && sort == Sort.ARTIST) Sort.ALBUM else sort
        val isNarrowed = filter.key != Filter.ALL.key || multi.isNotEmpty() || normQuery.isNotEmpty()
        viewSnap = ViewSnap(effSort, isNarrowed)
    }

    val effectiveSort: Sort get() = viewSnap.effectiveSort
    val narrowed: Boolean get() = viewSnap.narrowed

    private val expanded = mutableSetOf<String>()
    private val searchClosed = mutableSetOf<String>()

    private var groupsKey: List<Any?>? = null
    private var albumGroups: List<Map.Entry<String, List<Track>>> = emptyList()
    private var artistGroups: List<Pair<Map.Entry<String, List<Track>>, List<Map.Entry<String, List<Track>>>>> = emptyList()
    private var version = 0

    fun invalidate() = synchronized(lock) { version++ }

    fun isOpen(key: String): Boolean = synchronized(lock) {
        if (query.isEmpty()) key in expanded else key !in searchClosed
    }

    fun toggleOpen(key: String): Boolean = synchronized(lock) {
        val opening = !isOpen(key)
        if (query.isEmpty()) {
            if (opening) expanded += key else expanded.remove(key)
        } else {
            if (opening) searchClosed.remove(key) else searchClosed += key
        }
        opening
    }

    fun toggleOpenInTree(current: List<GroupNode>, key: String): Pair<Boolean, List<GroupNode>> = synchronized(lock) {
        val opened = toggleOpen(key)
        val updated = current.map { node ->
            if (node.row.key == key) {
                val r = node.row
                GroupNode(Row.Group(r.key, r.tracks, r.depth, r.artist, r.parent, r.shown, opened), node.children)
            } else {
                node
            }
        }
        opened to updated
    }

    fun updateQuery(v: String): Boolean = synchronized(lock) {
        val t = v.trim()
        if (t == query) return@synchronized false
        query = t
        normQuery = Track.norm(t)
        searchClosed.clear()
        refreshSnapLocked()
        true
    }

    fun setFilters(f: Filter, m: List<Filter>): Boolean = synchronized(lock) {
        if (f.key == filter.key && m.map { it.key } == multi.map { it.key }) return@synchronized false
        filter = f
        multi = m
        if (m.isEmpty()) noneOf = false
        multiGrouped = if (m.isEmpty()) emptyList() else m.groupBy { it.group }.values.map { it.toList() }
        refreshSnapLocked()
        true
    }

    fun setNoneOf(v: Boolean): Boolean = synchronized(lock) {
        if (v == noneOf || (v && multi.isEmpty())) return@synchronized false
        noneOf = v
        refreshSnapLocked()
        true
    }

    fun setSort(s: Sort, asc: Boolean): Boolean = synchronized(lock) {
        if (s == sort && asc == ascending) return@synchronized false
        sort = s
        ascending = asc
        refreshSnapLocked()
        true
    }

    fun updateGroupByArtist(v: Boolean): Boolean = synchronized(lock) {
        if (v == groupByArtist) return@synchronized false
        groupByArtist = v
        version++
        refreshSnapLocked()
        true
    }

    fun syncGroupByArtist(v: Boolean) = synchronized(lock) {
        groupByArtist = v
        version++
        refreshSnapLocked()
    }

    private fun matchesQueryAlbumLocked(tracks: List<Track>): Boolean =
        normQuery.isEmpty() || tracks.any { it.searchText.contains(normQuery) }

    private fun matchesFilterAlbumLocked(tracks: List<Track>): Boolean {
        val g = multiGrouped
        if (g.isEmpty()) return filter.testAlbum(tracks)
        if (noneOf) return multi.none { it.testAlbum(tracks) }
        return g.all { group -> group.any { it.testAlbum(tracks) } }
    }

    private fun matchesAlbumLocked(tracks: List<Track>): Boolean =
        matchesQueryAlbumLocked(tracks) && matchesFilterAlbumLocked(tracks)

    fun counts(all: List<Track>, filters: List<Filter>): IntArray = synchronized(lock) {
        countsLocked(all, filters)
    }

    /**
     * Album count per chip. With chips selected, each stackable chip counts the albums the list
     * would show if it were added, so the numbers follow the selection; All, Any cover and
     * Missing replace the selection and keep counting the whole library. In "None of" mode a
     * chip counts the albums left if it were excluded too.
     */
    private fun countsLocked(all: List<Track>, filters: List<Filter>): IntArray {
        val out = IntArray(filters.size)
        val byAlbum = all.groupBy { it.albumKey }
        val hasQuery = normQuery.isNotEmpty()
        val groups = multiGrouped
        val groupKeys = groups.map { it.first().group }
        val groupIndex = groupKeys.withIndex().associate { it.value to it.index }
        val passes = BooleanArray(groups.size)
        val none = noneOf && groups.isNotEmpty()
        val chosen = multi
        for (tracks in byAlbum.values) {
            if (hasQuery && !matchesQueryAlbumLocked(tracks)) continue
            if (none) {
                val left = chosen.none { it.testAlbum(tracks) }
                for (i in filters.indices) {
                    val f = filters[i]
                    val match = if (f.exclusive) f.testAlbum(tracks) else left && !f.testAlbum(tracks)
                    if (match) out[i]++
                }
                continue
            }
            var failed = 0
            var failedAt = -1
            for (g in groups.indices) {
                passes[g] = groups[g].any { it.testAlbum(tracks) }
                if (!passes[g]) { failed++; failedAt = g }
            }
            for (i in filters.indices) {
                val f = filters[i]
                val match = if (f.exclusive || groups.isEmpty()) {
                    f.testAlbum(tracks)
                } else {
                    val own = groupIndex[f.group]
                    when {
                        // Adding f widens its own group: only the other groups must pass
                        own != null -> (failed == 0 || (failed == 1 && failedAt == own)) && (passes[own] || f.testAlbum(tracks))
                        else -> failed == 0 && f.testAlbum(tracks)
                    }
                }
                if (match) out[i]++
            }
        }
        return out
    }

    fun artistOf(t: Track) = t.artistName.ifEmpty { "Unknown artist" }

    private fun sorted(groups: Map<String, List<Track>>, name: (List<Track>) -> String): List<Map.Entry<String, List<Track>>> {
        class Keyed(val e: Map.Entry<String, List<Track>>, val name: String, val primary: Comparable<*>)
        val keyed = groups.entries.map { e ->
            val g = e.value
            Keyed(
                e,
                name(g),
                when (effectiveSort) {
                    Sort.ALBUM -> name(g)
                    Sort.ARTIST -> g.first().artistSort
                    Sort.MODIFIED -> g.maxOf { it.mtime }
                },
            )
        }
        @Suppress("UNCHECKED_CAST")
        val byPrimary = Comparator<Keyed> { a, b -> (a.primary as Comparable<Any>).compareTo(b.primary) }
        val byName = compareBy<Keyed> { it.name }
        return keyed.sortedWith((if (ascending) byPrimary else byPrimary.reversed()).then(byName)).map { it.e }
    }

    private fun albumsOf(tracks: List<Track>): List<Map.Entry<String, List<Track>>> =
        sorted(tracks.groupBy { it.albumKey }) { it.first().albumSort }

    private fun regroup(all: List<Track>) {
        val key = listOf(version, all.size, all.firstOrNull()?.let { System.identityHashCode(it) }, all.lastOrNull()?.let { System.identityHashCode(it) }, effectiveSort, ascending, groupByArtist)
        if (key == groupsKey) return
        groupsKey = key
        if (groupByArtist) {
            artistGroups = sorted(all.groupBy { "artist:" + it.artistSort }) { it.first().artistSort }.map { it to albumsOf(it.value) }
            albumGroups = emptyList()
        } else {
            albumGroups = albumsOf(all)
            artistGroups = emptyList()
        }
    }

    fun leadTracks(all: List<Track>, n: Int): List<Track> = synchronized(lock) {
        regroup(all)
        if (groupByArtist) {
            searchRanked().asSequence()
                .mapNotNull { (_, albumsInside) ->
                    albumRanked(albumsInside).asSequence()
                        .filter { (_, songs) -> matchesAlbumLocked(songs) }
                        .mapNotNull { (_, songs) -> songs.firstOrNull() }
                        .firstOrNull()
                }
                .take(n)
                .toList()
        } else {
            albumGroups.asSequence()
                .filter { (_, songs) -> matchesAlbumLocked(songs) }
                .mapNotNull { (_, songs) -> songs.firstOrNull() }
                .take(n)
                .toList()
        }
    }

    private fun searchRanked() = if (normQuery.isEmpty()) artistGroups else artistGroups.sortedBy { (artist, albumsInside) ->
        when {
            artist.value.first().artistSort.contains(normQuery) -> 0
            albumsInside.any { it.value.first().albumSort.contains(normQuery) } -> 1
            else -> 2
        }
    }

    fun buildTree(all: List<Track>): List<GroupNode> = synchronized(lock) { buildTreeLocked(all) }

    fun buildTreeAndCounts(all: List<Track>, filters: List<Filter>): Pair<List<GroupNode>, IntArray> = synchronized(lock) {
        buildTreeLocked(all) to countsLocked(all, filters)
    }

    private fun buildTreeLocked(all: List<Track>): List<GroupNode> {
        regroup(all)
        val hasQuery = normQuery.isNotEmpty()
        fun albumNodes(groups: List<Map.Entry<String, List<Track>>>, depth: Int, parent: String?): List<GroupNode> {
            val out = ArrayList<GroupNode>(groups.size)
            for ((key, group) in groups) {
                if (!matchesAlbumLocked(group)) continue
                val row = Row.Group(key, group, depth, artist = false, parent = parent, shown = group, open = false)
                out += GroupNode(row, emptyList())
            }
            return out
        }
        if (!groupByArtist) return albumNodes(albumGroups, 0, null)
        val out = ArrayList<Pair<Int, GroupNode>>(artistGroups.size)
        for ((artist, albumsInside) in artistGroups) {
            val (key, group) = artist
            val matchedAlbums = ArrayList<GroupNode>(albumsInside.size)
            val artistShown = ArrayList<Track>(group.size)
            for ((albumKey, albumGroup) in albumsInside) {
                if (!matchesAlbumLocked(albumGroup)) continue
                artistShown.addAll(albumGroup)
                val albumRow = Row.Group(albumKey, albumGroup, 1, artist = false, parent = key, shown = albumGroup, open = false)
                matchedAlbums += GroupNode(albumRow, emptyList())
            }
            if (matchedAlbums.isEmpty()) continue
            val finalAlbums = if (hasQuery) {
                matchedAlbums.sortedBy { if (it.row.tracks.first().albumSort.contains(normQuery)) 0 else 1 }
            } else {
                matchedAlbums
            }
            val rank = if (!hasQuery) {
                0
            } else {
                when {
                    group.first().artistSort.contains(normQuery) -> 0
                    matchedAlbums.any { it.row.tracks.first().albumSort.contains(normQuery) } -> 1
                    else -> 2
                }
            }
            val row = Row.Group(key, group, 0, artist = true, parent = null, shown = artistShown, open = isOpen(key))
            out += rank to GroupNode(row, finalAlbums)
        }
        return if (hasQuery) out.sortedBy { it.first }.map { it.second } else out.map { it.second }
    }

    private fun albumRanked(albums: List<Map.Entry<String, List<Track>>>) =
        if (normQuery.isEmpty()) albums else albums.sortedBy { if (it.value.first().albumSort.contains(normQuery)) 0 else 1 }

    companion object {
        /** Every album of [all], ignoring chips and search. */
        fun allAlbums(all: List<Track>): List<AlbumItem> =
            all.groupBy { it.albumKey }.map { (key, tracks) ->
                toAlbumItem(Row.Group(key, tracks, 0, artist = false, parent = null, shown = tracks, open = false))
            }

        fun visibleAlbums(tree: List<GroupNode>): List<AlbumItem> {
            val out = ArrayList<AlbumItem>(tree.size)
            for (n in tree) {
                if (n.row.artist) {
                    for (c in n.children) out += toAlbumItem(c.row)
                } else {
                    out += toAlbumItem(n.row)
                }
            }
            return out
        }

        fun toAlbumItem(row: Row.Group): AlbumItem {
            val first = row.tracks.first()
            val dirs = row.tracks.map { it.tree to it.dirId }.distinct()
            val staticName = row.tracks.firstNotNullOfOrNull { it.staticCoverName }
            val animatedName = row.tracks.firstNotNullOfOrNull { it.animatedCoverName }
            val existing = buildSet {
                for (t in row.tracks) {
                    t.staticCoverName?.let { add(it.lowercase()) }
                    t.animatedCoverName?.let { add(it.lowercase()) }
                }
            }
            return AlbumItem(
                key = row.key,
                albumName = first.albumName,
                artistName = first.artistName,
                tracks = row.tracks,
                dirs = dirs,
                representative = first,
                hasStaticCover = row.tracks.any { it.hasStaticCover },
                hasAnimatedCover = row.tracks.any { it.hasAnimatedCover },
                staticCoverName = staticName,
                animatedCoverName = animatedName,
                existingFileNames = existing,
            )
        }
    }
}

/**
 * A chip of the library list. Chips stack: an album must match every selected chip, so
 * Animated + Static lists only albums with both. Chips that share a [group] (the music
 * folders) are alternatives, and an album matches when it is in any of them.
 */
class Filter(
    val key: String,
    val label: String,
    val hideEmpty: Boolean = false,
    val group: String = key,
    val testAlbum: (List<Track>) -> Boolean,
) {
    val exclusive get() = key == "all" || key == "with" || key == "missing"

    companion object {
        val ALL = Filter("all", "All") { true }
        val WITH_COVER = Filter("with", "Any cover", hideEmpty = true) { tracks -> tracks.any { it.hasAnyCover } }
        val MISSING = Filter("missing", "Missing", hideEmpty = true) { tracks -> tracks.none { it.hasAnyCover } }
        val ANIMATED = Filter("animated", "Animated", hideEmpty = true) { tracks -> tracks.any { it.hasAnimatedCover } }
        val STATIC = Filter("static", "Static", hideEmpty = true) { tracks -> tracks.any { it.hasStaticCover } }
        val MP4 = Filter("mp4", "MP4", hideEmpty = true) { tracks -> tracks.any { it.hasAnimatedMp4 } }
        val WEBP = Filter("webp", "WebP", hideEmpty = true) { tracks -> tracks.any { it.hasAnimatedWebp } }

        // Animated artwork availability from artwork.m8tec.top, as the album row pills show it.
        // Albums with an animated cover already saved count as known, so they're in none of these.
        private fun animStatus(tracks: List<Track>): Boolean? {
            val t = tracks.firstOrNull() ?: return null
            return AnimatedAvailability.statusOf(t.artistName, t.albumName)
        }
        val AVAILABLE = Filter("available", "Available", hideEmpty = true) { tracks ->
            tracks.none { it.hasAnimatedCover } && animStatus(tracks) == true
        }
        val NO_ANIMATED = Filter("noanim", "Animated unavailable", hideEmpty = true) { tracks ->
            tracks.none { it.hasAnimatedCover } && animStatus(tracks) == false
        }
        val UNCHECKED = Filter("unchecked", "Unchecked", hideEmpty = true) { tracks ->
            tracks.none { it.hasAnimatedCover } && animStatus(tracks) == null
        }

        val FIXED = listOf(ALL, MISSING, UNCHECKED, ANIMATED, STATIC, MP4, WEBP, AVAILABLE, NO_ANIMATED)

        /** Keys of the chips that depend on [AnimatedAvailability], refreshed when it changes. */
        val AVAILABILITY_KEYS = setOf(AVAILABLE.key, NO_ANIMATED.key, UNCHECKED.key)

        fun folder(f: MusicFolder) = Filter("folder:" + f.docId, f.name, hideEmpty = true, group = "folder") { tracks ->
            tracks.any { it.root == f.docId }
        }
    }
}

enum class Sort(val key: String, val label: String, val natural: Boolean) {
    ALBUM("album", "Name", true),
    ARTIST("artist", "Artist", true),
    MODIFIED("modified", "Date modified", false);

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: ALBUM
    }
}
