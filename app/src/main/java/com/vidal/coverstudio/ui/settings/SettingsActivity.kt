package com.vidal.coverstudio.ui.settings

import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.runtime.collectAsState
import android.widget.Toast
import com.vidal.coverstudio.cover.AnimatedAvailability
import com.vidal.coverstudio.cover.AvailabilityChecker
import com.vidal.coverstudio.model.AlbumLibrary
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.model.MusicFolder
import com.vidal.coverstudio.net.AnimatedFormat
import com.vidal.coverstudio.net.BatchOptionsPref
import com.vidal.coverstudio.net.AnimatedQualityPref
import com.vidal.coverstudio.net.StaticFormat
import com.vidal.coverstudio.net.StaticQuality
import com.vidal.coverstudio.scan.ScanJob
import com.vidal.coverstudio.ui.NavDeadZone
import com.vidal.coverstudio.ui.theme.AppTheme
import com.vidal.coverstudio.ui.theme.Appearance
import com.vidal.coverstudio.ui.theme.LocalAppFonts
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.appVersionName
import com.vidal.coverstudio.ui.theme.groupItemColors
import com.vidal.coverstudio.ui.theme.groupItemShapes
import com.vidal.coverstudio.ui.theme.plural
import com.vidal.coverstudio.ui.theme.prepareWindow
import java.text.NumberFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
class SettingsActivity : ComponentActivity() {

    private val deadZone = NavDeadZone(this)
    override fun dispatchTouchEvent(e: MotionEvent): Boolean = !deadZone.swallow(e) && super.dispatchTouchEvent(e)
    private val prefs by lazy { getSharedPreferences("app", MODE_PRIVATE) }
    private val nf: NumberFormat = NumberFormat.getIntegerInstance(Locale.US)

    // Appearance & behavior
    private var theme by mutableStateOf("system")
    private var dynamic by mutableStateOf(false)
    private var black by mutableStateOf(false)
    private var autoScroll by mutableStateOf(true)

    // Library
    private var folders by mutableStateOf<List<MusicFolder>>(emptyList())
    private var foldersExpanded by mutableStateOf(false)
    private var groupByArtist by mutableStateOf(false)

    // Downloads — Preferences
    private var batchOptions by mutableStateOf(BatchOptionsPref.ASK.key)

    // Downloads — Animated
    private var animEnabled by mutableStateOf(true)
    private var animTall by mutableStateOf(false)
    private var animQuality by mutableStateOf("1080h")
    private var animFormat by mutableStateOf("mp4")
    private var animCheckAfterScan by mutableStateOf(false)

    // Downloads — Static
    private var srcItunes by mutableStateOf(true)
    private var srcDeezer by mutableStateOf(true)
    private var srcCaa by mutableStateOf(true)
    private var staticQuality by mutableStateOf("original")
    private var staticFormat by mutableStateOf("png")
    private var staticPickOnGo by mutableStateOf(false)

    private enum class SettingsPage { ROOT, APPEARANCE, LIBRARY, DOWNLOADS, ABOUT }
    private var page by mutableStateOf(SettingsPage.ROOT)

    private val folderPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data
        if (r.resultCode != RESULT_OK || uri == null) return@registerForActivityResult
        val added = MusicFolder.fromTreeResult(contentResolver, uri, r.data?.flags ?: 0)
        folders = MusicFolder.normalize(folders + added)
        commit()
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
        autoScroll = prefs.getBoolean("autoScroll", true)

        folders = MusicFolder.load(prefs)
        groupByArtist = prefs.getBoolean("groupByArtist", false)

        batchOptions = BatchOptionsPref.of(prefs.getString(BatchOptionsPref.KEY, null)).key
        animEnabled = prefs.getBoolean("anim_enabled", true)
        animTall = prefs.getBoolean("anim_tall", false)
        animQuality = prefs.getString("anim_quality", "1080h") ?: "1080h"
        animFormat = prefs.getString("anim_format", "mp4") ?: "mp4"
        animCheckAfterScan = prefs.getBoolean(AvailabilityChecker.PREF_CHECK_AFTER_SCAN, false)

        srcItunes = prefs.getBoolean("src_itunes", true)
        srcDeezer = prefs.getBoolean("src_deezer", true)
        srcCaa = prefs.getBoolean("src_caa", true)
        staticQuality = prefs.getString("static_quality", "original") ?: "original"
        staticFormat = prefs.getString("static_format", "png") ?: "png"
        staticPickOnGo = prefs.getBoolean("static_pick_on_go", false)

        setContent {
            AppTheme(Appearance(theme, dynamic, black)) { Screen() }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("settingsPage", page.name)
    }

    private fun foldersChanged() = folders.map { it.encode() }.toSet() != MusicFolder.load(prefs).map { it.encode() }.toSet()

    private fun commit() {
        if (foldersChanged()) {
            MusicFolder.save(prefs, folders)
            MusicFolder.releaseUnused(contentResolver, prefs)
            val kept = folders.map { it.docId }.toSet()
            ScanJob.folderCounts.keys.retainAll(kept)
            ScanJob.needsRescan = true
        }
        prefs.edit()
            .putString(Appearance.THEME, theme)
            .putBoolean("dynamic", dynamic)
            .putBoolean("black", black)
            .putBoolean("autoScroll", autoScroll)
            .putBoolean("groupByArtist", groupByArtist)
            .putString(BatchOptionsPref.KEY, batchOptions)
            .putBoolean("anim_enabled", animEnabled)
            .putBoolean("anim_tall", animTall)
            .putString("anim_quality", animQuality)
            .putString("anim_format", animFormat)
            .putBoolean(AvailabilityChecker.PREF_CHECK_AFTER_SCAN, animCheckAfterScan)
            .putBoolean("src_itunes", srcItunes)
            .putBoolean("src_deezer", srcDeezer)
            .putBoolean("src_caa", srcCaa)
            .putString("static_quality", staticQuality)
            .putString("static_format", staticFormat)
            .putBoolean("static_pick_on_go", staticPickOnGo)
            .apply()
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
            spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium),
            label = "settings bar height",
        )
        Scaffold(
            containerColor = surfaces.screen,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            pageTitle,
                            style = MaterialTheme.typography.headlineLargeEmphasized.copy(
                                fontFamily = LocalAppFonts.current.display,
                                fontSize = 30.sp,
                                lineHeight = 34.sp,
                                letterSpacing = (-0.01).em,
                            ),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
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
                    val slideSpec = spring<androidx.compose.ui.unit.IntOffset>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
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
            item { CategoryRow("Appearance and behavior", "Theme, colors, scrolling", R.drawable.ic_palette, it) { page = SettingsPage.APPEARANCE } }
            item { CategoryRow("Library", librarySummary, R.drawable.ic_folder, it) { page = SettingsPage.LIBRARY } }
            item { CategoryRow("Downloads", "Animated & static sources, quality, format", R.drawable.ic_download, it) { page = SettingsPage.DOWNLOADS } }
            item { CategoryRow("About", "Version $version", R.drawable.ic_info, it) { page = SettingsPage.ABOUT } }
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
            item {
                SwitchRow("Auto scroll", autoScroll, it, AnnotatedString("Scroll the expanded artist to the top of the list.")) { v ->
                    autoScroll = v; commit()
                }
            }
        }
    }

    @Composable
    private fun LibraryPage() {
        Header("Music folders")
        FoldersCard()
    }

    @Composable
    private fun DownloadsPage() {
        Header("Preferences")
        Group {
            item {
                val entries = BatchOptionsPref.entries
                ChoiceRow(
                    "Floating card options",
                    "With User preferences, the download floating card uses the settings below and doesn't show options.",
                    entries.map { e -> e.label },
                    entries.indexOf(BatchOptionsPref.of(batchOptions)),
                    it,
                ) { i ->
                    batchOptions = entries[i].key; commit()
                }
            }
        }

        Header("Animated artwork")
        Group {
            item {
                SwitchRow("artwork.m8tec.top", animEnabled, it, AnnotatedString("Fetch Apple Music animated covers via artwork.m8tec.top.")) { v ->
                    animEnabled = v; commit()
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
                ChoiceRow("Default format", "WebP converts frames locally from the MP4 stream.", entries.map { e -> e.label }, entries.indexOf(AnimatedFormat.of(animFormat)), it) { i ->
                    animFormat = entries[i].key; commit()
                }
            }
            item {
                // Albums from the last scan; the check runs in the background and shows its
                // progress in the floating card on the main screen
                val availVersion by AnimatedAvailability.version.collectAsState()
                val check by AvailabilityChecker.state.collectAsState()
                val unchecked = remember(availVersion, check.running) {
                    AvailabilityChecker.uncheckedOf(AlbumLibrary.allAlbums(ScanJob.tracksSnapshot())).size
                }
                val neverChecked = remember(availVersion) { AnimatedAvailability.checkedCount == 0 }
                ActionRow(
                    if (check.running) "Stop checking" else "Check availability for every album",
                    when {
                        check.running -> "Checked ${check.done} of ${check.total}. Progress also shows on the main screen."
                        unchecked == 0 -> "Every album has been checked."
                        neverChecked -> AvailabilityChecker.INTRO
                        else -> "${nf.plural(unchecked, "album hasn't", "albums haven't")} been checked if they have animated artwork available yet. Up to 3 checks a second, in the background."
                    },
                    enabled = animEnabled && (check.running || unchecked > 0),
                    shapes = it,
                    icon = if (check.running) R.drawable.ic_stop else R.drawable.ic_search,
                    destructive = false,
                ) {
                    if (check.running) {
                        AvailabilityChecker.stop()
                    } else {
                        val n = AvailabilityChecker.start(AlbumLibrary.allAlbums(ScanJob.tracksSnapshot()))
                        val msg = if (n > 0) "Checking ${nf.plural(n, "album", "albums")} for animated artwork"
                        else "Can't check now. Wait until the current download finishes."
                        Toast.makeText(this@SettingsActivity, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            item {
                SwitchRow(
                    "Check new albums after scan",
                    animCheckAfterScan,
                    it,
                    AnnotatedString("After each scan, checks albums that haven't been checked yet, in the background."),
                    enabled = animEnabled,
                ) { v -> animCheckAfterScan = v; commit() }
            }
            item {
                val availVersion by AnimatedAvailability.version.collectAsState()
                val n = remember(availVersion) { AnimatedAvailability.checkedCount }
                ActionRow(
                    "Erase artwork availability cache",
                    if (n == 0) "No albums have been checked for animated artwork."
                    else "${nf.plural(n, "album has", "albums have")} been checked for animated artwork. Erasing lets the app check them again.",
                    enabled = n > 0,
                    shapes = it,
                ) {
                    AnimatedAvailability.clear()
                    Toast.makeText(this@SettingsActivity, "Artwork availability cache erased", Toast.LENGTH_SHORT).show()
                }
            }
        }

        Header("Static covers")
        Group {
            item { SwitchRow("iTunes", srcItunes, it) { v -> srcItunes = v; commit() } }
            item { SwitchRow("Deezer", srcDeezer, it) { v -> srcDeezer = v; commit() } }
            item { SwitchRow("Cover Art Archive", srcCaa, it, AnnotatedString("Uses MusicBrainz + Cover Art Archive.")) { v -> srcCaa = v; commit() } }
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
            item {
                SwitchRow(
                    "Pick up on the go",
                    staticPickOnGo,
                    it,
                    AnnotatedString("Adds a button next to download static cover. Tap it to choose which cover will be downloaded instead of downloading the first match."),
                ) { v -> staticPickOnGo = v; commit() }
            }
        }
    }

    @Composable
    private fun AboutPage() {
        Spacer(Modifier.height(8.dp))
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
    private fun ChoiceRow(title: String, subtitle: String?, options: List<String>, selected: Int, shapes: ListItemShapes, onPick: (Int) -> Unit) {
        var open by remember { mutableStateOf(false) }
        val surfaces = LocalAppSurfaces.current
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
                        modifier = Modifier.heightIn(min = 40.dp).semantics { contentDescription = "$title: ${options[selected]}" },
                    ) {
                        Text(options[selected], style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp), maxLines = 1)
                        Spacer(Modifier.width(4.dp))
                        Icon(painterResource(R.drawable.ic_arrow_down), contentDescription = null, modifier = Modifier.size(20.dp))
                    }
                    DropdownMenu(
                        expanded = open,
                        onDismissRequest = { open = false },
                        shape = RoundedCornerShape(20.dp),
                        containerColor = surfaces.inset,
                    ) {
                        val itemShape = RoundedCornerShape(14.dp)
                        options.forEachIndexed { i, label ->
                            SelectableDropdownMenuItem(
                                selected = i == selected,
                                onClick = { open = false; if (i != selected) onPick(i) },
                                text = { Text(label, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp)) },
                                shapes = MenuDefaults.itemShapes(shape = itemShape, selectedShape = itemShape),
                                leadingIcon = { Spacer(Modifier.size(20.dp)) },
                                selectedLeadingIcon = { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(20.dp)) },
                                colors = MenuDefaults.selectableItemColors(
                                    containerColor = Color.Transparent,
                                    selectedContainerColor = surfaces.selection,
                                    selectedTextColor = surfaces.onSelection,
                                    selectedLeadingIconColor = surfaces.onSelection,
                                ),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                }
            },
        ) { Text(title, style = titleStyle, color = MaterialTheme.colorScheme.onSurface) }
    }

    @Composable
    private fun FoldersCard() {
        val counts = ScanJob.folderCounts
        val surfaces = LocalAppSurfaces.current
        val motion = MaterialTheme.motionScheme
        val insetColors = groupItemColors(surfaces.inset)
        Group {
            item { shapes ->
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
                        if (collapsible) {
                            val total = folders.sumOf { counts[it.docId] ?: 0 }
                            val angle by animateFloatAsState(if (foldersExpanded) 270f else 90f, motion.defaultSpatialSpec(), label = "chevron")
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
                                            tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp).rotate(angle),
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
                            enter = expandVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), expandFrom = Alignment.Top) + fadeIn(tween(160)),
                            exit = shrinkVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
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
            Row(Modifier.padding(start = 20.dp, top = 18.dp, end = 20.dp, bottom = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.ic_logo), contentDescription = null, modifier = Modifier.size(40.dp))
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
        append("Animated covers from ")
        link("artwork.m8tec.top", "https://artwork.m8tec.top")
        append("\nStatic covers from iTunes, Deezer and ")
        link("Cover Art Archive", "https://coverartarchive.org")
        append("\nDesigned by ")
        link("vidalwannabe", "https://github.com/vidalwannabe")
        append("\nMade with Opus 5.5 and Neon 4")
    }
}
