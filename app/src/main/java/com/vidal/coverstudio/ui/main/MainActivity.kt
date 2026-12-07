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
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.model.AlbumLibrary
import com.vidal.coverstudio.model.Filter
import com.vidal.coverstudio.model.FormatChip
import com.vidal.coverstudio.model.MusicFolder
import com.vidal.coverstudio.model.Sort
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.net.ArtworkM8tecApi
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
import com.vidal.coverstudio.util.rememberPref
import java.text.NumberFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class MainActivity : ComponentActivity() {

    private val prefs by lazy { getSharedPreferences(AppPrefs.PREFS_NAME, MODE_PRIVATE) }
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
    private var missingPermission by mutableStateOf(false)

    private var query by mutableStateOf("")
    private var searching by mutableStateOf(false)
    private var currentSort by mutableStateOf(Sort.ALBUM)
    private var sortAsc by mutableStateOf(true)
    private var groupByArtist by mutableStateOf(false)
    private var selectedParentFilter by mutableStateOf<Filter?>(null)
    private var selectedFormatFilter by mutableStateOf<String?>(null)
    private var invertFilter by mutableStateOf(false)
    private var parentCounts by mutableStateOf(IntArray(Filter.PARENTS.size))
    private var formatChips by mutableStateOf<List<FormatChip>>(emptyList())

    private var fadeCountsTrigger by mutableIntStateOf(0)
    private var renderTick by mutableLongStateOf(0L)
    private var listResetTick by mutableLongStateOf(0L)
    private var chipScrollResetTick by mutableIntStateOf(0)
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

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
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

        val initialSort = AppPrefs.sort(prefs)
        val initialAsc = AppPrefs.sortAsc(prefs, initialSort)
        val initialByArtist = AppPrefs.groupByArtist(prefs)
        library.setSort(initialSort, initialAsc)
        library.syncGroupByArtist(initialByArtist)
        currentSort = initialSort
        sortAsc = initialAsc
        groupByArtist = initialByArtist

        handledScanDoneId = ScanJob.state.value.done?.id ?: 0L
        appliedScanDoneId = handledScanDoneId
        availabilityIntroDone = prefs.getBoolean(AvailabilityChecker.PREF_INTRO_DONE, false) ||
            AnimatedAvailability.checkedCount > 0
        handledRefined = ScanJob.state.value.refined
        missingPermission = folders.isNotEmpty() && !MediaPermissions.hasAudio(this)
        if (ScanJob.tracksSnapshot().isEmpty()) {
            if (folders.isNotEmpty()) ScanJob.request(this)
        } else {
            syncTracksFromJob()
        }
        if (folders.isNotEmpty() && !MediaPermissions.hasAudio(this) && !prefs.getBoolean(AppPrefs.MEDIA_PERM_ASKED, false)) {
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
        val introNow = prefs.getBoolean(AvailabilityChecker.PREF_INTRO_DONE, false) ||
            AnimatedAvailability.checkedCount > 0
        if (introNow != availabilityIntroDone) availabilityIntroDone = introNow
        val newByArtist = AppPrefs.groupByArtist(prefs)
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

    private fun isAwaitingFirstCheck(tracks: List<Track> = allTracks): Boolean =
        !availabilityIntroDone &&
            !prefs.getBoolean(AvailabilityChecker.PREF_INTRO_DONE, false) &&
            !AvailabilityChecker.state.value.firstCheckPrompt &&
            AppPrefs.animEnabled(prefs) &&
            tracks.isNotEmpty() &&
            !(AvailabilityChecker.state.value.running && AvailabilityChecker.state.value.revealMode)

    private fun visibleSourceTracks(tracks: List<Track> = allTracks): List<Track> {
        val check = AvailabilityChecker.state.value
        if (check.running && check.revealMode) {
            val revealed = AvailabilityChecker.revealedKeys.value
            return if (revealed.isEmpty()) emptyList() else tracks.filter { it.albumKey in revealed }
        }
        if (isAwaitingFirstCheck(tracks)) return emptyList()
        return tracks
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
            selectedAlbum = AlbumLibrary.toAlbumItem(
                AlbumLibrary.Row.Group(cur.key, tracks, 0, artist = false, parent = null, shown = tracks, open = false),
            )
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
        tree = library.buildTree(visibleSourceTracks())
        searching = library.query.isNotEmpty()
        renderTick++
    }

    private fun recountChips() {
        val counts = library.counts(visibleSourceTracks(), Filter.PARENTS)
        parentCounts = counts.parentCounts
        formatChips = counts.formatChips
    }

    private fun finishAvailabilityIntro() {
        availabilityIntroDone = true
        prefs.edit().putBoolean(AvailabilityChecker.PREF_INTRO_DONE, true).apply()
    }

    private fun skipFirstAvailabilityCheck() {
        finishAvailabilityIntro()
        rebuildList()
        recountChips()
    }

    private fun startFirstAvailabilityCheck() {
        requestNotificationsIfNeeded()
        when (val res = AvailabilityChecker.start(this, library.sortedAlbums(allTracks), revealMode = true)) {
            is AvailabilityChecker.StartResult.Started ->
                toast(if (res.count == 1) "Checking 1 album for animated artwork" else "Checking ${res.count} albums for animated artwork")
            AvailabilityChecker.StartResult.Busy ->
                toast("Can't check now. Wait until the current download finishes.")
            AvailabilityChecker.StartResult.NothingToCheck -> {
                finishAvailabilityIntro()
                rebuildList()
                recountChips()
                toast("Every album has already been checked.")
            }
        }
    }

    private fun rescan() {
        if (CoverDownloadManager.isBusy()) {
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
        done.result.errors.firstOrNull()?.let { toast("Can't scan $it") }
        val snapshot = ScanJob.tracksSnapshot()
        val expectedGen = listStateGen
        val sourceTracks = visibleSourceTracks(snapshot)
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
            library.invalidate()
            val lead = library.leadTracks(snapshot, LEAD_ROWS)
            val (builtTree, builtCounts) = library.buildTreeAndCounts(sourceTracks, Filter.PARENTS)
            val sortedForCheck = library.sortedAlbums(snapshot)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (expectedGen == listStateGen) {
                    allTracks = snapshot
                    pruneSelection(snapshot)
                    tree = builtTree
                    parentCounts = builtCounts.parentCounts
                    formatChips = builtCounts.formatChips
                    searching = library.query.isNotEmpty()
                    renderTick++
                    listResetTick++
                } else {
                    syncTracksFromJob()
                }
                appliedScanDoneId = done.id
                fadeCountsTrigger++
                // Settings > Animated artwork > "Check new albums after scan"
                if (availabilityIntroDone && AppPrefs.animEnabled(prefs) && AppPrefs.animCheckAfterScan(prefs)) {
                    AvailabilityChecker.start(this@MainActivity, sortedForCheck)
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
        if (AvailabilityChecker.state.value.running) return
        AvailabilityChecker.dismissFirstCheckPrompt()
        val skipCheck = !AppPrefs.animEnabled(prefs) ||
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

    private fun toggleParentFilter(f: Filter) {
        val next = if (library.parentFilter?.key == f.key) null else f
        if (library.setParentFilter(next)) {
            listStateGen++
            selectedParentFilter = library.parentFilter
            selectedFormatFilter = library.formatFilter
            invertFilter = library.inverted
            rebuildList()
            recountChips()
            listResetTick++
            chipScrollResetTick++
        }
    }

    private fun toggleFormatFilter(fmt: String) {
        val next = if (library.formatFilter == fmt) null else fmt
        if (library.setFormatFilter(next)) {
            listStateGen++
            selectedFormatFilter = library.formatFilter
            rebuildList()
            recountChips()
            listResetTick++
            chipScrollResetTick++
        }
    }

    private fun toggleInvertFilter() {
        if (library.setInverted(!library.inverted)) {
            listStateGen++
            invertFilter = library.inverted
            rebuildList()
            recountChips()
            listResetTick++
            chipScrollResetTick++
        }
    }

    private fun downloadAvailableAfterFirstCheck() {
        availabilityIntroDone = true
        if (library.parentFilter?.key != Filter.ANIMATED_AVAILABLE.key || library.formatFilter != null || library.inverted) {
            library.setParentFilter(Filter.ANIMATED_AVAILABLE)
            listStateGen++
            selectedParentFilter = library.parentFilter
            selectedFormatFilter = library.formatFilter
            invertFilter = library.inverted
            rebuildList()
            recountChips()
            listResetTick++
            chipScrollResetTick++
        }
        selectedAlbum = null
        selectedAlbumKeys = AlbumLibrary.visibleAlbums(tree).mapTo(LinkedHashSet()) { it.key }
        AvailabilityChecker.dismissFirstCheckPrompt()
    }

    // ---------------------------------------------------------------- multi-selection

    private fun toggleAlbumSelection(key: String) {
        if (CoverDownloadManager.batchState.value.running || AvailabilityChecker.state.value.running) return
        AvailabilityChecker.dismissFirstCheckPrompt()
        selectedAlbum = null
        selectedAlbumKeys = if (key in selectedAlbumKeys) selectedAlbumKeys - key else selectedAlbumKeys + key
    }

    private fun toggleArtistSelection(node: AlbumLibrary.GroupNode) {
        if (CoverDownloadManager.batchState.value.running || AvailabilityChecker.state.value.running) return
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
                    var snapTracks = visibleSourceTracks()
                    var result = withContext(Dispatchers.Default) {
                        if (!library.updateQuery(q)) return@withContext null
                        library.buildTreeAndCounts(snapTracks, Filter.PARENTS)
                    } ?: return@collectLatest
                    val latestTracks = visibleSourceTracks()
                    if (latestTracks != snapTracks) {
                        snapTracks = latestTracks
                        result = withContext(Dispatchers.Default) {
                            library.buildTreeAndCounts(snapTracks, Filter.PARENTS)
                        }
                    }
                    tree = result.first
                    parentCounts = result.second.parentCounts
                    formatChips = result.second.formatChips
                    searching = library.query.isNotEmpty()
                    listResetTick++
                    listState.scrollToItem(0)
                }
        }

        val checkState by AvailabilityChecker.state.collectAsStateWithLifecycle()

        LaunchedEffect(chipScrollResetTick) {
            if (chipScrollResetTick > 0) listState.scrollToItem(0)
        }

        LaunchedEffect(checkState.running) {
            if (checkState.running) {
                selectedAlbum = null
                clearSelection()
            }
        }

        // First-run progressive reveal: fill the lists and chip counts 1 by 1 as each album finishes checking
        LaunchedEffect(checkState.running, checkState.revealMode) {
            if (!checkState.running || !checkState.revealMode) return@LaunchedEffect
            AvailabilityChecker.revealedKeys.collect { revealed ->
                val cur = AvailabilityChecker.state.value
                if (!cur.running || !cur.revealMode) return@collect
                val snapAll = allTracks
                val visible = if (revealed.isEmpty()) emptyList() else snapAll.filter { it.albumKey in revealed }
                val result = withContext(Dispatchers.Default) { library.buildTreeAndCounts(visible, Filter.PARENTS) }
                val stillRevealing = AvailabilityChecker.state.value.let { it.running && it.revealMode }
                if (stillRevealing && allTracks === snapAll) {
                    tree = result.first
                    parentCounts = result.second.parentCounts
                    formatChips = result.second.formatChips
                    renderTick++
                }
            }
        }

        // Availability chips ("Animated available") and their counts follow the availability cache;
        // at most one refresh a second while a regular background check runs
        LaunchedEffect(Unit) {
            AnimatedAvailability.version.drop(1).conflate().collect {
                val curCheck = AvailabilityChecker.state.value
                if (curCheck.running && curCheck.revealMode) return@collect
                val snapTracks = visibleSourceTracks()
                val usesAvailability = library.parentFilter?.key in Filter.AVAILABILITY_KEYS
                val result = withContext(Dispatchers.Default) { library.buildTreeAndCounts(snapTracks, Filter.PARENTS) }
                if (visibleSourceTracks() == snapTracks) {
                    if (usesAvailability) {
                        tree = result.first
                        renderTick++
                    }
                    parentCounts = result.second.parentCounts
                    formatChips = result.second.formatChips
                }
                delay(1000)
            }
        }

        LaunchedEffect(checkState.finishedId) {
            if (checkState.finishedId > handledCheckId) {
                handledCheckId = checkState.finishedId
                if (!availabilityIntroDone && prefs.getBoolean(AvailabilityChecker.PREF_INTRO_DONE, false)) {
                    availabilityIntroDone = true
                }
                if (checkState.firstCheckPrompt) {
                    library.setParentFilter(Filter.ANIMATED_AVAILABLE)
                    listStateGen++
                    selectedParentFilter = library.parentFilter
                    selectedFormatFilter = library.formatFilter
                    invertFilter = library.inverted
                    rebuildList()
                    recountChips()
                    listResetTick++
                    chipScrollResetTick++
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
            val snapTracks = visibleSourceTracks()
            val result = withContext(Dispatchers.Default) {
                library.invalidate()
                library.buildTreeAndCounts(snapTracks, Filter.PARENTS)
            }
            if (visibleSourceTracks() == snapTracks) {
                tree = result.first
                parentCounts = result.second.parentCounts
                formatChips = result.second.formatChips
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

        val animEnabled = rememberPref(prefs) { AppPrefs.animEnabled(this) }
        LaunchedEffect(animEnabled) {
            if (!animEnabled && !availabilityIntroDone && allTracks.isNotEmpty()) {
                rebuildList()
                recountChips()
            }
        }
        val revealing = checkState.running && checkState.revealMode
        val awaitingAvailabilityCheck = folders.isNotEmpty() && !missingPermission && !scanning && !revealing &&
            !availabilityIntroDone && animEnabled && allTracks.isNotEmpty()
        val showLibraryControls = folders.isNotEmpty() && !missingPermission && !awaitingAvailabilityCheck &&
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
                awaitingAvailabilityCheck = awaitingAvailabilityCheck,
                revealing = revealing,
                totalAlbumCount = totalAlbumCount,
                nf = nf,
                allTracks = allTracks,
                tree = tree,
                library = library,
                activeCardAlbumKey = selectedAlbum?.key,
                selectedAlbumKeys = selectedAlbumKeys,
                canSelect = !batchState.running && !taskState.running && !checkState.running,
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
                onStartAvailabilityCheck = { startFirstAvailabilityCheck() },
                onSkipAvailabilityCheck = { skipFirstAvailabilityCheck() },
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
                selectedFormat = selectedFormatFilter,
                inverted = invertFilter,
                fadeCountsTrigger = fadeCountsTrigger,
                nf = nf,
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
                        prefs.edit().putString(AppPrefs.SORT, nextSort.key).putBoolean(AppPrefs.SORT_ASC, asc).apply()
                        rebuildList()
                        listResetTick++
                    }
                },
                onToggleParent = { toggleParentFilter(it) },
                onToggleFormat = { toggleFormatFilter(it) },
                onToggleInvert = { toggleInvertFilter() },
                onMeasuredHeight = { headerHeightPx = it },
                modifier = Modifier.zIndex(2f),
            )

            Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(surfaces.screen).zIndex(3f))

            val showTopBtn = showScrollToTop && folders.isNotEmpty() && selectedAlbum == null && !reportExpanded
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
                batchState = batchState,
                prefs = prefs,
                covers = covers,
                byTags = groupByArtist,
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
