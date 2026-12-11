package com.vidal.coverstudio.ui.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.AnimatedAvailability
import com.vidal.coverstudio.cover.AvailabilityChecker
import com.vidal.coverstudio.model.AlbumLibrary
import com.vidal.coverstudio.model.MusicFolder
import com.vidal.coverstudio.net.AnimatedFormat
import com.vidal.coverstudio.net.AnimatedQualityPref
import com.vidal.coverstudio.net.StaticFormat
import com.vidal.coverstudio.net.StaticQuality
import com.vidal.coverstudio.scan.MediaPermissions
import com.vidal.coverstudio.scan.ScanJob
import com.vidal.coverstudio.ui.NavDeadZone
import com.vidal.coverstudio.ui.components.AppDropdownMenu
import com.vidal.coverstudio.ui.main.SessionCoverLookupCache
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.AppTheme
import com.vidal.coverstudio.ui.theme.Appearance
import com.vidal.coverstudio.ui.theme.LocalAppFonts
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.appVersionName
import com.vidal.coverstudio.ui.theme.groupItemColors
import com.vidal.coverstudio.ui.theme.groupItemShapes
import com.vidal.coverstudio.ui.theme.plural
import com.vidal.coverstudio.ui.theme.prepareWindow
import com.vidal.coverstudio.ui.UpdateDialog
import com.vidal.coverstudio.update.Updater
import com.vidal.coverstudio.util.AppPrefs
import java.text.NumberFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class SettingsActivity : ComponentActivity() {

    private val deadZone = NavDeadZone(this)
    override fun dispatchTouchEvent(e: MotionEvent): Boolean = !deadZone.swallow(e) && super.dispatchTouchEvent(e)
    private val prefs by lazy { getSharedPreferences(AppPrefs.PREFS_NAME, MODE_PRIVATE) }
    private val nf: NumberFormat = NumberFormat.getIntegerInstance(Locale.US)

    // Appearance & behavior
    private var theme by mutableStateOf("system")
    private var dynamic by mutableStateOf(false)
    private var black by mutableStateOf(false)
    private var browseGrid by mutableStateOf(AppPrefs.BROWSE_GRID_MIN)

    // Library
    private var folders by mutableStateOf<List<MusicFolder>>(emptyList())
    private var foldersExpanded by mutableStateOf(false)
    private var groupByArtist by mutableStateOf(false)

    // Downloads — Animated
    private var animName by mutableStateOf(AppPrefs.DEFAULT_COVER_NAME)
    private var animTall by mutableStateOf(true)
    private var animQuality by mutableStateOf(AnimatedQualityPref.Q2160_HEVC.key)
    private var animFormat by mutableStateOf("mp4")
    private var animDeepSearch by mutableStateOf(false)

    // Downloads — Static
    private var staticName by mutableStateOf(AppPrefs.DEFAULT_COVER_NAME)
    private var staticQuality by mutableStateOf("original")
    private var staticFormat by mutableStateOf("png")
    private var staticCaaPick by mutableStateOf(false)

    // About
    private var autoUpdate by mutableStateOf(false)

    private enum class SettingsPage { ROOT, APPEARANCE, LIBRARY, DOWNLOADS, ABOUT }
    private var page by mutableStateOf(SettingsPage.ROOT)

    private val folderPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data
        if (r.resultCode != RESULT_OK || uri == null) return@registerForActivityResult
        val added = MusicFolder.fromTreeResult(contentResolver, uri, r.data?.flags ?: 0)
        folders = MusicFolder.normalize(folders + added)
        commit()
    }

    private val notificationsPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    private val mediaPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        prefs.edit().putBoolean(AppPrefs.MEDIA_PERM_ASKED, true).apply()
        if (MediaPermissions.hasAudio(this) && folders.isNotEmpty()) {
            ScanJob.needsRescan = false
            ScanJob.request(this)
        } else if (!MediaPermissions.hasAudio(this)) {
            Toast.makeText(this, "Media permission is needed to list albums via MediaStore.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun requestNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationsPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = savedInstanceState?.getString("settingsPage")
            ?.let { name -> SettingsPage.entries.firstOrNull { it.name == name } }
            ?: SettingsPage.ROOT

        AnimatedAvailability.init(this)
        val look = Appearance.load(this)
        prepareWindow(this, look)
        theme = look.theme
        dynamic = look.dynamic
        black = look.black
        browseGrid = AppPrefs.browseGrid(prefs)

        folders = MusicFolder.load(prefs)
        groupByArtist = AppPrefs.groupByArtist(prefs)

        animName = AppPrefs.animName(prefs)
        animTall = AppPrefs.animTall(prefs)
        animQuality = AppPrefs.animQuality(prefs).key
        animFormat = AppPrefs.animFormat(prefs).key
        animDeepSearch = AppPrefs.animDeepSearch(prefs)

        staticName = AppPrefs.staticName(prefs)
        staticQuality = AppPrefs.staticQuality(prefs).key
        staticFormat = AppPrefs.staticFormat(prefs).key
        staticCaaPick = AppPrefs.staticCaaPick(prefs)
        autoUpdate = AppPrefs.autoUpdate(prefs)

        setContent {
            AppTheme(Appearance(theme, dynamic, black)) { Screen(); UpdateDialog() }
        }
    }

    override fun onStart() {
        super.onStart()
        Updater.onScreenStart(this)
    }

    override fun onResume() {
        super.onResume()
        // Back from the "install unknown apps" screen with the permission granted: install the update
        Updater.pending?.let { f -> if (packageManager.canRequestPackageInstalls()) Updater.install(this, f) }
    }

    override fun onStop() {
        Updater.onScreenStop(this)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("settingsPage", page.name)
    }

    private fun foldersChanged() = folders.map { it.encode() }.toSet() != MusicFolder.load(prefs).map { it.encode() }.toSet()

    private fun commit() {
        // Auto update was just turned on: look for a newer version now and report the result
        val updateTurnedOn = autoUpdate && !AppPrefs.autoUpdate(prefs)
        val cleanAnimName = AppPrefs.sanitizeCoverName(animName)
        val cleanStaticName = AppPrefs.sanitizeCoverName(staticName)
        if (cleanAnimName != AppPrefs.animName(prefs) || cleanStaticName != AppPrefs.staticName(prefs)) {
            ScanJob.needsRescan = true
        }
        if (foldersChanged()) {
            MusicFolder.save(prefs, folders)
            MusicFolder.releaseUnused(contentResolver, prefs)
            val kept = folders.map { it.docId }.toSet()
            ScanJob.folderCounts.keys.retainAll(kept)
            ScanJob.needsRescan = true
        }
        prefs.edit()
            .putString(AppPrefs.THEME, theme)
            .putBoolean(AppPrefs.DYNAMIC, dynamic)
            .putBoolean(AppPrefs.BLACK, black)
            .putInt(AppPrefs.BROWSE_GRID, browseGrid)
            .putBoolean(AppPrefs.GROUP_BY_ARTIST, groupByArtist)
            .putString(AppPrefs.ANIM_NAME, cleanAnimName)
            .putBoolean(AppPrefs.ANIM_TALL, animTall)
            .putString(AppPrefs.ANIM_QUALITY, animQuality)
            .putString(AppPrefs.ANIM_FORMAT, animFormat)
            .putBoolean(AppPrefs.ANIM_DEEP_SEARCH, animDeepSearch)
            .putString(AppPrefs.STATIC_NAME, cleanStaticName)
            .putString(AppPrefs.STATIC_QUALITY, staticQuality)
            .putString(AppPrefs.STATIC_FORMAT, staticFormat)
            .putBoolean(AppPrefs.STATIC_CAA_PICK, staticCaaPick)
            .putBoolean(AppPrefs.AUTO_UPDATE, autoUpdate)
            .apply()
        if (updateTurnedOn) Updater.checkAndOffer(this, quiet = false)
    }

    private fun removeFolder(f: MusicFolder) {
        folders = folders.filter { it.docId != f.docId }
        commit()
    }

    private fun pickFolders() {
        folderPicker.launch(MusicFolder.openTreeIntent())
    }

    private val titleStyle: TextStyle @Composable get() = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp, lineHeight = 21.sp)
    private val subtitleStyle: TextStyle @Composable get() = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, lineHeight = 19.sp)

    private val rowColors: ListItemColors
        @Composable get() = groupItemColors(LocalAppSurfaces.current.card)

    private val pillShapes @Composable get() = ButtonDefaults.shapes(shape = CircleShape)

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Screen() {
        val surfaces = LocalAppSurfaces.current
        BackHandler(enabled = page != SettingsPage.ROOT) { page = SettingsPage.ROOT }
        val pageTitle = when (page) {
            SettingsPage.ROOT -> "Settings"
            SettingsPage.APPEARANCE -> "Appearance\nand behavior"
            SettingsPage.LIBRARY -> "Library"
            SettingsPage.DOWNLOADS -> "Downloads"
            SettingsPage.ABOUT -> "About"
        }
        // "Appearance and behavior" breaks into two lines, so its bar grows to fit them
        val twoLineTitle = '\n' in pageTitle
        val barHeight by animateDpAsState(
            if (twoLineTitle) 104.dp else TopAppBarDefaults.TopAppBarExpandedHeight,
            AppMotion.SpatialDp,
            label = "settings bar height",
        )
        Scaffold(
            containerColor = surfaces.screen,
            topBar = {
                TopAppBar(
                    title = {
                        AnimatedContent(
                            targetState = pageTitle,
                            transitionSpec = { (fadeIn(tween(150)) togetherWith fadeOut(tween(100))).using(null) },
                            label = "settings title",
                        ) { t ->
                            Text(
                                t,
                                style = MaterialTheme.typography.headlineLargeEmphasized.copy(
                                    fontFamily = LocalAppFonts.current.display,
                                    fontSize = 30.sp,
                                    lineHeight = 34.sp,
                                    letterSpacing = (-0.01).em,
                                ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    expandedHeight = barHeight,
                    navigationIcon = {
                        FilledTonalIconButton(
                            onClick = { if (page == SettingsPage.ROOT) finish() else page = SettingsPage.ROOT },
                            shapes = IconButtonDefaults.shapes(shape = CircleShape),
                            modifier = Modifier.padding(start = 8.dp, end = 4.dp).size(48.dp),
                        ) {
                            Icon(painterResource(R.drawable.ic_back), contentDescription = "Back")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = surfaces.screen, scrolledContainerColor = surfaces.screen),
                )
            },
        ) { bars ->
            AnimatedContent(
                targetState = page,
                transitionSpec = {
                    val back = targetState == SettingsPage.ROOT
                    val slideSpec = AppMotion.SpatialIntOffset
                    val enter = slideInHorizontally(slideSpec) { w -> if (back) -w / 4 else w / 3 } + fadeIn(tween(180))
                    val exit = slideOutHorizontally(slideSpec) { w -> if (back) w / 3 else -w / 4 } + fadeOut(tween(130))
                    enter togetherWith exit
                },
                label = "settings page",
                modifier = Modifier.fillMaxSize().padding(top = bars.calculateTopPadding()),
            ) { current ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, bottom = bars.calculateBottomPadding() + 24.dp),
                ) {
                    when (current) {
                        SettingsPage.ROOT -> RootPage()
                        SettingsPage.APPEARANCE -> AppearancePage()
                        SettingsPage.LIBRARY -> LibraryPage()
                        SettingsPage.DOWNLOADS -> DownloadsPage()
                        SettingsPage.ABOUT -> AboutPage()
                    }
                }
            }
        }
    }

    @Composable
    private fun RootPage() {
        val version = remember { appVersionName() }
        val librarySummary = if (folders.isEmpty()) "No folders yet" else nf.plural(folders.size, "folder", "folders")
        Spacer(Modifier.height(8.dp))
        Group {
            item { CategoryRow("Appearance and behavior", "Theme, colors", R.drawable.ic_palette, it) { page = SettingsPage.APPEARANCE } }
            item { CategoryRow("Library", librarySummary, R.drawable.ic_folder, it) { page = SettingsPage.LIBRARY } }
            item { CategoryRow("Downloads", "Animated & static name, quality, format", R.drawable.ic_download, it) { page = SettingsPage.DOWNLOADS } }
            item { CategoryRow("About", "Version $version  \u00B7  Updates", R.drawable.ic_info, it) { page = SettingsPage.ABOUT } }
        }
    }

    @Composable
    private fun AppearancePage() {
        Header("Appearance")
        Group {
            val themeValues = listOf("system", "light", "dark")
            item {
                ChoiceRow("Theme", null, listOf("Follow system", "Light", "Dark"), themeValues.indexOf(theme).coerceAtLeast(0), it) { i ->
                    theme = themeValues[i]; commit()
                }
            }
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                item { SwitchRow("Dynamic colors", dynamic, it, AnnotatedString("Use colors from your wallpaper.")) { v -> dynamic = v; commit() } }
            }
            item { SwitchRow("Pure black", black, it, AnnotatedString("Black background in dark mode, for AMOLED screens.")) { v -> black = v; commit() } }
        }

        Header("Behavior")
        Group {
            item { BrowseGridRow(it) }
        }
    }

    /**
     * Columns in the static cover grid of Browse (card and batch dock): −, the number and + in a
     * [ButtonGroup] of connected buttons, one column at a time, like "Timing range" in TTML Studio.
     * The number pulses when it changes.
     */
    @Composable
    private fun BrowseGridRow(shapes: ListItemShapes) {
        val surfaces = LocalAppSurfaces.current
        val pulse = remember { Animatable(1f) }
        var shown by remember { mutableStateOf(browseGrid) }
        val bounce = MaterialTheme.motionScheme.fastSpatialSpec<Float>()
        LaunchedEffect(browseGrid) {
            if (browseGrid == shown) return@LaunchedEffect
            shown = browseGrid
            pulse.snapTo(0.88f)
            pulse.animateTo(1f, bounce)
        }
        fun step(by: Int) {
            val next = (browseGrid + by).coerceIn(AppPrefs.BROWSE_GRID_MIN, AppPrefs.BROWSE_GRID_MAX)
            if (next == browseGrid) return
            browseGrid = next
            commit()
        }
        val leading = ButtonGroupDefaults.connectedLeadingButtonShapes().let { IconButtonShapes(it.shape, it.pressedShape) }
        val trailing = ButtonGroupDefaults.connectedTrailingButtonShapes().let { IconButtonShapes(it.shape, it.pressedShape) }
        val middle = ButtonGroupDefaults.connectedMiddleButtonShapes().shape
        val less = remember { MutableInteractionSource() }
        val more = remember { MutableInteractionSource() }
        SegmentedListItem(
            shapes = shapes,
            colors = rowColors,
            contentPadding = PaddingValues(start = 20.dp, top = 14.dp, end = 12.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            supportingContent = { Text("How many columns the static cover grid shows when you browse covers.", style = subtitleStyle, color = MaterialTheme.colorScheme.onSurfaceVariant) },
            trailingContent = {
                ButtonGroup(
                    overflowIndicator = { menu -> ButtonGroupDefaults.OverflowIndicator(menu) },
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                ) {
                    customItem(
                        buttonGroupContent = {
                            FilledTonalIconButton(
                                onClick = { step(-1) },
                                enabled = browseGrid > AppPrefs.BROWSE_GRID_MIN,
                                shapes = leading,
                                interactionSource = less,
                                modifier = Modifier.animateWidth(less).height(44.dp).widthIn(min = 44.dp),
                            ) {
                                Icon(painterResource(R.drawable.ic_remove), contentDescription = "Fewer columns")
                            }
                        },
                        menuContent = {},
                    )
                    customItem(
                        buttonGroupContent = {
                            Surface(
                                shape = middle,
                                color = surfaces.inset,
                                modifier = Modifier.height(44.dp).widthIn(min = 64.dp).semantics { contentDescription = "Browse grid, $browseGrid columns" },
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp)) {
                                    Text(
                                        "$browseGrid",
                                        style = MaterialTheme.typography.titleLargeEmphasized.copy(fontFamily = LocalAppFonts.current.numbers, fontSize = 18.sp, fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.scale(pulse.value),
                                    )
                                }
                            }
                        },
                        menuContent = {},
                    )
                    customItem(
                        buttonGroupContent = {
                            FilledTonalIconButton(
                                onClick = { step(1) },
                                enabled = browseGrid < AppPrefs.BROWSE_GRID_MAX,
                                shapes = trailing,
                                interactionSource = more,
                                modifier = Modifier.animateWidth(more).height(44.dp).widthIn(min = 44.dp),
                            ) {
                                Icon(painterResource(R.drawable.ic_add), contentDescription = "More columns")
                            }
                        },
                        menuContent = {},
                    )
                }
            },
        ) { Text("Browse grid", style = titleStyle, color = MaterialTheme.colorScheme.onSurface) }
    }

    @Composable
    private fun LibraryPage() {
        Header("Music folders")
        Group {
            item { FoldersCard(it) }
        }

        Header("List")
        Group {
            item {
                SwitchRow(
                    "Group by artists",
                    groupByArtist,
                    it,
                    AnnotatedString("Use MediaStore to compose the home page lists by artist > album."),
                ) { v -> groupByArtist = v; commit() }
            }
        }
    }

    @Composable
    private fun DownloadsPage() {
        val availVersion by AnimatedAvailability.version.collectAsState()
        val check by AvailabilityChecker.state.collectAsState()
        Header("Animated artwork")
        Group {
            item {
                NameRow("Default name", animName, it) { v ->
                    animName = v; commit()
                }
            }
            item {
                val opts = listOf("Square", "Tall")
                ChoiceRow("Aspect variant", null, opts, if (animTall) 1 else 0, it) { i ->
                    animTall = i == 1; commit()
                }
            }
            item {
                val entries = AnimatedQualityPref.entries
                ChoiceRow("Default quality", null, entries.map { e -> e.label }, entries.indexOf(AnimatedQualityPref.of(animQuality)), it) { i ->
                    animQuality = entries[i].key; commit()
                }
            }
            item {
                val entries = AnimatedFormat.entries
                ChoiceRow("Default format", "WebP converts from MP4 locally.", entries.map { e -> e.label }, entries.indexOf(AnimatedFormat.of(animFormat)), it) { i ->
                    animFormat = entries[i].key; commit()
                }
            }
            item {
                // Albums from the last scan; the check runs in the background and shows its
                // progress in the floating card on the main screen
                val unchecked = remember(availVersion, check.running) {
                    AvailabilityChecker.uncheckedOf(AlbumLibrary.allAlbums(ScanJob.tracksSnapshot())).size
                }
                val neverChecked = remember(availVersion) { AnimatedAvailability.checkedCount == 0 }
                val canStop = check.running
                ActionRow(
                    if (check.running) "Stop checking" else "Check animated artwork availability",
                    when {
                        check.running -> "Checked ${check.done} of ${check.total}. Progress also shows on the main screen."
                        unchecked == 0 -> "Every album has been checked."
                        neverChecked -> AvailabilityChecker.INTRO
                        else -> "${nf.plural(unchecked, "album hasn't", "albums haven't")} been checked if they have animated artwork available yet."
                    },
                    enabled = canStop || unchecked > 0,
                    shapes = it,
                    icon = if (canStop) R.drawable.ic_stop else R.drawable.ic_search,
                    destructive = false,
                ) {
                    if (canStop) {
                        AvailabilityChecker.stop()
                    } else {
                        requestNotificationsIfNeeded()
                        val sort = AppPrefs.sort(prefs)
                        val asc = AppPrefs.sortAsc(prefs, sort)
                        val sortedAlbums = AlbumLibrary.allAlbumsSorted(ScanJob.tracksSnapshot(), sort, asc, groupByArtist)
                        val msg = when (val res = AvailabilityChecker.start(this@SettingsActivity, sortedAlbums)) {
                            is AvailabilityChecker.StartResult.Started ->
                                "Checking ${nf.plural(res.count, "album", "albums")} for animated artwork"
                            AvailabilityChecker.StartResult.Busy ->
                                "Can't check now. Wait until the current download finishes."
                            AvailabilityChecker.StartResult.NothingToCheck ->
                                "Every album has already been checked."
                        }
                        Toast.makeText(this@SettingsActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            item {
                SwitchRow(
                    "Deep search",
                    animDeepSearch,
                    it,
                    AnnotatedString(AvailabilityChecker.DEEP_SEARCH_SUBTITLE),
                ) { v -> animDeepSearch = v; commit() }
            }
            item {
                val n = remember(availVersion) { AnimatedAvailability.checkedCount }
                ActionRow(
                    "Reset artwork availability cache",
                    when {
                        check.running -> "Wait until the availability check finishes."
                        n == 0 -> "No albums have been checked for animated artwork."
                        else -> "Next check will run through every album without animated artwork."
                    },
                    enabled = n > 0 && !check.running,
                    shapes = it,
                ) {
                    AnimatedAvailability.clear()
                    SessionCoverLookupCache.clearAnimated()
                    Toast.makeText(this@SettingsActivity, "Artwork availability cache reset", Toast.LENGTH_SHORT).show()
                }
            }
        }

        Header("Static cover")
        Group {
            item {
                SwitchRow(
                    "Enable Cover Art Archive",
                    staticCaaPick,
                    it,
                    AnnotatedString("More results but slower loading. It may need \u201Cretry\u201D sometimes."),
                ) { v -> staticCaaPick = v; commit() }
            }
            item {
                NameRow("Default name", staticName, it) { v ->
                    staticName = v; commit()
                }
            }
            item {
                val entries = StaticQuality.entries
                ChoiceRow("Default quality", null, entries.map { e -> e.label }, entries.indexOf(StaticQuality.of(staticQuality)), it) { i ->
                    staticQuality = entries[i].key; commit()
                }
            }
            item {
                val entries = StaticFormat.entries
                ChoiceRow("Default format", null, entries.map { e -> e.label }, entries.indexOf(StaticFormat.of(staticFormat)), it) { i ->
                    staticFormat = entries[i].key; commit()
                }
            }
        }
    }

    @Composable
    private fun AboutPage() {
        // Same layout as TTML Studio: an Updates group above the About card
        val linkColor = MaterialTheme.colorScheme.primary
        val releasesLink = remember(linkColor) {
            buildAnnotatedString {
                withLink(
                    LinkAnnotation.Url(
                        "https://github.com/vidalwannabe/Artwork-Fetcher/releases",
                        TextLinkStyles(SpanStyle(color = linkColor, fontWeight = FontWeight.Bold)),
                    ),
                ) { append("GitHub release page") }
            }
        }
        Header("Updates")
        Group {
            item { SwitchRow("Auto update", autoUpdate, it, releasesLink) { v -> autoUpdate = v; commit() } }
        }
        Header("About")
        AboutCard()
    }

    @Composable
    private fun CategoryRow(title: String, subtitle: String, iconRes: Int, shapes: ListItemShapes, onClick: () -> Unit) {
        val colors = MaterialTheme.colorScheme
        SegmentedListItem(
            onClick = onClick,
            shapes = shapes,
            colors = rowColors,
            contentPadding = PaddingValues(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            leadingContent = {
                Box(
                    Modifier.size(40.dp).background(colors.secondaryContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(iconRes), contentDescription = null, tint = colors.onSecondaryContainer, modifier = Modifier.size(20.dp))
                }
            },
            supportingContent = { Text(subtitle, style = subtitleStyle, color = colors.onSurfaceVariant) },
            trailingContent = {
                Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(22.dp))
            },
        ) { Text(title, style = titleStyle, color = colors.onSurface) }
    }

    @Composable
    private fun ActionRow(
        title: String,
        subtitle: String,
        enabled: Boolean,
        shapes: ListItemShapes,
        icon: Int = R.drawable.ic_delete,
        destructive: Boolean = true,
        onClick: () -> Unit,
    ) {
        val colors = MaterialTheme.colorScheme
        SegmentedListItem(
            onClick = onClick,
            enabled = enabled,
            shapes = shapes,
            colors = rowColors,
            contentPadding = PaddingValues(start = 20.dp, top = 14.dp, end = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            supportingContent = { Text(subtitle, style = subtitleStyle, color = colors.onSurfaceVariant) },
            trailingContent = {
                Icon(
                    painterResource(icon),
                    contentDescription = null,
                    tint = when {
                        !enabled -> colors.onSurfaceVariant.copy(alpha = 0.5f)
                        destructive -> colors.error
                        else -> colors.primary
                    },
                    modifier = Modifier.size(22.dp),
                )
            },
        ) { Text(title, style = titleStyle, color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.6f)) }
    }

    @Composable
    private fun Header(text: String, bottom: Int = 8) {
        Text(
            text,
            style = MaterialTheme.typography.titleSmallEmphasized.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.01.em),
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 6.dp, top = 14.dp, end = 6.dp, bottom = bottom.dp),
        )
    }

    private class GroupScope {
        val rows = mutableListOf<@Composable (ListItemShapes) -> Unit>()
        fun item(content: @Composable (ListItemShapes) -> Unit) { rows += content }
    }

    @Composable
    private fun Group(build: GroupScope.() -> Unit) {
        val rows = GroupScope().apply(build).rows
        Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            rows.forEachIndexed { i, row -> row(groupItemShapes(i, rows.size, 24.dp, 6.dp)) }
        }
    }

    @Composable
    private fun SwitchRow(
        title: String, checked: Boolean, shapes: ListItemShapes, subtitle: AnnotatedString? = null, enabled: Boolean = true,
        colors: ListItemColors = rowColors,
        padding: PaddingValues = PaddingValues(start = 20.dp, top = if (subtitle == null) 16.dp else 14.dp, end = 16.dp, bottom = if (subtitle == null) 16.dp else 14.dp),
        onChange: (Boolean) -> Unit,
    ) {
        SegmentedListItem(
            checked = checked,
            onCheckedChange = onChange,
            shapes = shapes,
            enabled = enabled,
            colors = colors,
            contentPadding = padding,
            verticalAlignment = Alignment.CenterVertically,
            supportingContent = subtitle?.let { { Text(it, style = subtitleStyle, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
            trailingContent = {
                Switch(
                    checked = checked,
                    onCheckedChange = null,
                    enabled = enabled,
                    thumbContent = if (checked) {
                        { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
                    } else null,
                )
            },
        ) { Text(title, style = titleStyle, color = MaterialTheme.colorScheme.onSurface) }
    }

    @Composable
    private fun NameRow(title: String, value: String, shapes: ListItemShapes, onChange: (String) -> Unit) {
        val colors = MaterialTheme.colorScheme
        val surfaces = LocalAppSurfaces.current
        val focusManager = LocalFocusManager.current
        val focusRequester = remember { FocusRequester() }
        var draft by remember { mutableStateOf(value) }
        var focused by remember { mutableStateOf(false) }
        LaunchedEffect(value) {
            if (!focused && draft != value) draft = value
        }
        SegmentedListItem(
            onClick = { focusRequester.requestFocus() },
            shapes = shapes,
            colors = rowColors,
            contentPadding = PaddingValues(start = 20.dp, top = 14.dp, end = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            trailingContent = {
                Surface(
                    shape = CircleShape,
                    color = surfaces.inset,
                    modifier = Modifier.width(140.dp).heightIn(min = 40.dp),
                ) {
                    Box(
                        Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (draft.isEmpty()) {
                            Text(
                                AppPrefs.DEFAULT_COVER_NAME,
                                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                                color = colors.onSurfaceVariant.copy(alpha = 0.6f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = draft,
                            onValueChange = { raw ->
                                val filtered = raw.replace(Regex("[/\\\\:*?\"<>|\\n\\r\\t\\u0000]"), "")
                                draft = filtered
                                if (filtered.isNotBlank()) {
                                    onChange(AppPrefs.sanitizeCoverName(filtered))
                                }
                            },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, color = colors.onSurface),
                            cursorBrush = SolidColor(colors.primary),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .onFocusChanged { fs ->
                                    focused = fs.isFocused
                                    if (!fs.isFocused) {
                                        val clean = AppPrefs.sanitizeCoverName(draft)
                                        draft = clean
                                        onChange(clean)
                                    }
                                }
                                .semantics { contentDescription = "$title: $draft" },
                        )
                    }
                }
            },
        ) { Text(title, style = titleStyle, color = colors.onSurface) }
    }

    @Composable
    private fun ChoiceRow(title: String, subtitle: String?, options: List<String>, selected: Int, shapes: ListItemShapes, onPick: (Int) -> Unit) {
        var open by remember { mutableStateOf(false) }
        val safeSelected = selected.coerceIn(0, (options.size - 1).coerceAtLeast(0))
        SegmentedListItem(
            onClick = { open = true },
            shapes = shapes,
            colors = rowColors,
            contentPadding = PaddingValues(start = 20.dp, top = 14.dp, end = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            supportingContent = subtitle?.let { { Text(it, style = subtitleStyle, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
            trailingContent = {
                Box {
                    FilledTonalButton(
                        onClick = { open = true },
                        shapes = pillShapes,
                        contentPadding = PaddingValues(start = 14.dp, end = 8.dp),
                        modifier = Modifier.heightIn(min = 40.dp).semantics { contentDescription = "$title: ${options[safeSelected]}" },
                    ) {
                        Text(options[safeSelected], style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp), maxLines = 1)
                        Spacer(Modifier.width(4.dp))
                        Icon(painterResource(R.drawable.ic_arrow_down), contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                    AppDropdownMenu(
                        expanded = open,
                        onDismiss = { open = false },
                        options = options,
                        selectedIndex = safeSelected,
                        onPick = { i -> open = false; if (i != safeSelected) onPick(i) },
                        fontSize = 15.sp,
                        iconSize = 20.dp,
                    )
                }
            },
        ) { Text(title, style = titleStyle, color = MaterialTheme.colorScheme.onSurface) }
    }

    @Composable
    private fun FoldersCard(shapes: ListItemShapes) {
        val counts = ScanJob.folderCounts
        val surfaces = LocalAppSurfaces.current
        val motion = MaterialTheme.motionScheme
        val insetColors = groupItemColors(surfaces.inset)
        Card(
            shape = shapes.shape,
            colors = CardDefaults.cardColors(containerColor = surfaces.card),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(start = 20.dp, top = 18.dp, end = 20.dp, bottom = 18.dp)) {
                if (folders.isEmpty()) {
                    Text(
                        "Choose your root music folder (like Music) to filter albums and allow saving covers.",
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 14.dp),
                    )
                }
                val collapsible = folders.size > 2
                AnimatedVisibility(
                    visible = collapsible,
                    enter = AppMotion.expandVertical(Alignment.Top),
                    exit = AppMotion.shrinkVertical(Alignment.Top),
                ) {
                    val total = folders.sumOf { counts[it.docId] ?: 0 }
                    val angleState = animateFloatAsState(if (foldersExpanded) 270f else 90f, motion.defaultSpatialSpec(), label = "chevron")
                    SegmentedListItem(
                        onClick = { foldersExpanded = !foldersExpanded },
                        shapes = groupItemShapes(0, 1, 18.dp, 18.dp),
                        colors = insetColors,
                        contentPadding = PaddingValues(start = 14.dp, top = 12.dp, end = 10.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(if (foldersExpanded) "Hide" else "Show", style = titleStyle.copy(fontSize = 14.sp), color = MaterialTheme.colorScheme.primary)
                                Icon(
                                    painterResource(R.drawable.ic_chevron_right), contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = angleState.value },
                                )
                            }
                        },
                        modifier = Modifier
                            .padding(bottom = 8.dp)
                            .semantics { contentDescription = "Music folders, " + if (foldersExpanded) "expanded" else "collapsed" },
                    ) {
                        Text(
                            nf.plural(folders.size, "folder", "folders") + if (total > 0) "  ·  " + nf.plural(total, "song", "songs") else "",
                            style = titleStyle.copy(fontSize = 14.5.sp),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                AnimatedVisibility(
                    visible = !collapsible || foldersExpanded,
                    enter = AppMotion.expandVertical(Alignment.Top),
                    exit = AppMotion.shrinkVertical(Alignment.Top),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        folders.forEachIndexed { i, f ->
                            key(f.docId) { FolderRow(f, counts[f.docId], groupItemShapes(i, folders.size, 18.dp, 4.dp), insetColors) }
                        }
                    }
                }
                FilledTonalButton(
                    onClick = { pickFolders() },
                    shapes = pillShapes,
                    contentPadding = PaddingValues(horizontal = 22.dp),
                    modifier = Modifier.padding(top = 10.dp).heightIn(min = 48.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_add), contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Add folder", style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp))
                }
            }
        }
    }

    @Composable
    private fun FolderRow(f: MusicFolder, songs: Int?, shapes: ListItemShapes, colors: ListItemColors) {
        SegmentedListItem(
            shapes = shapes,
            colors = colors,
            contentPadding = PaddingValues(start = 14.dp, top = 6.dp, end = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            leadingContent = { Icon(painterResource(R.drawable.ic_folder), contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp)) },
            supportingContent = {
                Text(
                    f.path + if (songs == null) "" else "  ·  " + nf.plural(songs, "song", "songs"),
                    style = subtitleStyle.copy(fontSize = 12.5.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.StartEllipsis,
                )
            },
            trailingContent = {
                IconButton(onClick = { removeFolder(f) }, shapes = IconButtonDefaults.shapes()) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove folder", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
        ) {
            Text(f.name, style = titleStyle.copy(fontSize = 15.sp), color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

    @Composable
    private fun AboutCard() {
        val version = remember { appVersionName() }
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppSurfaces.current.card),
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        ) {
            Row(Modifier.padding(start = 20.dp, top = 18.dp, end = 20.dp, bottom = 18.dp), verticalAlignment = Alignment.Top) {
                // Top-aligned: the 4 dp drop puts the icon's top on the name's capital letters, below the line's leading
                Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = Modifier.padding(top = 4.dp).size(40.dp))
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("${getString(R.string.app_name)} $version", style = titleStyle, color = MaterialTheme.colorScheme.onSurface)
                    Text(credits(MaterialTheme.colorScheme.primary), style = subtitleStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    private fun credits(color: Color): AnnotatedString = buildAnnotatedString {
        val style = TextLinkStyles(SpanStyle(color = color, fontWeight = FontWeight.Bold))
        fun link(label: String, url: String) = withLink(LinkAnnotation.Url(url, style)) { append(label) }
        append("Animated artwork from ")
        link("artwork.m8tec.top", "https://artwork.m8tec.top")
        append(" and ")
        link("covers.musichoarders.xyz", "https://covers.musichoarders.xyz")
        append("\nStatic covers from iTunes, Deezer and ")
        link("Cover Art Archive", "https://coverartarchive.org")
        append("\nDesigned by ")
        link("vidalwannabe", "https://github.com/vidalwannabe")
        append("\nMade with Opus 5.5 and Neon 4")
    }
}
