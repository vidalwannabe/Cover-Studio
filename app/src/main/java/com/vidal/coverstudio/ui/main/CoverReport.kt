package com.vidal.coverstudio.ui.main

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.CoverLoader
import com.vidal.coverstudio.cover.ReportEntry
import com.vidal.coverstudio.cover.ReportKind
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.LocalAppFonts
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.LocalAppTones
import com.vidal.coverstudio.ui.theme.rememberLastWhile
import kotlin.math.roundToInt

/** Drops the trailing "… 42%" from step messages: the big percentage already shows it. */
internal fun cleanStep(s: String): String = s.replace(Regex("""\s*\d+%\s*$"""), "").trim()

/**
 * Progress block shared by the batch dock and the album card, as in TTML Studio: big percentage,
 * a steady title, one detail line and the wavy bar. Texts change without cross-fades, so fast
 * status updates don't flicker.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun CoverProgressPanel(
    fraction: Float,
    title: String,
    detail: String,
    indeterminate: Boolean,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 12.dp,
) {
    val colors = MaterialTheme.colorScheme
    val progress by animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(220, easing = FastOutSlowInEasing),
        label = "cover progress",
    )
    val pct = "${(progress * 100f).roundToInt().coerceIn(0, 100)}%"

    Column(modifier.fillMaxWidth().padding(start = 6.dp, top = 4.dp, end = 6.dp, bottom = bottomPadding)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                pct,
                style = MaterialTheme.typography.displaySmallEmphasized.copy(
                    fontFamily = LocalAppFonts.current.numbers,
                    fontSize = 36.sp,
                    fontFeatureSettings = "tnum",
                ),
                color = colors.onPrimaryContainer,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp, fontWeight = FontWeight.Medium),
                    color = colors.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontFeatureSettings = "tnum"),
                    color = colors.onPrimaryContainer.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        AnimatedContent(
            targetState = indeterminate,
            transitionSpec = { (fadeIn(tween(150)) togetherWith fadeOut(tween(120))).using(null) },
            label = "cover progress mode",
        ) { indet ->
            if (indet) {
                LinearWavyProgressIndicator(
                    color = colors.primary,
                    trackColor = colors.onPrimaryContainer.copy(alpha = 0.2f),
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearWavyProgressIndicator(
                    progress = { progress },
                    color = colors.primary,
                    trackColor = colors.onPrimaryContainer.copy(alpha = 0.2f),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Opens a saved cover in the phone's default app: video player for MP4, image viewer otherwise. */
internal fun openCoverFile(ctx: Context, entry: ReportEntry) {
    val uri = entry.fileUri ?: return
    openCoverUri(ctx, uri, entry.mime, entry.fileName)
}

internal fun openCoverUri(ctx: Context, uri: android.net.Uri, mime: String?, fileName: String?) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, mime ?: "*/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        ctx.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(ctx, "No app can open $fileName", Toast.LENGTH_SHORT).show()
    } catch (_: SecurityException) {
        Toast.makeText(ctx, "Couldn't open $fileName", Toast.LENGTH_SHORT).show()
    }
}

/**
 * Report shown when a download ends, as in TTML Studio: a status badge, pills per result
 * (Animated, Static, Not found, Errors) and, on tapping a pill, the list of its albums.
 * Tapping a saved album opens its cover file.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun CoverReportContent(
    title: String,
    subtitle: String,
    entries: List<ReportEntry>,
    byTags: Boolean,
    covers: CoverLoader,
    onClose: () -> Unit,
    reportKey: Any? = entries.firstOrNull()?.album?.key,
    initialOpen: ReportKind? = null,
    /** While true the report fills in live: an hourglass badge, and no close button until it ends. */
    running: Boolean = false,
    onExpandedChanged: (Boolean) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    val tones = LocalAppTones.current
    val surfaces = LocalAppSurfaces.current
    val motion = MaterialTheme.motionScheme
    val view = LocalView.current
    val ctx = LocalContext.current
    val coverVersion by CoverLoader.version.collectAsState()

    // A finished report opens with its first pill already picked, so the list shows at once
    val firstKind = REPORT_KIND_ORDER.firstOrNull { k -> entries.any { it.kind == k } }
    // Keyed on the run/report identity so a list the user opened stays open while new albums come in,
    // while repeating a batch starting on the same album resets cleanly
    var openKind by remember(reportKey) {
        mutableStateOf(initialOpen?.takeIf { k -> entries.any { it.kind == k } } ?: if (running) null else firstKind)
    }
    // A batch report fills in while it runs; when the run ends, the first list opens unless one already is
    var wasRunning by remember(reportKey) { mutableStateOf(running) }
    LaunchedEffect(reportKey, running) {
        if (wasRunning && !running && openKind == null) openKind = firstKind
        wasRunning = running
    }
    SideEffect { onExpandedChanged(openKind != null) }
    val errors = entries.count { it.kind == ReportKind.ERROR }
    val badgeKey = when {
        running -> 0
        errors > 0 -> 1
        else -> 2
    }

    data class PillData(val kind: ReportKind, val label: String, val bg: Color, val fg: Color)
    val pills = listOf(
        PillData(ReportKind.ANIMATED, "Animated", tones.successContainer, tones.success),
        PillData(ReportKind.STATIC, "Static", tones.infoContainer, tones.info),
        PillData(ReportKind.NOT_FOUND, "Not found", tones.warningContainer, tones.warning),
        PillData(ReportKind.SKIPPED, "Skipped", surfaces.inset, colors.onSurfaceVariant),
        PillData(ReportKind.ERROR, "Errors", colors.errorContainer, colors.error),
    ).map { it to entries.count { e -> e.kind == it.kind } }.filter { it.second > 0 }

    Column(Modifier.fillMaxWidth().padding(start = 6.dp, top = 4.dp, end = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(
                targetState = badgeKey,
                transitionSpec = { (fadeIn(tween(150)) togetherWith fadeOut(tween(100))).using(null) },
                label = "report badge",
            ) { key ->
                val (badgeIcon, badgeBg, badgeFg) = when (key) {
                    0 -> Triple(R.drawable.ic_hourglass, tones.infoContainer, tones.info)
                    1 -> Triple(R.drawable.ic_error, colors.errorContainer, colors.error)
                    else -> Triple(R.drawable.ic_check, tones.successContainer, tones.success)
                }
                Box(Modifier.size(32.dp).background(badgeBg, CircleShape), contentAlignment = Alignment.Center) {
                    Icon(painterResource(badgeIcon), contentDescription = null, tint = badgeFg, modifier = Modifier.size(18.dp))
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium), color = colors.onSurface)
                Text(subtitle, style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp), color = colors.onSurfaceVariant)
            }
            AnimatedVisibility(
                visible = !running || openKind != null,
                enter = fadeIn(tween(150)),
                exit = fadeOut(tween(100)),
            ) {
                IconButton(
                    onClick = { if (openKind != null) openKind = null else onClose() },
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Close the summary", tint = colors.onSurfaceVariant)
                }
            }
        }

        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            FlowRow(
                modifier = Modifier.padding(top = 10.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for ((pill, count) in pills) {
                    key(pill.kind) {
                        val open = openKind == pill.kind
                        val bg by animateColorAsState(if (open) pill.fg else pill.bg, motion.fastEffectsSpec(), label = "pill bg")
                        val fg by animateColorAsState(if (open) pill.bg else pill.fg, motion.fastEffectsSpec(), label = "pill fg")
                        val pillText = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp)
                        Surface(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                openKind = if (open) null else pill.kind
                            },
                            shape = CircleShape,
                            color = bg,
                            modifier = Modifier.semantics {
                                contentDescription = "${pill.label}, $count" + if (open) ", list open" else ""
                            },
                        ) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(pill.label, style = pillText.copy(fontWeight = FontWeight.Bold), color = fg, maxLines = 1)
                                Text("  $count", style = pillText.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"), color = fg, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        val maxH = LocalConfiguration.current.screenHeightDp.dp / 2
        // Same motion as TTML Studio's report: the list grows down from the pills, and switching
        // pills crossfades the lists while the height follows
        val shownKind = rememberLastWhile(openKind != null, openKind)
        AnimatedVisibility(
            visible = openKind != null,
            enter = expandVertically(AppMotion.SpatialIntSize, expandFrom = Alignment.Top) + fadeIn(tween(150, delayMillis = 50)),
            exit = shrinkVertically(AppMotion.SpatialIntSize, shrinkTowards = Alignment.Top) + fadeOut(tween(110)),
        ) {
            val activeKind = shownKind ?: return@AnimatedVisibility
            AnimatedContent(
                targetState = activeKind,
                transitionSpec = {
                    (fadeIn(tween(140, delayMillis = 70)) togetherWith fadeOut(tween(70)))
                        .using(AppMotion.panelSizeTransform())
                },
                contentAlignment = Alignment.TopCenter,
                label = "report list",
            ) { kind ->
                val items = remember(kind, entries) { entries.asReversed().filter { it.kind == kind } }
                val listState = rememberLazyListState()
                LaunchedEffect(items.firstOrNull()?.album?.key) {
                    if (running && listState.firstVisibleItemIndex <= 1) {
                        listState.scrollToItem(0)
                    }
                }
                // Runs to the card's bottom edge; the last item rests as far up as the card's side inset (12 + 6 dp)
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().heightIn(max = maxH),
                    contentPadding = PaddingValues(bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(items, key = { it.album.key }, contentType = { "report entry" }) { e ->
                        val canOpen = e.fileUri != null
                        val itemModifier = if (running) {
                            Modifier.fillMaxWidth().animateItem(
                                fadeInSpec = motion.defaultEffectsSpec(),
                                placementSpec = AppMotion.SpatialIntOffset,
                                fadeOutSpec = tween(140),
                            )
                        } else {
                            Modifier.fillMaxWidth()
                        }
                        Surface(
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                openCoverFile(ctx, e)
                            },
                            enabled = canOpen,
                            shape = RoundedCornerShape(16.dp),
                            color = surfaces.inset,
                            modifier = itemModifier,
                        ) {
                            Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                TrackCover(e.album.representative, byTags, covers, size = 36.dp, corner = 8.dp, coverVersion = coverVersion)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        e.album.albumName,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                                        color = colors.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        e.note ?: listOfNotNull(e.album.artistName.takeIf { it.isNotEmpty() }, e.fileName).joinToString("  ·  "),
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (canOpen) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(
                                        painterResource(if (e.kind == ReportKind.ANIMATED && e.mime == "video/mp4") R.drawable.ic_play else R.drawable.ic_image),
                                        contentDescription = "Open ${e.fileName}",
                                        tint = colors.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        // Closed, the pills keep a gap above the card's bottom edge; an open list runs to the edge
        val closedGap by animateDpAsState(if (openKind == null) 12.dp else 0.dp, AppMotion.SpatialDp, label = "report closed gap")
        Spacer(Modifier.height(closedGap))
    }
}

/** Order of the report pills; the first one present opens when a report is shown finished. */
private val REPORT_KIND_ORDER = listOf(ReportKind.ANIMATED, ReportKind.STATIC, ReportKind.NOT_FOUND, ReportKind.SKIPPED, ReportKind.ERROR)
