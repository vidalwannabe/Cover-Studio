package com.vidal.coverstudio.ui.main

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.BatchCoverMode
import com.vidal.coverstudio.cover.BatchTaskState
import com.vidal.coverstudio.cover.CoverDownloadManager
import com.vidal.coverstudio.cover.CoverLoader
import com.vidal.coverstudio.cover.DownloadSession
import com.vidal.coverstudio.cover.ReportKind
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.LocalAppFonts
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.LocalAppTones
import com.vidal.coverstudio.ui.theme.animatedGroupShapes
import com.vidal.coverstudio.ui.theme.groupItemColors
import java.text.NumberFormat

private enum class DownloadSection(val title: String) {
    SUCCEEDED("Succeeded"),
    QUEUE("Queue"),
    NOT_FOUND("Not found"),
    ERROR("Error"),
}

/** One album row of the Downloads screen, with the pill that tells its outcome or place in the queue. */
private class DownloadRowData(
    val key: String,
    val album: AlbumItem,
    val pill: String,
    val kind: PillKind,
)

private enum class PillKind { ANIMATED, STATIC, NOT_FOUND, ERROR, CURRENT, WAITING }

/**
 * Downloads screen: like the home list without chips. A search bar, the queue's progress card while
 * it runs, then collapsible sections for this session: Succeeded, Queue, Not found and Error. A
 * section shows only once it has albums (or, while searching, albums that match).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DownloadsScreen(
    visible: Boolean,
    session: DownloadSession,
    batchState: BatchTaskState,
    covers: CoverLoader,
    nf: NumberFormat,
    onBack: () -> Unit,
    onOpenAlbum: (AlbumItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(120)),
        modifier = modifier,
    ) {
        DownloadsContent(session, batchState, covers, nf, onBack, onOpenAlbum)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DownloadsContent(
    session: DownloadSession,
    batchState: BatchTaskState,
    covers: CoverLoader,
    nf: NumberFormat,
    onBack: () -> Unit,
    onOpenAlbum: (AlbumItem) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val view = LocalView.current
    var query by rememberSaveable { mutableStateOf("") }
    val expanded = remember { mutableStateMapOf<DownloadSection, Boolean>() }
    var stopRequested by remember { mutableStateOf(false) }
    LaunchedEffect(batchState.running) { if (!batchState.running) stopRequested = false }

    val sections = remember(session, query) { buildSections(session, query) }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(
        Modifier
            .fillMaxSize()
            .background(surfaces.screen)
            // Touches stop here, so the home list behind doesn't scroll or open albums
            .pointerInput(Unit) {},
    ) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 8.dp, top = 12.dp, end = 16.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onBack()
                    },
                    shape = CircleShape,
                    color = Color.Transparent,
                    contentColor = colors.onSurface,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = "Back" },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ic_back), contentDescription = null)
                    }
                }
                Spacer(Modifier.width(4.dp))
                Text(
                    "Downloads",
                    style = MaterialTheme.typography.displaySmallEmphasized.copy(
                        fontFamily = LocalAppFonts.current.display,
                        fontSize = 30.sp,
                        letterSpacing = (-0.01).em,
                        lineHeight = 1.0.em,
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                    ),
                    color = colors.onSurface,
                    maxLines = 1,
                )
            }
            SearchBarField(
                query = { query },
                onQueryChange = { query = it },
                onSearchBoundsChanged = {},
                onSearchFocusChanged = {},
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp),
            )

            // The queue's progress card, right below the search bar while it runs
            AnimatedVisibility(
                visible = batchState.running,
                enter = AppMotion.expandVertical(Alignment.Top),
                exit = AppMotion.shrinkVertical(Alignment.Top),
            ) {
                Surface(
                    shape = RoundedCornerShape(32.dp),
                    color = colors.primaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 12.dp),
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        CoverProgressPanel(
                            fraction = if (batchState.total == 0) 0f else (batchState.done + batchState.albumProgress) / batchState.total,
                            title = when {
                                stopRequested -> "Stopping…"
                                batchState.mode == BatchCoverMode.ANIMATED -> "Downloading animated artwork…"
                                else -> "Downloading static covers…"
                            },
                            detail = "${minOf(batchState.done + 1, batchState.total.coerceAtLeast(1))} of ${batchState.total}" +
                                (batchState.currentAlbum.takeIf { it.isNotBlank() }?.let { "  ·  $it" } ?: ""),
                            indeterminate = batchState.done == 0 && batchState.albumProgress <= 0.01f,
                        )
                        DockMainButton(
                            running = true,
                            stopping = stopRequested,
                            enabled = true,
                            label = "",
                            onClick = {
                                if (!stopRequested) {
                                    stopRequested = true
                                    CoverDownloadManager.stopBatch()
                                }
                            },
                        )
                    }
                }
            }

            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, top = 4.dp, end = 12.dp, bottom = navBottom + 24.dp),
            ) {
                if (sections.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            if (query.isBlank()) "No downloads yet" else "No matches",
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp, top = 16.dp),
                        )
                    }
                }
                for ((section, rows) in sections) {
                    val open = expanded[section] ?: true
                    item(key = "h:${section.name}") {
                        SectionHeader(
                            title = section.title,
                            count = rows.size,
                            open = open,
                            nf = nf,
                            onToggle = {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                expanded[section] = !open
                            },
                        )
                    }
                    if (open) {
                        itemsIndexed(rows, key = { _, r -> "${section.name}:${r.key}" }) { i, r ->
                            DownloadRow(
                                row = r,
                                segIdx = i,
                                segCount = rows.size,
                                covers = covers,
                                onClick = { onOpenAlbum(r.album) },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun buildSections(session: DownloadSession, query: String): List<Pair<DownloadSection, List<DownloadRowData>>> {
    val q = Track.norm(query.trim())
    fun matches(a: AlbumItem) = q.isEmpty() || Track.norm(a.albumName).contains(q) || Track.norm(a.artistName).contains(q)

    // Newest outcome first
    val history = session.history.withIndex().reversed().filter { matches(it.value.album) }
    fun historyRows(vararg kinds: ReportKind) = history
        .filter { it.value.kind in kinds }
        .map { (i, e) ->
            val pill = when (e.kind) {
                ReportKind.ANIMATED -> listOfNotNull("Animated", e.fileName).joinToString("  ·  ")
                ReportKind.STATIC -> listOfNotNull("Static", e.fileName).joinToString("  ·  ")
                ReportKind.SKIPPED -> e.note ?: "Skipped"
                else -> e.note ?: if (e.kind == ReportKind.NOT_FOUND) "Not found" else "Download failed"
            }
            val kind = when (e.kind) {
                ReportKind.ANIMATED -> PillKind.ANIMATED
                ReportKind.STATIC -> PillKind.STATIC
                ReportKind.NOT_FOUND -> PillKind.NOT_FOUND
                else -> PillKind.ERROR
            }
            DownloadRowData("$i", e.album, pill, kind)
        }

    val queue = buildList {
        session.current?.takeIf { matches(it.album) }?.let { c ->
            add(DownloadRowData("q${c.id}", c.album, "Downloading  ·  ${modeLabel(c.mode)}", PillKind.CURRENT))
        }
        for (w in session.queue) {
            if (matches(w.album)) add(DownloadRowData("q${w.id}", w.album, "Waiting  ·  ${modeLabel(w.mode)}", PillKind.WAITING))
        }
    }

    return listOf(
        DownloadSection.SUCCEEDED to historyRows(ReportKind.ANIMATED, ReportKind.STATIC),
        DownloadSection.QUEUE to queue,
        DownloadSection.NOT_FOUND to historyRows(ReportKind.NOT_FOUND),
        DownloadSection.ERROR to historyRows(ReportKind.ERROR, ReportKind.SKIPPED),
    ).filter { it.second.isNotEmpty() }
}

private fun modeLabel(mode: BatchCoverMode) = if (mode == BatchCoverMode.ANIMATED) "Animated" else "Static"

@Composable
private fun SectionHeader(title: String, count: Int, open: Boolean, nf: NumberFormat, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val rotation by animateFloatAsState(if (open) 90f else 0f, MaterialTheme.motionScheme.fastEffectsSpec(), label = "section chevron")
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .semantics { contentDescription = "$title, ${nf.format(count)}, ${if (open) "expanded" else "collapsed"}" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold),
            color = colors.onSurface,
        )
        Spacer(Modifier.width(8.dp))
        Surface(shape = CircleShape, color = surfaces.inset) {
            Text(
                nf.format(count),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rotation },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DownloadRow(
    row: DownloadRowData,
    segIdx: Int,
    segCount: Int,
    covers: CoverLoader,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val tones = LocalAppTones.current
    val first = row.album.representative
    val (pillBg, pillFg) = when (row.kind) {
        PillKind.ANIMATED -> tones.successContainer to tones.success
        PillKind.STATIC -> tones.infoContainer to tones.info
        PillKind.NOT_FOUND -> tones.pinkContainer to tones.pink
        PillKind.ERROR -> colors.errorContainer to colors.onErrorContainer
        PillKind.CURRENT -> tones.yellowContainer to tones.yellow
        PillKind.WAITING -> surfaces.inset to colors.onSurfaceVariant
    }
    SegmentedListItem(
        onClick = onClick,
        shapes = animatedGroupShapes(segIdx, segCount, big = 24.dp, small = 6.dp),
        colors = groupItemColors(surfaces.card),
        contentPadding = PaddingValues(start = 10.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        leadingContent = { TrackCover(first, covers, size = 52.dp, corner = 12.dp) },
        supportingContent = {
            Column {
                if (row.album.artistName.isNotEmpty()) {
                    Text(
                        row.album.artistName,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 16.sp),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(shape = CircleShape, color = pillBg, modifier = Modifier.padding(top = 2.dp)) {
                    Text(
                        row.pill,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium),
                        color = pillFg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        },
        modifier = modifier.fillMaxWidth().padding(top = if (segIdx == 0) 0.dp else 3.dp).heightIn(min = 72.dp),
    ) {
        Text(
            row.album.albumName,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
