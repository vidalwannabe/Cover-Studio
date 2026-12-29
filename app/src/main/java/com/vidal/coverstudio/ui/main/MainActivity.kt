package com.vidal.coverstudio.ui.main

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.AnimatedAvailability
import com.vidal.coverstudio.cover.AvailabilityChecker
import com.vidal.coverstudio.cover.CoverDownloadManager
import com.vidal.coverstudio.cover.CoverLoader
import com.vidal.coverstudio.cover.MusicHoardersPicker
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.model.AlbumLibrary
import com.vidal.coverstudio.model.Filter
import com.vidal.coverstudio.model.FilterCounts
import com.vidal.coverstudio.model.FormatChip
import com.vidal.coverstudio.model.MusicFolder
import com.vidal.coverstudio.model.Sort
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.scan.MediaPermissions
import com.vidal.coverstudio.scan.ScanDone
import com.vidal.coverstudio.scan.ScanJob
import com.vidal.coverstudio.ui.NavDeadZone
import com.vidal.coverstudio.ui.settings.SettingsActivity
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.AppTheme
import com.vidal.coverstudio.ui.theme.Appearance
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.prepareWindow
import com.vidal.coverstudio.ui.theme.toast
import com.vidal.coverstudio.util.AppPrefs
import com.vidal.coverstudio.util.CrashLog
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext
import com.vidal.coverstudio.ui.UpdateDialog
import com.vidal.coverstudio.ui.WhatsNewDialog
import com.vidal.coverstudio.update.Updater

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class MainActivity : ComponentActivity() {

    private val prefs by lazy { AppPrefs.of(this) }
    private val nf: NumberFormat = NumberFormat.getIntegerInstance(Locale.US)
    private val deadZone = NavDeadZone(this)
    private lateinit var covers: CoverLoader
    private val library = AlbumLibrary()

    private var appearance by mutableStateOf(Appearance("system", dynamic = false, black = false))
    private var folders by mutableStateOf<List<MusicFolder>>(emptyList())
    private var allTracks by mutableStateOf<List<Track>>(emptyList())
    private var tree by mutableStateOf<List<AlbumLibrary.GroupNode>>(emptyList())
    private var selectedAlbum by mutableStateOf<AlbumItem?>(null)
    private var selectedAlbumKeys by mutableStateOf<Set<String>>(emptySet())
    /** The Downloads screen, opened from the header's download button. */
    private var downloadsOpen by mutableStateOf(false)
    private var missingPermission by mutableStateOf(false)

    private var query by mutableStateOf("")
    private var searching by mutableStateOf(false)
    private var currentSort by mutableStateOf(Sort.MODIFIED)
    private var sortAsc by mutableStateOf(false)
    private var groupByArtist by mutableStateOf(false)
    private var selectedParentFilter by mutableStateOf<Filter?>(Filter.ALL)
    private var selectedFormatFilters by mutableStateOf<List<String>>(emptyList())
    private var missingFilter by mutableStateOf(false)
    private var missingCount by mutableIntStateOf(0)
    private var parentCounts by mutableStateOf(IntArray(Filter.PARENTS.size))
    private var formatChips by mutableStateOf<List<FormatChip>>(emptyList())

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
            requestNotificationsIfNeeded()
        } else {
            missingPermission = true
            mediaPermissions.launch(scanAndNotificationPermissions())
        }
    }

    private val mediaPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        prefs.edit().putBoolean(AppPrefs.MEDIA_PERM_ASKED, true).apply()
        val hasAudio = MediaPermissions.hasAudio(this)
        missingPermission = folders.isNotEmpty() && !hasAudio
        if (hasAudio && folders.isNotEmpty()) {
            rescan()
        } else if (!hasAudio) {
            toast("Media permission is needed to list albums via MediaStore.")
        }
    }

    private val notificationsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private fun needsNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    private fun requestNotificationsIfNeeded() {
        if (needsNotificationPermission()) notificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Media permissions for the scan, followed by notifications when they aren't granted yet. */
    private fun scanAndNotificationPermissions(): Array<String> =
        if (needsNotificationPermission()) {
            MediaPermissions.allScanPermissions() + Manifest.permission.POST_NOTIFICATIONS
        } else {
            MediaPermissions.allScanPermissions()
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

        val initialSort = AppPrefs.sort(prefs)
        val initialAsc = AppPrefs.sortAsc(prefs, initialSort)
        val initialByArtist = AppPrefs.groupByArtist(prefs)
        library.setParentFilter(Filter.ALL)
        library.setSort(initialSort, initialAsc)
        library.updateGroupByArtist(initialByArtist)
        currentSort = initialSort
        sortAsc = initialAsc
        groupByArtist = initialByArtist
        selectedParentFilter = library.parentFilter

        handledScanDoneId = ScanJob.state.value.done?.id ?: 0L
        appliedScanDoneId = handledScanDoneId
        // Only a started check or a swipe ends the intro. Albums looked up in the card or downloaded
        // also count as checked, so the checked count can't stand in for it.
        availabilityIntroDone = prefs.getBoolean(AvailabilityChecker.PREF_INTRO_DONE, false)
        handledRefined = ScanJob.state.value.refined
        missingPermission = folders.isNotEmpty() && !MediaPermissions.hasAudio(this)
        if (ScanJob.tracksSnapshot().isEmpty()) {
            if (folders.isNotEmpty()) ScanJob.request(this)
        } else {
            syncTracksFromJob()
        }
        if (folders.isNotEmpty() && !MediaPermissions.hasAudio(this) && !prefs.getBoolean(AppPrefs.MEDIA_PERM_ASKED, false)) {
            mediaPermissions.launch(scanAndNotificationPermissions())
        }

        setContent {
            AppTheme(appearance) { Screen(); WhatsNewDialog(); UpdateDialog() }
        }
    }

    override fun onStart() {
        super.onStart()
        Updater.onScreenStart(this)
        appearance = Appearance.load(this)
        reloadFolders()
        missingPermission = folders.isNotEmpty() && !MediaPermissions.hasAudio(this)
        if (leftAtTop) {
            pinTopUntil = SystemClock.uptimeMillis() + 1500
            pinTopRequest++
        }
        val introNow = prefs.getBoolean(AvailabilityChecker.PREF_INTRO_DONE, false)
        if (introNow != availabilityIntroDone) availabilityIntroDone = introNow
        val newByArtist = AppPrefs.groupByArtist(prefs)
        if (library.updateGroupByArtist(newByArtist)) {
            listStateGen++
            groupByArtist = newByArtist
            rebuildList()
            listResetTick++
        }
        syncTracksFromJob()
        if (ScanJob.needsRescan && !ScanJob.running && !CoverDownloadManager.isBusy()) {
            ScanJob.needsRescan = false
            rescan()
        }
    }

    override fun onStop() {
        leftAtTop = listStateRef?.let { it.firstVisibleItemIndex == 0 && it.firstVisibleItemScrollOffset == 0 } == true
        Updater.onScreenStop(this)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // Back from the "install unknown apps" screen with the permission granted: install the update
        Updater.pending?.let { f -> if (packageManager.canRequestPackageInstalls()) Updater.install(this, f) }
        if (MusicHoardersPicker.isWaiting()) {
            window.decorView.postDelayed(
                {
                    if (hasWindowFocus() && MusicHoardersPicker.isWaiting()) {
                        MusicHoardersPicker.cancel(this)
                    }
                },
                500L,
            )
        }
    }

    override fun onDestroy() {
        if (isFinishing) MusicHoardersPicker.cancel(this)
        super.onDestroy()
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (deadZone.swallow(e)) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            pinTopUntil = 0L
            if (searchFocused) {
                val loc = IntArray(2)
                window.decorView.getLocationOnScreen(loc)
                val pt = Offset(e.rawX - loc[0], e.rawY - loc[1])
                if (!searchBounds.contains(pt)) {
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
        if (node != null) {
            selectedAlbum = AlbumLibrary.toAlbumItem(node.row)
            return
        }
        val tracks = allTracks.filter { it.albumKey == cur.key }
        if (tracks.isNotEmpty()) {
            selectedAlbum = AlbumLibrary.toAlbumItem(AlbumLibrary.Group(cur.key, tracks))
        }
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
        applyCounts(library.counts(allTracks, Filter.PARENTS))
    }

    private fun applyCounts(counts: FilterCounts) {
        parentCounts = counts.parentCounts
        formatChips = counts.formatChips
        missingCount = counts.missingCount
    }

    /** Builds the tree and chip counts off the main thread; null when the tracks changed meanwhile. */
    private suspend fun buildTreeAndCountsForTracks(invalidate: Boolean = false): Pair<List<AlbumLibrary.GroupNode>, FilterCounts>? {
        val snapTracks = allTracks
        val result = withContext(Dispatchers.Default) {
            if (invalidate) library.invalidate()
            library.buildTreeAndCounts(snapTracks, Filter.PARENTS)
        }
        return result.takeIf { allTracks == snapTracks }
    }

    private fun finishAvailabilityIntro() {
        availabilityIntroDone = true
        prefs.edit().putBoolean(AvailabilityChecker.PREF_INTRO_DONE, true).apply()
    }

    private fun startAvailabilityCheck() {
        requestNotificationsIfNeeded()
        when (val res = AvailabilityChecker.start(this, library.sortedAlbums(allTracks))) {
            is AvailabilityChecker.StartResult.Started -> {
                // The prompt card leaves as soon as the check starts; the dock shows its progress
                finishAvailabilityIntro()
                toast(if (res.count == 1) "Checking 1 album for animated artwork" else "Checking ${res.count} albums for animated artwork")
            }
            AvailabilityChecker.StartResult.Busy ->
                toast("Can't check now. Wait until the current download finishes.")
            AvailabilityChecker.StartResult.NothingToCheck -> {
                finishAvailabilityIntro()
                toast("Every album has already been checked.")
            }
        }
    }

    /** Header Rescan button (moved here from Settings > Library, as in TTML Studio). */
    private fun rescanFromHeader() {
        if (folders.isEmpty()) return
        if (!MediaPermissions.hasAudio(this)) {
            mediaPermissions.launch(MediaPermissions.allScanPermissions())
            return
        }
        ScanJob.needsRescan = false
        rescan()
    }

    private fun rescan() {
        if (CoverDownloadManager.isBusy()) {
            // Runs the next time the app comes to the front with nothing downloading
            ScanJob.needsRescan = true
            toast("Wait until the cover download finishes.")
            return
        }
        selectedAlbum = null
        clearSelection()
        ScanJob.request(this)
    }

    private fun refreshAfterCoverChange() {
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            library.invalidate()
            rebuildList()
            recountChips()
            refreshSelectedAlbum()
        }
    }

    private fun onScanDone(done: ScanDone) {
        missingPermission = done.missingPermission
        if (done.result.failed) toast("Couldn't scan the library. Try again.")
        val snapshot = ScanJob.tracksSnapshot()
        val expectedGen = listStateGen
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
            library.invalidate()
            val (builtTree, builtCounts) = library.buildTreeAndCounts(snapshot, Filter.PARENTS)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (expectedGen == listStateGen) {
                    allTracks = snapshot
                    pruneSelection(snapshot)
                    tree = builtTree
                    applyCounts(builtCounts)
                    searching = library.query.isNotEmpty()
                    renderTick++
                    listResetTick++
                } else {
                    syncTracksFromJob()
                }
                appliedScanDoneId = done.id
                fadeCountsTrigger++
            }
            covers.preload(builtTree.take(LEAD_ROWS).map { it.row.tracks.first() })
        }.start()
    }

    /**
     * Opens the album card right away. The card itself searches animated and static artwork, with a
     * loading state and Retry, and switches to Static when the album has no animated artwork.
     */
    private fun openAlbum(album: AlbumItem) {
        if (AvailabilityChecker.state.value.running) return
        AvailabilityChecker.dismissFirstCheckPrompt()
        selectedAlbum = album
    }

    private fun toggleGroupOpen(key: String) {
        tree = library.toggleOpen(tree, key)
    }

    /** Reads the library's filters back into the UI and jumps the list and chips to the top. */
    private fun onFiltersChanged() {
        listStateGen++
        selectedParentFilter = library.parentFilter
        selectedFormatFilters = library.formatFilters
        missingFilter = library.missing
        // Back to the top in the same frame as the new list (see jumpListToTop)
        jumpListToTop()
        rebuildList()
        recountChips()
        listResetTick++
    }

    /**
     * Puts the list back at its top on the next layout, the one that shows the new rows. Scrolling
     * after the change instead shows one frame where the list follows its old first row to wherever
     * that row moved (often mid-list) before it jumps up: the screen flashes, and the header
     * collapses and opens again.
     */
    private fun jumpListToTop() {
        listStateRef?.requestScrollToItem(0)
    }

    private fun toggleParentFilter(f: Filter) {
        val deselect = f.key != Filter.ALL.key && library.parentFilter?.key == f.key
        val next = if (f.key == Filter.ALL.key || deselect) Filter.ALL else f
        // Turning a stackable parent off keeps the format chips stacked on it
        val keepFormats = if (deselect) f.stackable else next.stackable
        if (library.setParentFilter(next, keepFormats)) {
            onFiltersChanged()
        }
    }

    private fun toggleFormatFilter(fmt: String) {
        if (library.toggleFormatFilter(fmt)) {
            onFiltersChanged()
        }
    }

    private fun toggleMissingFilter() {
        if (library.setMissing(!library.missing)) {
            onFiltersChanged()
        }
    }

    private fun downloadAvailableAfterFirstCheck() {
        availabilityIntroDone = true
        if (library.parentFilter?.key != Filter.ANIMATED_AVAILABLE.key || library.formatFilters.isNotEmpty()) {
            library.setParentFilter(Filter.ANIMATED_AVAILABLE)
            onFiltersChanged()
        }
        selectedAlbum = null
        selectedAlbumKeys = AlbumLibrary.visibleAlbums(tree).mapTo(LinkedHashSet()) { it.key }
        AvailabilityChecker.dismissFirstCheckPrompt()
    }

    // ---------------------------------------------------------------- multi-selection

    private fun toggleAlbumSelection(key: String) {
        if (AvailabilityChecker.state.value.running) return
        AvailabilityChecker.dismissFirstCheckPrompt()
        selectedAlbum = null
        selectedAlbumKeys = if (key in selectedAlbumKeys) selectedAlbumKeys - key else selectedAlbumKeys + key
    }

    private fun toggleArtistSelection(node: AlbumLibrary.GroupNode) {
        if (AvailabilityChecker.state.value.running) return
        AvailabilityChecker.dismissFirstCheckPrompt()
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
        val downloadSession by CoverDownloadManager.session.collectAsStateWithLifecycle()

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
        // Declared last so it wins over clearing the selection, which stays behind the Downloads screen
        BackHandler(enabled = selectedAlbum == null && downloadsOpen) {
            downloadsOpen = false
        }

        LaunchedEffect(Unit) {
            // What the list shows now: a search cut short by the next keystroke already changed the
            // library's query, so that alone can't tell whether the list is up to date
            var shownQuery = library.query
            snapshotFlow { query }
                .drop(1)
                .collectLatest { q ->
                    var snapTracks = allTracks
                    var result = withContext(Dispatchers.Default) {
                        library.updateQuery(q)
                        if (library.query == shownQuery) null else library.buildTreeAndCounts(snapTracks, Filter.PARENTS)
                    } ?: return@collectLatest
                    val latestTracks = allTracks
                    if (latestTracks != snapTracks) {
                        snapTracks = latestTracks
                        result = withContext(Dispatchers.Default) {
                            library.buildTreeAndCounts(snapTracks, Filter.PARENTS)
                        }
                    }
                    listState.requestScrollToItem(0)
                    tree = result.first
                    applyCounts(result.second)
                    shownQuery = library.query
                    searching = shownQuery.isNotEmpty()
                    listResetTick++
                }
        }

        val checkState by AvailabilityChecker.state.collectAsStateWithLifecycle()

        LaunchedEffect(checkState.running) {
            if (checkState.running) {
                selectedAlbum = null
                clearSelection()
            }
        }

        // Availability chips ("Animation available") and their counts follow the availability cache;
        // at most one refresh a second while a background check runs
        LaunchedEffect(Unit) {
            AnimatedAvailability.version.drop(1).conflate().collect {
                val usesAvailability = library.parentFilter?.key in Filter.AVAILABILITY_KEYS
                buildTreeAndCountsForTracks()?.let { (builtTree, counts) ->
                    if (usesAvailability) {
                        tree = builtTree
                        renderTick++
                    }
                    applyCounts(counts)
                }
                delay(1000)
            }
        }

        LaunchedEffect(checkState.finishedId) {
            if (checkState.finishedId > handledCheckId) {
                handledCheckId = checkState.finishedId
                availabilityIntroDone = true
                if (checkState.firstCheckPrompt) {
                    library.setParentFilter(Filter.ANIMATED_AVAILABLE)
                    onFiltersChanged()
                } else {
                    checkState.finishedMessage?.let { toast(it) }
                    rebuildList()
                    recountChips()
                }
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
            buildTreeAndCountsForTracks(invalidate = true)?.let { (builtTree, counts) ->
                tree = builtTree
                applyCounts(counts)
                renderTick++
                refreshSelectedAlbum()
            }
        }

        var headerHeightPx by remember { mutableIntStateOf(0) }
        var dockHeightPx by remember { mutableIntStateOf(0) }
        var reportExpanded by remember { mutableStateOf(false) }
        LaunchedEffect(pinTopRequest, tree.size, headerHeightPx) {
            if (SystemClock.uptimeMillis() < pinTopUntil) listState.scrollToItem(0)
        }

        val selectedAlbums = remember(allTracks, selectedAlbumKeys, currentSort, sortAsc, groupByArtist, renderTick) {
            if (selectedAlbumKeys.isEmpty()) emptyList()
            else library.sortedAlbums(allTracks, selectedAlbumKeys)
        }

        val scanning = scanState.running
        val view = LocalView.current
        val density = LocalDensity.current
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // Follows the dock's height frame by frame via translationY (zero relayout),
        // dropping back down the instant the dock starts sliding out
        var lastDockPx by remember { mutableIntStateOf(0) }
        if (dockHeightPx > 0) lastDockPx = dockHeightPx
        val dockShownState = animateFloatAsState(
            if (dockHeightPx > 0) 1f else 0f,
            AppMotion.SpatialFloat,
            label = "dock shown",
        )
        val restBottom = navBottom + 16.dp
        val dockLiftPx = with(density) { ((lastDockPx.toDp() + 8.dp) - restBottom).toPx() }.coerceAtLeast(0f)
        val showScrollToTop by remember {
            derivedStateOf {
                listState.canScrollBackward &&
                    (listState.firstVisibleItemIndex > 1 || (listState.firstVisibleItemIndex == 1 && listState.firstVisibleItemScrollOffset > 120))
            }
        }

        val showCheckPromptCard = folders.isNotEmpty() && !missingPermission && !scanning &&
            !availabilityIntroDone && allTracks.isNotEmpty()
        val showLibraryControls = folders.isNotEmpty() && !missingPermission &&
            (!scanning || allTracks.isNotEmpty())
        val totalAlbumCount = remember(allTracks) { allTracks.distinctBy { it.albumKey }.size }

        var rootHeightPx by remember { mutableIntStateOf(0) }
        Box(Modifier.fillMaxSize().background(surfaces.screen).onSizeChanged { rootHeightPx = it.height }) {
            AlbumList(
                listState = listState,
                topPaddingPx = headerHeightPx,
                bottomPaddingPx = if (dockHeightPx > 0) dockHeightPx else with(density) { navBottom.roundToPx() },
                hasFolders = folders.isNotEmpty(),
                missingPermission = missingPermission,
                scanning = scanning,
                showCheckPromptCard = showCheckPromptCard,
                checkingAvailability = checkState.running,
                totalAlbumCount = totalAlbumCount,
                nf = nf,
                allTracks = allTracks,
                tree = tree,
                library = library,
                activeCardAlbumKey = selectedAlbum?.key,
                selectedAlbumKeys = selectedAlbumKeys,
                // Selecting stays on while the download queue runs: new albums join its end
                canSelect = !taskState.running && !checkState.running,
                groupByArtist = groupByArtist,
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
                onStartAvailabilityCheck = { startAvailabilityCheck() },
                onDismissCheckPrompt = { finishAvailabilityIntro() },
                onBindScrollUp = { scrollUpRef = it },
            )

            PinnedLibraryHeader(
                showLibraryControls = showLibraryControls,
                query = { query },
                searching = searching,
                sort = library.effectiveSort,
                ascending = sortAsc,
                byTags = groupByArtist,
                parents = Filter.PARENTS,
                parentCounts = parentCounts,
                selectedParent = selectedParentFilter,
                formatChips = formatChips,
                selectedFormats = selectedFormatFilters,
                missing = missingFilter,
                missingCount = missingCount,
                fadeCountsTrigger = fadeCountsTrigger,
                nf = nf,
                hasFolders = folders.isNotEmpty(),
                scanning = scanning,
                onRescan = { rescanFromHeader() },
                onOpenSettings = { openSettings() },
                downloadsRunning = batchState.running,
                downloadsProgress = { batchState.fraction.takeUnless { batchState.starting } },
                onOpenDownloads = {
                    if (searchFocused) focusManager.clearFocus(force = true)
                    downloadsOpen = true
                },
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
                        prefs.edit().putString(AppPrefs.SORT, nextSort.key).putBoolean(AppPrefs.SORT_ASC, asc).apply()
                        // Same jump to the top as a chip change, in the same frame as the new order
                        jumpListToTop()
                        rebuildList()
                        listResetTick++
                    }
                },
                onToggleParent = { toggleParentFilter(it) },
                onToggleFormat = { toggleFormatFilter(it) },
                onToggleMissing = { toggleMissingFilter() },
                onMeasuredHeight = { headerHeightPx = it },
                modifier = Modifier.zIndex(2f),
                // Past the first row the header stays fully collapsed
                scrollPx = { if (listState.firstVisibleItemIndex > 0) Int.MAX_VALUE else listState.firstVisibleItemScrollOffset },
            )

            Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(surfaces.screen).zIndex(3f))

            DownloadsScreen(
                visible = downloadsOpen,
                session = downloadSession,
                batchState = batchState,
                covers = covers,
                nf = nf,
                onBack = { downloadsOpen = false },
                // The session keeps albums as they were when queued; a scan since then replaced their tracks
                onOpenAlbum = { album ->
                    openAlbum(library.sortedAlbums(allTracks, setOf(album.key)).firstOrNull() ?: album)
                },
                modifier = Modifier.zIndex(3.2f),
            )

            val showTopBtn = showScrollToTop && folders.isNotEmpty() && selectedAlbum == null && !reportExpanded && !downloadsOpen
            val topBtnTState = animateFloatAsState(
                targetValue = if (showTopBtn) 1f else 0f,
                animationSpec = if (showTopBtn) AppMotion.SpatialFloat else tween(120),
                label = "scroll top visibility",
            )
            val topBtnMounted by remember { derivedStateOf { showTopBtn || topBtnTState.value > 0.002f } }
            if (topBtnMounted) {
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
                            .padding(bottom = restBottom)
                            .size(44.dp)
                            .graphicsLayer {
                                val t = topBtnTState.value.coerceIn(0f, 1f)
                                val s = 0.8f + 0.2f * t
                                // Shadow starts late so it never shows as a dark ring around a half-faded button
                                val shadowT = ((t - 0.35f) / 0.65f).coerceIn(0f, 1f)
                                translationY = -dockLiftPx * dockShownState.value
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
                downloadsOpen = downloadsOpen,
                batchState = batchState,
                prefs = prefs,
                covers = covers,
                onSelectAll = { selectAllVisibleAlbums() },
                onInvertSelection = { invertAlbumSelection() },
                onClearSelection = { clearSelection() },
                onStartedBatch = {
                    requestNotificationsIfNeeded()
                    clearSelection()
                },
                onAlbumUpdated = ::refreshAfterCoverChange,
                onHeightChanged = { dockHeightPx = it },
                onReportExpandedChanged = { reportExpanded = it },
                onDismissFirstCheckPrompt = { AvailabilityChecker.dismissFirstCheckPrompt() },
                onDownloadAvailableNow = { downloadAvailableAfterFirstCheck() },
                modifier = Modifier.align(Alignment.BottomCenter).zIndex(3.5f),
                rootHeightPx = rootHeightPx,
                pickTopPx = headerHeightPx,
            )
            // While a batch waits on a pick, touches outside the card do nothing
            if (batchState.pick != null && selectedAlbum == null) {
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
                covers = covers,
                prefs = prefs,
                taskState = taskState,
                onDismiss = { selectedAlbum = null },
                onDownloadCompleted = ::refreshAfterCoverChange,
                onCoverFilesSynced = ::refreshAfterCoverChange,
                onBeforeDownload = ::requestNotificationsIfNeeded,
                modifier = Modifier.zIndex(4f),
            )
        }
    }

    companion object {
        private const val LEAD_ROWS = 16
    }
}
