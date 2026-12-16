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

    @Volatile var parentFilter: Filter? = Filter.ALL
        private set
    /** Format chips moved to the bottom row. They narrow together: an album matches if it has all of them. */
    @Volatile var formatFilters: List<String> = emptyList()
        private set
    /** The Missing chip under Animated, Static or Both: shows the albums the parent leaves out. */
    @Volatile var missing: Boolean = false
        private set
    @Volatile var query: String = ""
        private set
    @Volatile private var normQuery: String = ""
    @Volatile var sort: Sort = Sort.MODIFIED
        private set
    @Volatile var ascending: Boolean = false
        private set
    @Volatile var groupByArtist: Boolean = false
        private set

    private val lock = Any()

    private class ViewSnap(
        val effectiveSort: Sort,
        val narrowed: Boolean,
    )

    @Volatile private var viewSnap = ViewSnap(Sort.MODIFIED, false)

    private fun refreshSnapLocked() {
        val effSort = if (groupByArtist && sort == Sort.ARTIST) Sort.ALBUM else sort
        val isNarrowed = (parentFilter != null && parentFilter != Filter.ALL) || formatFilters.isNotEmpty() || normQuery.isNotEmpty()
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

    /**
     * Parent chips apply one at a time. A stackable parent (Animated, Static, Both, Animation not found)
     * keeps the format chips; the others clear them. [keepFormats] keeps them anyway, for when a
     * stackable parent is turned off.
     */
    fun setParentFilter(f: Filter?, keepFormats: Boolean = f?.stackable == true): Boolean = synchronized(lock) {
        if (f?.key == parentFilter?.key && (formatFilters.isEmpty() || keepFormats)) return@synchronized false
        // Missing belongs to the parent it sits under, so a new parent starts without it
        if (f?.key != parentFilter?.key) missing = false
        parentFilter = f
        if (!keepFormats) formatFilters = emptyList()
        refreshSnapLocked()
        true
    }

    /**
     * Adds or removes a format chip. Format chips stack on a stackable parent; with any other
     * parent they filter the whole library, so the parent goes back to All.
     */
    fun toggleFormatFilter(fmt: String): Boolean = synchronized(lock) {
        formatFilters = if (fmt in formatFilters) formatFilters - fmt else formatFilters + fmt
        if (parentFilter?.stackable != true) {
            parentFilter = Filter.ALL
            missing = false
        }
        refreshSnapLocked()
        true
    }

    /** Turns the Missing chip on or off; only parents with a [Filter.missingTest] have it. */
    fun setMissing(v: Boolean): Boolean = synchronized(lock) {
        if (v == missing || (v && parentFilter?.missingTest == null)) return@synchronized false
        missing = v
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

    private fun matchesQueryAlbumLocked(tracks: List<Track>): Boolean =
        normQuery.isEmpty() || tracks.any { it.searchText.contains(normQuery) }

    private fun matchesFilterAlbumLocked(tracks: List<Track>): Boolean {
        val p = parentFilter ?: return true
        val fmts = formatFilters
        return p.matches(tracks, missing) && fmts.all { Filter.hasFormat(tracks, it) }
    }

    private fun matchesAlbumLocked(tracks: List<Track>): Boolean =
        matchesQueryAlbumLocked(tracks) && matchesFilterAlbumLocked(tracks)

    fun counts(all: List<Track>, parents: List<Filter> = Filter.PARENTS): FilterCounts = synchronized(lock) {
        countsLocked(all, parents)
    }

    /**
     * Computes album counts for the parent chips and the format chips, both against the
     * query-filtered library. Chosen format chips narrow together (AND), so each format chip
     * counts the albums that have that format and every chosen one; a chip that would leave the
     * list empty gets 0 and drops out of the top row. Format chips stack on stackable parents, so
     * those parents count only albums with every chosen format, and while one is picked the format
     * chips count only its albums.
     */
    private fun countsLocked(all: List<Track>, parents: List<Filter>): FilterCounts {
        val parentCounts = IntArray(parents.size)
        val byAlbum = all.groupBy { it.albumKey }
        val hasQuery = normQuery.isNotEmpty()
        val formatMap = LinkedHashMap<String, Int>()
        val chosen = formatFilters
        val stackParent = parentFilter?.takeIf { it.stackable }
        val missingOn = missing
        val missingTest = parentFilter?.missingTest
        var missingCount = 0
        for (tracks in byAlbum.values) {
            if (hasQuery && !matchesQueryAlbumLocked(tracks)) continue
            val fmts = Filter.formatsOf(tracks)
            val hasChosen = chosen.all { it in fmts }
            for (i in parents.indices) {
                val p = parents[i]
                if ((!p.stackable || hasChosen) && p.testAlbum(tracks)) parentCounts[i]++
            }
            if (hasChosen && missingTest != null && missingTest(tracks)) missingCount++
            val counted = hasChosen && (stackParent == null || stackParent.matches(tracks, missingOn))
            for (fmt in fmts) {
                formatMap[fmt] = (formatMap[fmt] ?: 0) + if (counted) 1 else 0
            }
        }
        // Chips in the bottom row stay even when the search leaves them without albums
        for (fmt in formatFilters) if (fmt !in formatMap) formatMap[fmt] = 0
        val formatChips = formatMap.entries
            .sortedWith(compareBy<Map.Entry<String, Int>> { Filter.formatSortKey(it.key) }.thenBy { it.key })
            .map { (fmt, count) -> FormatChip(key = fmt, label = Filter.formatLabel(fmt), count = count) }
        return FilterCounts(parentCounts = parentCounts, formatChips = formatChips, missingCount = missingCount)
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
                    Sort.QUALITY -> CoverQuality.of(g)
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
            updateGroupByArtist(groupByArtist)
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

data class FormatChip(val key: String, val label: String, val count: Int)

/** [missingCount]: albums the Missing chip of the picked parent would show (0 without one). */
class FilterCounts(val parentCounts: IntArray, val formatChips: List<FormatChip>, val missingCount: Int = 0)

/**
 * A parent chip of the library list. Parent chips apply one at a time; the format chips beside
 * them narrow the list together, AND ([AlbumLibrary.formatFilters]). Format chips stack on a
 * [stackable] parent. A [trailing] parent sits after the format chips, at the end of the row.
 * A parent with a [missingTest] gets the Missing chip in the second row, which swaps its test.
 */
class Filter(
    val key: String,
    val label: String,
    val stackable: Boolean = false,
    val trailing: Boolean = false,
    val missingTest: ((List<Track>) -> Boolean)? = null,
    val testAlbum: (List<Track>) -> Boolean,
) {
    /** The parent's test, or its Missing test while the Missing chip is on. */
    fun matches(tracks: List<Track>, missing: Boolean): Boolean =
        if (missing && missingTest != null) missingTest.invoke(tracks) else testAlbum(tracks)

    companion object {
        // Animated artwork availability from artwork.m8tec.top, as the album row pills show it.
        // Albums with animated artwork already saved count as known, so they're not in Available.
        private fun animStatus(tracks: List<Track>): Boolean? {
            val t = tracks.firstOrNull() ?: return null
            return AnimatedAvailability.statusOf(t.artistName, t.albumName)
        }

        private fun hasAnimated(tracks: List<Track>) = tracks.any { it.hasAnimatedCover }
        private fun hasStatic(tracks: List<Track>) = tracks.any { it.hasStaticCover }

        val ALL = Filter("all", "All") { true }
        val ANIMATED_AVAILABLE = Filter("available", "Available") { tracks ->
            !hasAnimated(tracks) && animStatus(tracks) == true
        }
        /** Albums with animated artwork saved; Missing: without it. */
        val ANIMATED = Filter("animated", "Animated", stackable = true, missingTest = { !hasAnimated(it) }) { hasAnimated(it) }
        /** Albums with a static cover saved; Missing: without one. */
        val STATIC = Filter("static", "Static", stackable = true, missingTest = { !hasStatic(it) }) { hasStatic(it) }
        /** Albums with both animated artwork and a static cover saved; Missing: with neither. */
        val BOTH = Filter("both", "Both", stackable = true, missingTest = { !hasAnimated(it) && !hasStatic(it) }) {
            hasAnimated(it) && hasStatic(it)
        }
        /** Albums checked on artwork.m8tec.top with no animated artwork there. */
        val ANIMATED_NOT_FOUND = Filter("unavailable", "Animation not found", stackable = true, trailing = true) { tracks ->
            !hasAnimated(tracks) && animStatus(tracks) == false
        }

        // Both sits right after Static; Animation not found is trailing, so it still closes the row
        val PARENTS = listOf(ALL, ANIMATED_AVAILABLE, ANIMATED, STATIC, BOTH, ANIMATED_NOT_FOUND)

        /**
         * Chip key of a track's animated cover: its codec (`hevc`, `h264`) for MP4 files with a known
         * one, otherwise the file format.
         */
        private fun animatedChipKey(t: Track): String? {
            val fmt = t.animatedCoverFormat ?: return null
            if (fmt != "mp4") return fmt
            return when (t.animatedCoverCodec) {
                "HEVC" -> "hevc"
                "H.264" -> "h264"
                else -> fmt
            }
        }

        /** Cover formats saved for the album: animated covers by codec, static covers by file format. */
        fun formatsOf(tracks: List<Track>): Set<String> = buildSet {
            for (t in tracks) {
                animatedChipKey(t)?.let(::add)
                t.staticCoverFormat?.let(::add)
            }
        }

        fun hasFormat(tracks: List<Track>, formatKey: String): Boolean =
            tracks.any { animatedChipKey(it) == formatKey || it.staticCoverFormat == formatKey }

        fun formatLabel(formatKey: String): String = when (formatKey) {
            "hevc" -> "HEVC"
            "h264" -> "H.264"
            else -> Track.formatLabel(formatKey)
        }

        /** Keys of the chips that depend on [AnimatedAvailability], refreshed when it changes. */
        val AVAILABILITY_KEYS = setOf(ANIMATED_AVAILABLE.key, ANIMATED_NOT_FOUND.key)

        // Animated codecs first, then static formats, better before worse
        private val FORMAT_ORDER = listOf("hevc", "h264", "mp4", "webp", "png", "jpg")

        fun formatSortKey(formatKey: String): Int {
            val idx = FORMAT_ORDER.indexOf(formatKey)
            return if (idx >= 0) idx else FORMAT_ORDER.size
        }
    }
}

enum class Sort(val key: String, val label: String, val natural: Boolean) {
    ALBUM("album", "Name", true),
    ARTIST("artist", "Artist", true),
    MODIFIED("modified", "Date modified", false),
    /** Best saved cover first (descending by default). */
    QUALITY("quality", "Quality", false);

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: MODIFIED
    }
}

/**
 * Sort key for [Sort.QUALITY], bigger is better. Animated artwork ranks above a static cover; within
 * each, a bigger resolution wins, then HEVC over H.264 and PNG over JPG. The static cover breaks ties
 * between equal animated covers. Albums without covers come last.
 */
data class CoverQuality(val animated: Long, val static: Long) : Comparable<CoverQuality> {
    override fun compareTo(other: CoverQuality): Int =
        compareValuesBy(this, other, { it.animated }, { it.static })

    companion object {
        private fun score(area: Long, rank: Int): Long = 1 + area * 4 + rank

        fun of(tracks: List<Track>): CoverQuality {
            var anim = 0L
            var stat = 0L
            for (t in tracks) {
                if (t.hasAnimatedCover) {
                    val rank = when (t.animatedCoverCodec) { "HEVC" -> 2; "H.264" -> 1; else -> 0 }
                    anim = maxOf(anim, score(t.animatedCoverWidth.toLong() * t.animatedCoverHeight, rank))
                }
                if (t.hasStaticCover) {
                    val rank = when (t.staticCoverFormat) { "png" -> 2; "jpg" -> 1; else -> 0 }
                    stat = maxOf(stat, score(t.staticCoverWidth.toLong() * t.staticCoverHeight, rank))
                }
            }
            return CoverQuality(anim, stat)
        }
    }
}
