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

    @Volatile var parentFilter: Filter? = null
        private set
    @Volatile var formatFilter: String? = null
        private set
    @Volatile var inverted: Boolean = false
        private set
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
        val isNarrowed = parentFilter != null || formatFilter != null || normQuery.isNotEmpty()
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

    fun setParentFilter(f: Filter?): Boolean = synchronized(lock) {
        if (f?.key == parentFilter?.key && formatFilter == null && !inverted) return@synchronized false
        parentFilter = f
        formatFilter = null
        inverted = false
        refreshSnapLocked()
        true
    }

    fun setFormatFilter(fmt: String?): Boolean = synchronized(lock) {
        if (fmt != null && parentFilter == null) return@synchronized false
        if (fmt == formatFilter) return@synchronized false
        formatFilter = fmt
        refreshSnapLocked()
        true
    }

    fun setInverted(v: Boolean): Boolean = synchronized(lock) {
        if (v == inverted || (v && parentFilter == null)) return@synchronized false
        inverted = v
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
        val p = parentFilter ?: return true
        val fmt = formatFilter
        val baseMatch = p.testAlbum(tracks) && (fmt == null || p.matchesFormat(tracks, fmt))
        return if (inverted) !baseMatch else baseMatch
    }

    private fun matchesAlbumLocked(tracks: List<Track>): Boolean =
        matchesQueryAlbumLocked(tracks) && matchesFilterAlbumLocked(tracks)

    fun counts(all: List<Track>, parents: List<Filter> = Filter.PARENTS): FilterCounts = synchronized(lock) {
        countsLocked(all, parents)
    }

    /**
     * Computes album counts for the 5 parent chips (against the query-filtered library) and the
     * format sub-chips for the currently selected [parentFilter], if any.
     */
    private fun countsLocked(all: List<Track>, parents: List<Filter>): FilterCounts {
        val parentCounts = IntArray(parents.size)
        val byAlbum = all.groupBy { it.albumKey }
        val hasQuery = normQuery.isNotEmpty()
        val selectedParent = parentFilter
        val isInverted = inverted
        var queryTotal = 0
        val formatMap = LinkedHashMap<String, Int>()
        for (tracks in byAlbum.values) {
            if (hasQuery && !matchesQueryAlbumLocked(tracks)) continue
            queryTotal++
            for (i in parents.indices) {
                if (parents[i].testAlbum(tracks)) parentCounts[i]++
            }
            if (selectedParent != null && selectedParent.testAlbum(tracks)) {
                for (fmt in selectedParent.formatsOf(tracks)) {
                    formatMap[fmt] = (formatMap[fmt] ?: 0) + 1
                }
            }
        }
        val activeFmt = formatFilter
        if (selectedParent != null && activeFmt != null && activeFmt !in formatMap) {
            formatMap[activeFmt] = 0
        }
        val formatChips = formatMap.entries
            .sortedWith(compareBy<Map.Entry<String, Int>> { Filter.formatSortKey(it.key) }.thenBy { it.key })
            .map { (fmt, count) ->
                val shownCount = if (isInverted) queryTotal - count else count
                FormatChip(key = fmt, label = Track.formatLabel(fmt), count = shownCount)
            }
        return FilterCounts(parentCounts = parentCounts, formatChips = formatChips)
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

    fun buildTreeAndCounts(all: List<Track>, parents: List<Filter> = Filter.PARENTS): Pair<List<GroupNode>, FilterCounts> = synchronized(lock) {
        buildTreeLocked(all) to countsLocked(all, parents)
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

    /** Returns albums in [all] ordered by the library's current sort (and artist grouping), optionally filtered to [keys]. */
    fun sortedAlbums(all: List<Track>, keys: Set<String>? = null): List<AlbumItem> = synchronized(lock) {
        regroup(all)
        val entries: List<Map.Entry<String, List<Track>>> = if (groupByArtist) {
            artistGroups.flatMap { (_, albumsInside) -> albumsInside }
        } else {
            albumGroups
        }
        val filtered = if (keys == null) entries else entries.filter { it.key in keys }
        filtered.map { (key, tracks) ->
            toAlbumItem(Row.Group(key, tracks, 0, artist = false, parent = null, shown = tracks, open = false))
        }
    }

    private fun albumRanked(albums: List<Map.Entry<String, List<Track>>>) =
        if (normQuery.isEmpty()) albums else albums.sortedBy { if (it.value.first().albumSort.contains(normQuery)) 0 else 1 }

    companion object {
        /** Every album of [all], ignoring chips and search. */
        fun allAlbums(all: List<Track>): List<AlbumItem> =
            all.groupBy { it.albumKey }.map { (key, tracks) ->
                toAlbumItem(Row.Group(key, tracks, 0, artist = false, parent = null, shown = tracks, open = false))
            }

        /** Every album of [all] sorted according to [sort], [ascending], and [groupByArtist]. */
        fun allAlbumsSorted(
            all: List<Track>,
            sort: Sort,
            ascending: Boolean,
            groupByArtist: Boolean = false,
            keys: Set<String>? = null,
        ): List<AlbumItem> = AlbumLibrary().apply {
            setSort(sort, ascending)
            syncGroupByArtist(groupByArtist)
        }.sortedAlbums(all, keys)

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

enum class FormatScope { NONE, ANIMATED, STATIC, BOTH }

data class FormatChip(val key: String, val label: String, val count: Int)

class FilterCounts(val parentCounts: IntArray, val formatChips: List<FormatChip>)

/**
 * A top-level chip of the library list. Clicking a parent chip filters the list to that category
 * and reveals the cover file format chips available in that category on the row below.
 */
class Filter(
    val key: String,
    val label: String,
    val formatScope: FormatScope = FormatScope.NONE,
    val testAlbum: (List<Track>) -> Boolean,
) {
    fun formatsOf(tracks: List<Track>): Set<String> = when (formatScope) {
        FormatScope.NONE -> emptySet()
        FormatScope.ANIMATED -> tracks.mapNotNullTo(LinkedHashSet()) { it.animatedCoverFormat }
        FormatScope.STATIC -> tracks.mapNotNullTo(LinkedHashSet()) { it.staticCoverFormat }
        FormatScope.BOTH -> buildSet {
            for (t in tracks) {
                t.animatedCoverFormat?.let(::add)
                t.staticCoverFormat?.let(::add)
            }
        }
    }

    fun matchesFormat(tracks: List<Track>, formatKey: String): Boolean = when (formatScope) {
        FormatScope.NONE -> false
        FormatScope.ANIMATED -> tracks.any { it.animatedCoverFormat == formatKey }
        FormatScope.STATIC -> tracks.any { it.staticCoverFormat == formatKey }
        FormatScope.BOTH -> tracks.any { it.animatedCoverFormat == formatKey || it.staticCoverFormat == formatKey }
    }

    companion object {
        // Animated artwork availability from artwork.m8tec.top, as the album row pills show it.
        // Albums with animated artwork already saved count as known, so they're not in Animated available.
        private fun animStatus(tracks: List<Track>): Boolean? {
            val t = tracks.firstOrNull() ?: return null
            return AnimatedAvailability.statusOf(t.artistName, t.albumName)
        }

        val BOTH = Filter("both", "Both", FormatScope.BOTH) { tracks ->
            tracks.any { it.hasAnyCover }
        }
        val ANIMATED = Filter("animated", "Animated", FormatScope.ANIMATED) { tracks ->
            tracks.any { it.hasAnimatedCover }
        }
        val ANIMATED_AVAILABLE = Filter("available", "Animated available", FormatScope.STATIC) { tracks ->
            tracks.none { it.hasAnimatedCover } && animStatus(tracks) == true
        }
        val STATIC = Filter("static", "Static", FormatScope.STATIC) { tracks ->
            tracks.any { it.hasStaticCover }
        }

        val PARENTS = listOf(BOTH, ANIMATED, ANIMATED_AVAILABLE, STATIC)

        /** Keys of the chips that depend on [AnimatedAvailability], refreshed when it changes. */
        val AVAILABILITY_KEYS = setOf(ANIMATED_AVAILABLE.key)

        private val FORMAT_ORDER = listOf("mp4", "webp", "jpg", "png")

        fun formatSortKey(formatKey: String): Int {
            val idx = FORMAT_ORDER.indexOf(formatKey)
            return if (idx >= 0) idx else FORMAT_ORDER.size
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
