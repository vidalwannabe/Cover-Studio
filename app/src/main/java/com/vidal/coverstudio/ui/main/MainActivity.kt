package com.vidal.coverstudio.ui.main

import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import com.vidal.coverstudio.net.ArtworkM8tecApi
import com.vidal.coverstudio.cover.AnimatedAvailability
import com.vidal.coverstudio.cover.AvailabilityChecker
import androidx.compose.ui.unit.Dp
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.CoverDownloadManager
import com.vidal.coverstudio.cover.CoverLoader
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.model.AlbumLibrary
import com.vidal.coverstudio.model.Filter
import com.vidal.coverstudio.model.MusicFolder
import com.vidal.coverstudio.model.Sort
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.scan.MediaPermissions
import com.vidal.coverstudio.scan.ScanDone
import com.vidal.coverstudio.scan.ScanJob
import com.vidal.coverstudio.ui.NavDeadZone
import com.vidal.coverstudio.ui.settings.SettingsActivity
import com.vidal.coverstudio.ui.theme.AppTheme
import com.vidal.coverstudio.ui.theme.Appearance
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.prepareWindow
import com.vidal.coverstudio.ui.theme.toast
import com.vidal.coverstudio.util.CrashLog
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class MainActivity : ComponentActivity() {

    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }
    private val nf: NumberFormat = NumberFormat.getIntegerInstance(Locale.US)
    private val handler = Handler(Looper.getMainLooper())
    private val deadZone = NavDeadZone(this)
    private lateinit var covers: CoverLoader
    private val library = AlbumLibrary()

    private var appearance by mutableStateOf(Appearance("system", dynamic = false, black = false))
    private var folders by mutableStateOf<List<MusicFolder>>(emptyList())
    private var allTracks by mutableStateOf<List<Track>>(emptyList())
    private var tree by mutableStateOf<List<AlbumLibrary.GroupNode>>(emptyList())
    private var selectedAlbum by mutableStateOf<AlbumItem?>(null)
    private var selectedAlbumKeys by mutableStateOf<Set<String>>(emptySet())
    private var missingPermission by mutableStateOf(false)

    private var query by mutableStateOf("")
    private var searching by mutableStateOf(false)
    private var currentSort by mutableStateOf(Sort.ALBUM)
    private var sortAsc by mutableStateOf(true)
    private var groupByArtist by mutableStateOf(false)
    private var autoScroll by mutableStateOf(true)
    private var activeFilter by mutableStateOf(Filter.ALL)
    private var multiFilters by mutableStateOf<List<Filter>>(emptyList())
    private var noneOfFilters by mutableStateOf(false)
    private var filterList by mutableStateOf(Filter.FIXED)
    private var filterCounts by mutableStateOf(IntArray(Filter.FIXED.size))

    private var fadeCountsTrigger by mutableIntStateOf(0)
    private var renderTick by mutableLongStateOf(0L)
    private var listResetTick by mutableLongStateOf(0L)
    private var listStateGen = 0L
    private var handledScanDoneId = 0L
    private var appliedScanDoneId by mutableLongStateOf(0L)
    private var handledRefined = 0L
    private var availabilityIntroDone by mutableStateOf(false)
    private var handledCheckId = AvailabilityChecker.state.value.finishedId

    private var leftAtTop = false
    private var pinTopUntil = 0L
    private var pinTopRequest by mutableIntStateOf(0)
    private var listStateRef: LazyListState? = null
    private var scrollUpRef: (() -> Unit)? = null
    private var focusManagerRef: FocusManager? = null
    private var searchBounds = Rect.Zero
    private var searchFocused = false

    private val folderPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data
        if (r.resultCode != RESULT_OK || uri == null) return@registerForActivityResult
        val added = MusicFolder.fromTreeResult(contentResolver, uri, r.data?.flags ?: 0)
        val merged = MusicFolder.normalize(folders + added)
        MusicFolder.save(prefs, merged)
        MusicFolder.releaseUnused(contentResolver, prefs)
        ScanJob.needsRescan = false
        reloadFolders()
        if (MediaPermissions.hasAudio(this)) {
            missingPermission = false
            rescan()
        } else {
            missingPermission = true
            mediaPermissions.launch(MediaPermissions.allScanPermissions())
        }
    }

    private val mediaPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        prefs.edit().putBoolean("mediaPermAsked", true).apply()
        val hasAudio = MediaPermissions.hasAudio(this)
        missingPermission = folders.isNotEmpty() && !hasAudio
        if (hasAudio && folders.isNotEmpty()) {
            rescan()
        } else if (!hasAudio) {
            toast("Media permission is needed to list albums via MediaStore.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!isTaskRoot && intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            finish()
            return
        }
        CrashLog.install(this)
        AnimatedAvailability.init(this)
        appearance = Appearance.load(this)
        prepareWindow(this, appearance)
        covers = CoverLoader(this, CoverLoader.listSize(this))
        reloadFolders()

        val initialSort = Sort.of(prefs.getString("sort", null) ?: Sort.ALBUM.key)
        val initialAsc = prefs.getBoolean("sortAsc", initialSort.natural)
        // "Group by artist" was removed from Settings: albums always show directly
        val initialByArtist = false
        library.setSort(initialSort, initialAsc)
        library.syncGroupByArtist(initialByArtist)
        currentSort = initialSort
        sortAsc = initialAsc
        groupByArtist = initialByArtist
        autoScroll = prefs.getBoolean("autoScroll", true)

        handledScanDoneId = ScanJob.state.value.done?.id ?: 0L
        appliedScanDoneId = handledScanDoneId
        availabilityIntroDone = prefs.getBoolean(AvailabilityChecker.PREF_INTRO_DONE, false)
        handledRefined = ScanJob.state.value.refined
        missingPermission = folders.isNotEmpty() && !MediaPermissions.hasAudio(this)
        if (ScanJob.tracks.isEmpty()) {
            if (folders.isNotEmpty()) ScanJob.request(this)
        } else {
            syncTracksFromJob()
        }
        if (folders.isNotEmpty() && !MediaPermissions.hasAudio(this) && !prefs.getBoolean("mediaPermAsked", false)) {
            mediaPermissions.launch(MediaPermissions.allScanPermissions())
        }

        setContent {
            AppTheme(appearance) { Screen() }
        }
    }

    override fun onStart() {
        super.onStart()
        appearance = Appearance.load(this)
        reloadFolders()
        missingPermission = folders.isNotEmpty() && !MediaPermissions.hasAudio(this)
        if (leftAtTop) {
            pinTopUntil = SystemClock.uptimeMillis() + 1500
            pinTopRequest++
        }
        autoScroll = prefs.getBoolean("autoScroll", true)
        val newByArtist = false
        if (library.updateGroupByArtist(newByArtist)) {
            listStateGen++
            groupByArtist = newByArtist
            rebuildList()
            listResetTick++
        }
        syncTracksFromJob()
        if (ScanJob.needsRescan && !ScanJob.running) {
            ScanJob.needsRescan = false
            rescan()
        }
    }

    override fun onStop() {
        leftAtTop = listStateRef?.let { it.firstVisibleItemIndex == 0 && it.firstVisibleItemScrollOffset == 0 } == true
        super.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (deadZone.swallow(e)) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            pinTopUntil = 0L
            if (searchFocused) {
                val loc = IntArray(2)
                window.decorView.getLocationOnScreen(loc)
                val wx = e.rawX - loc[0]
                val wy = e.rawY - loc[1]
                if (!searchBounds.contains(Offset(wx, wy))) {
                    focusManagerRef?.clearFocus(force = true)
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                        .hideSoftInputFromWindow(window.decorView.windowToken, 0)
                }
            }
        }
        return super.dispatchTouchEvent(e)
    }

    private fun reloadFolders() {
        folders = MusicFolder.load(prefs)
        val next = Filter.FIXED + if (folders.size > 1) folders.map { Filter.folder(it) } else emptyList()
        filterList = next
        val keys = next.map { it.key }.toSet()
        if (library.filter.key !in keys || library.multi.any { it.key !in keys }) {
            listStateGen++
            library.setFilters(
                if (library.filter.key !in keys) Filter.ALL else library.filter,
                library.multi.filter { it.key in keys },
            )
            activeFilter = library.filter
            multiFilters = library.multi
            noneOfFilters = library.noneOf
        }
        recountChips()
    }

    private fun pruneSelection(tracks: List<Track>) {
        if (selectedAlbumKeys.isEmpty()) return
        val liveAlbumKeys = tracks.mapTo(HashSet()) { it.albumKey }
        val filtered = selectedAlbumKeys.filterTo(LinkedHashSet()) { it in liveAlbumKeys }
        if (filtered.size != selectedAlbumKeys.size) selectedAlbumKeys = filtered
    }

    private fun syncTracksFromJob() {
        val snapshot = ScanJob.tracksSnapshot()
        allTracks = snapshot
        pruneSelection(snapshot)
        rebuildList()
        listResetTick++
        recountChips()
        refreshSelectedAlbum()
    }

    private fun refreshSelectedAlbum() {
        val cur = selectedAlbum ?: return
        val node = findAlbumNode(tree, cur.key)
        if (node != null) selectedAlbum = AlbumLibrary.toAlbumItem(node.row)
    }

    private fun findAlbumNode(nodes: List<AlbumLibrary.GroupNode>, key: String): AlbumLibrary.GroupNode? {
        for (n in nodes) {
            if (!n.row.artist && n.row.key == key) return n
            for (c in n.children) if (c.row.key == key) return c
        }
        return null
    }

    private fun rebuildList() {
        tree = library.buildTree(allTracks)
        searching = library.query.isNotEmpty()
        renderTick++
    }

    private fun recountChips() {
        filterCounts = library.counts(allTracks, filterList)
    }

    private fun finishAvailabilityIntro() {
        availabilityIntroDone = true
        prefs.edit().putBoolean(AvailabilityChecker.PREF_INTRO_DONE, true).apply()
    }

    private fun startAvailabilityFromIntro() {
        val n = AvailabilityChecker.start(AlbumLibrary.allAlbums(allTracks))
        if (n > 0) {
            finishAvailabilityIntro()
            toast(if (n == 1) "Checking 1 album for animated artwork" else "Checking $n albums for animated artwork")
        } else {
            toast("Can't check now. Wait until the current download finishes.")
        }
    }

    private fun rescan() {
        if (CoverDownloadManager.state.value.running || CoverDownloadManager.batchState.value.running) {
            toast("Wait until the cover download finishes.")
            return
        }
        selectedAlbum = null
        clearSelection()
        ScanJob.request(this)
    }

    private fun onScanDone(done: ScanDone) {
        missingPermission = done.missingPermission
        done.result.errors.firstOrNull()?.let { toast("Can't scan $it") }
        val snapshot = ScanJob.tracksSnapshot()
        val filtersSnap = filterList
        val expectedGen = listStateGen
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
            library.invalidate()
            val lead = library.leadTracks(snapshot, LEAD_ROWS)
            val (builtTree, builtCounts) = library.buildTreeAndCounts(snapshot, filtersSnap)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (expectedGen == listStateGen && filtersSnap === filterList) {
                    allTracks = snapshot
                    pruneSelection(snapshot)
                    tree = builtTree
                    filterCounts = builtCounts
                    searching = library.query.isNotEmpty()
                    renderTick++
                    listResetTick++
                } else {
                    syncTracksFromJob()
                }
                appliedScanDoneId = done.id
                fadeCountsTrigger++
                // Settings > Animated covers > "Check new albums after scan"
                if (prefs.getBoolean("anim_enabled", true) && prefs.getBoolean(AvailabilityChecker.PREF_CHECK_AFTER_SCAN, false)) {
                    AvailabilityChecker.start(AlbumLibrary.allAlbums(snapshot))
                }
            }
            covers.preload(lead) {}
        }.start()
    }

    /**
     * Opens the album card after checking, on the album row (spinning icon), whether the album has
     * animated artwork. Albums found without it are remembered and open straight on Static.
     */
    private fun openAlbum(album: AlbumItem) {
        val skipCheck = !prefs.getBoolean("anim_enabled", true) ||
            AnimatedAvailability.isChecked(album) ||
            SessionCoverLookupCache.hasAnimatedLookup(album)
        if (skipCheck) {
            selectedAlbum = album
            return
        }
        if (album.key in AnimatedAvailability.checking.value) return
        AnimatedAvailability.setChecking(album.key, true)
        Thread {
            val lookup = runCatching { ArtworkM8tecApi.lookup(album.artistName, album.albumName) }
                .getOrDefault(ArtworkM8tecApi.Lookup.Failed)
            runOnUiThread {
                when (lookup) {
                    is ArtworkM8tecApi.Lookup.Found -> {
                        SessionCoverLookupCache.rememberAnimated(album, lookup.result)
                        AnimatedAvailability.markAvailable(album)
                    }
                    ArtworkM8tecApi.Lookup.NotFound -> AnimatedAvailability.markMissing(album)
                    // Couldn't reach the server: the card searches again and offers Retry
                    ArtworkM8tecApi.Lookup.Failed -> Unit
                }
                AnimatedAvailability.setChecking(album.key, false)
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (selectedAlbum == null && selectedAlbumKeys.isEmpty()) selectedAlbum = album
            }
        }.start()
    }

    private fun toggleGroupOpen(key: String) {
        val (_, nextTree) = library.toggleOpenInTree(tree, key)
        tree = nextTree
    }

    private fun toggleFilter(f: Filter) {
        val chosen = library.multi.map { it.key }
        val on = if (f.exclusive) library.multi.isEmpty() && library.filter.key == f.key else f.key in chosen
        val changed = when {
            f.exclusive -> library.setFilters(if (on) Filter.ALL else f, emptyList())
            on -> library.setFilters(Filter.ALL, library.multi.filter { it.key != f.key })
            else -> library.setFilters(Filter.ALL, library.multi + f)
        }
        if (changed) {
            listStateGen++
            activeFilter = library.filter
            multiFilters = library.multi
            noneOfFilters = library.noneOf
            rebuildList()
            recountChips()
            listResetTick++
        }
    }

    private fun toggleNoneOf() {
        if (!library.setNoneOf(!library.noneOf)) return
        listStateGen++
        noneOfFilters = library.noneOf
        rebuildList()
        recountChips()
        listResetTick++
    }

    // ---------------------------------------------------------------- multi-selection

    private fun toggleAlbumSelection(key: String) {
        if (CoverDownloadManager.batchState.value.running) return
        selectedAlbum = null
        selectedAlbumKeys = if (key in selectedAlbumKeys) selectedAlbumKeys - key else selectedAlbumKeys + key
    }

    private fun toggleArtistSelection(node: AlbumLibrary.GroupNode) {
        if (CoverDownloadManager.batchState.value.running) return
        selectedAlbum = null
        val keys = node.children.map { it.row.key }
        if (keys.isEmpty()) return
        val allSel = keys.all { it in selectedAlbumKeys }
        selectedAlbumKeys = if (allSel) selectedAlbumKeys - keys.toSet() else selectedAlbumKeys + keys
    }

    private fun selectAllVisibleAlbums() {
        val keys = AlbumLibrary.visibleAlbums(tree).mapTo(LinkedHashSet()) { it.key }
        selectedAlbumKeys = selectedAlbumKeys + keys
    }

    private fun invertAlbumSelection() {
        val visible = AlbumLibrary.visibleAlbums(tree).map { it.key }
        val next = LinkedHashSet(selectedAlbumKeys)
        for (k in visible) {
            if (!next.remove(k)) next.add(k)
        }
        selectedAlbumKeys = next
    }

    private fun clearSelection() {
        if (selectedAlbumKeys.isNotEmpty()) selectedAlbumKeys = emptySet()
    }

    private fun openSettings() {
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun pickFolders() {
        folderPicker.launch(MusicFolder.openTreeIntent())
    }

    @Composable
    private fun Screen() {
        val surfaces = LocalAppSurfaces.current
        val colors = MaterialTheme.colorScheme
        val scanState by ScanJob.state.collectAsStateWithLifecycle()
        val taskState by CoverDownloadManager.state.collectAsStateWithLifecycle()
        val batchState by CoverDownloadManager.batchState.collectAsStateWithLifecycle()

        val listState = rememberLazyListState()
        val focusManager = LocalFocusManager.current
        SideEffect {
            listStateRef = listState
            focusManagerRef = focusManager
        }

        BackHandler(enabled = selectedAlbum != null) {
            if (!taskState.running) selectedAlbum = null
        }
        BackHandler(enabled = selectedAlbum == null && selectedAlbumKeys.isNotEmpty()) {
            clearSelection()
        }

        LaunchedEffect(Unit) {
            var initialized = false
            snapshotFlow { query }
                .collectLatest { q ->
                    if (!initialized) {
                        initialized = true
                        return@collectLatest
                    }
                    var snapTracks = allTracks
                    var snapFilters = filterList
                    var result = withContext(Dispatchers.Default) {
                        if (!library.updateQuery(q)) return@withContext null
                        library.buildTreeAndCounts(snapTracks, snapFilters)
                    } ?: return@collectLatest
                    if (allTracks !== snapTracks || filterList !== snapFilters) {
                        snapTracks = allTracks
                        snapFilters = filterList
                        result = withContext(Dispatchers.Default) {
                            library.buildTreeAndCounts(snapTracks, snapFilters)
                        }
                    }
                    tree = result.first
                    filterCounts = result.second
                    searching = library.query.isNotEmpty()
                    listResetTick++
                    listState.scrollToItem(0)
                }
        }

        // Availability chips (Available, Animated unavailable, Unchecked) and their counts follow the
        // availability cache; at most one refresh a second while a bulk check runs
        LaunchedEffect(Unit) {
            AnimatedAvailability.version.drop(1).conflate().collect {
                val snapTracks = allTracks
                val snapFilters = filterList
                val usesAvailability = library.filter.key in Filter.AVAILABILITY_KEYS ||
                    library.multi.any { it.key in Filter.AVAILABILITY_KEYS }
                val result = withContext(Dispatchers.Default) { library.buildTreeAndCounts(snapTracks, snapFilters) }
                if (allTracks === snapTracks && filterList === snapFilters) {
                    if (usesAvailability) {
                        tree = result.first
                        renderTick++
                    }
                    filterCounts = result.second
                }
                delay(1000)
            }
        }

        val checkState by AvailabilityChecker.state.collectAsStateWithLifecycle()
        LaunchedEffect(checkState.finishedId) {
            if (checkState.finishedId > handledCheckId) {
                handledCheckId = checkState.finishedId
                checkState.finishedMessage?.let { toast(it) }
            }
        }

        LaunchedEffect(scanState.done?.id) {
            val done = scanState.done ?: return@LaunchedEffect
            if (done.id > handledScanDoneId) {
                handledScanDoneId = done.id
                onScanDone(done)
            }
        }

        // The WebP check after a scan moved some covers to the animated slot: refresh rows and counts
        // without resetting the list position
        LaunchedEffect(scanState.refined, appliedScanDoneId) {
            if (scanState.refined <= handledRefined || appliedScanDoneId != scanState.done?.id) return@LaunchedEffect
            handledRefined = scanState.refined
            val snapTracks = allTracks
            val snapFilters = filterList
            val result = withContext(Dispatchers.Default) {
                library.invalidate()
                library.buildTreeAndCounts(snapTracks, snapFilters)
            }
            if (allTracks === snapTracks && filterList === snapFilters) {
                tree = result.first
                filterCounts = result.second
                renderTick++
                refreshSelectedAlbum()
            }
        }

        var headerHeightPx by remember { mutableIntStateOf(0) }
        var dockHeightPx by remember { mutableIntStateOf(0) }
        LaunchedEffect(pinTopRequest, tree.size, headerHeightPx) {
            if (SystemClock.uptimeMillis() < pinTopUntil) listState.scrollToItem(0)
        }

        val selectedAlbums = remember(allTracks, selectedAlbumKeys, renderTick) {
            if (selectedAlbumKeys.isEmpty()) emptyList()
            else allTracks.groupBy { it.albumKey }
                .filterKeys { it in selectedAlbumKeys }
                .values
                .map { tracks ->
                    val row = AlbumLibrary.Row.Group(
                        key = tracks.first().albumKey,
                        tracks = tracks,
                        depth = 0,
                        artist = false,
                        parent = null,
                        shown = tracks,
                        open = false,
                    )
                    AlbumLibrary.toAlbumItem(row)
                }
        }

        val scanning = scanState.running
        val view = LocalView.current
        val density = LocalDensity.current
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // Follows the dock's live height frame by frame, since the dock already animates its own
        // collapse and expansion; only the dock showing up or leaving is eased here
        var lastDockPx by remember { mutableIntStateOf(0) }
        if (dockHeightPx > 0) lastDockPx = dockHeightPx
        val dockShown by animateFloatAsState(
            if (dockHeightPx > 0) 1f else 0f,
            spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium),
            label = "dock shown",
        )
        val restBottom = navBottom + 16.dp
        val dockBottom = with(density) { lastDockPx.toDp() } + 8.dp
        val scrollTopBottom = restBottom + (dockBottom - restBottom) * dockShown
        val showScrollToTop by remember {
            derivedStateOf {
                listState.canScrollBackward &&
                    (listState.firstVisibleItemIndex > 1 || (listState.firstVisibleItemIndex == 1 && listState.firstVisibleItemScrollOffset > 120))
            }
        }

        // First run: until any album is checked, a card above the list offers the availability check
        val availVersion by AnimatedAvailability.version.collectAsStateWithLifecycle()
        val neverChecked = remember(availVersion) { AnimatedAvailability.checkedCount == 0 }
        val showAvailabilityIntro = !availabilityIntroDone && neverChecked && allTracks.isNotEmpty() &&
            !searching && prefs.getBoolean("anim_enabled", true)

        var rootHeightPx by remember { mutableIntStateOf(0) }
        Box(Modifier.fillMaxSize().background(surfaces.screen).onSizeChanged { rootHeightPx = it.height }) {
            AlbumList(
                listState = listState,
                topPaddingPx = headerHeightPx,
                bottomPaddingPx = if (dockHeightPx > 0) dockHeightPx else with(density) { navBottom.roundToPx() },
                hasFolders = folders.isNotEmpty(),
                missingPermission = missingPermission,
                scanning = scanning,
                allTracks = allTracks,
                tree = tree,
                library = library,
                activeCardAlbumKey = selectedAlbum?.key,
                selectedAlbumKeys = selectedAlbumKeys,
                canSelect = !batchState.running && !taskState.running,
                groupByArtist = groupByArtist,
                autoScroll = autoScroll,
                effectiveSort = library.effectiveSort,
                renderTick = renderTick,
                listResetTick = listResetTick,
                covers = covers,
                onToggleOpen = { key -> toggleGroupOpen(key) },
                onSelectAlbum = { album ->
                    if (searchFocused) focusManager.clearFocus(force = true)
                    openAlbum(album)
                },
                onToggleAlbumSelection = { key -> toggleAlbumSelection(key) },
                onToggleArtistSelection = { node -> toggleArtistSelection(node) },
                onPickFolders = { pickFolders() },
                onRequestPermission = { mediaPermissions.launch(MediaPermissions.allScanPermissions()) },
                onBindScrollUp = { scrollUpRef = it },
                intro = if (showAvailabilityIntro) {
                    {
                        AvailabilityIntroCard(
                            onCheck = { startAvailabilityFromIntro() },
                            onClose = { finishAvailabilityIntro() },
                        )
                    }
                } else null,
            )

            PinnedLibraryHeader(
                hasFolders = folders.isNotEmpty(),
                scanning = scanning,
                scanFound = scanState.found,
                query = { query },
                searching = searching,
                sort = library.effectiveSort,
                ascending = sortAsc,
                byTags = groupByArtist,
                filters = filterList,
                filterCounts = filterCounts,
                selectedFilter = activeFilter,
                multi = multiFilters,
                noneOf = noneOfFilters,
                fadeCountsTrigger = fadeCountsTrigger,
                nf = nf,
                onRescan = { rescan() },
                onOpenSettings = { openSettings() },
                onQueryChange = {
                    listStateGen++
                    query = it
                },
                onSearchBoundsChanged = { searchBounds = it },
                onSearchFocusChanged = { searchFocused = it },
                onPickSort = { s, asc ->
                    val nextSort = if (s == library.effectiveSort && asc != sortAsc) currentSort else s
                    if (library.setSort(nextSort, asc)) {
                        listStateGen++
                        currentSort = nextSort
                        sortAsc = asc
                        prefs.edit().putString("sort", nextSort.key).putBoolean("sortAsc", asc).apply()
                        rebuildList()
                        listResetTick++
                    }
                },
                onToggleFilter = { toggleFilter(it) },
                onToggleNoneOf = { toggleNoneOf() },
                onMeasuredHeight = { headerHeightPx = it },
                modifier = Modifier.zIndex(2f),
            )

            Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(surfaces.screen).zIndex(3f))

            val showTopBtn = showScrollToTop && folders.isNotEmpty() && selectedAlbum == null
            val topBtnT by animateFloatAsState(
                targetValue = if (showTopBtn) 1f else 0f,
                animationSpec = if (showTopBtn) spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium) else tween(120),
                label = "scroll top visibility",
            )
            if (topBtnT > 0.002f || showTopBtn) {
                val t = topBtnT.coerceIn(0f, 1f)
                val s = 0.8f + 0.2f * t
                // Shadow starts late so it never shows as a dark ring around a half-faded button
                val shadowT = ((t - 0.35f) / 0.65f).coerceIn(0f, 1f)
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                    Surface(
                        onClick = {
                            if (!showTopBtn) return@Surface
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            scrollUpRef?.invoke()
                        },
                        shape = CircleShape,
                        color = colors.secondaryContainer,
                        contentColor = colors.onSecondaryContainer,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .zIndex(2.5f)
                            .padding(bottom = scrollTopBottom)
                            .size(44.dp)
                            .graphicsLayer {
                                scaleX = s
                                scaleY = s
                                alpha = t
                                shadowElevation = (6.dp * shadowT).toPx()
                                shape = CircleShape
                                clip = false
                            }
                            .semantics { contentDescription = "Scroll to top" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_arrow_up), contentDescription = null, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }

            BatchDownloadDock(
                selectedAlbums = selectedAlbums,
                cardOpen = selectedAlbum != null,
                batchState = batchState,
                prefs = prefs,
                covers = covers,
                byTags = groupByArtist,
                onSelectAll = { selectAllVisibleAlbums() },
                onInvertSelection = { invertAlbumSelection() },
                onClearSelection = { clearSelection() },
                onStartedBatch = { clearSelection() },
                onAlbumUpdated = {
                    runOnUiThread {
                        library.invalidate()
                        rebuildList()
                        recountChips()
                    }
                },
                onHeightChanged = { dockHeightPx = it },
                modifier = Modifier.align(Alignment.BottomCenter).zIndex(3.5f),
                rootHeightPx = rootHeightPx,
                pickTopPx = headerHeightPx,
            )
            // While a batch waits on a pick, touches outside the card do nothing
            if (batchState.running && batchState.pick != null && selectedAlbum == null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .zIndex(3.4f)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                            }
                        },
                )
            }

            AlbumCoverCard(
                album = selectedAlbum,
                byTags = groupByArtist,
                covers = covers,
                prefs = prefs,
                taskState = taskState,
                onDismiss = { selectedAlbum = null },
                onDownloadCompleted = {
                    runOnUiThread {
                        library.invalidate()
                        rebuildList()
                        recountChips()
                        refreshSelectedAlbum()
                    }
                },
                onCoverFilesSynced = {
                    runOnUiThread {
                        library.invalidate()
                        rebuildList()
                        recountChips()
                        refreshSelectedAlbum()
                    }
                },
                modifier = Modifier.zIndex(4f),
            )
        }
    }

    companion object {
        private const val LEAD_ROWS = 16
    }
}
