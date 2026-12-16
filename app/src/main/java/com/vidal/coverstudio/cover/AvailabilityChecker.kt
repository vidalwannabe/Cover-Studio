package com.vidal.coverstudio.cover

import android.content.Context
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.net.ArtworkM8tecApi
import com.vidal.coverstudio.net.Net
import com.vidal.coverstudio.util.AppPrefs
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class CheckState(
    val running: Boolean = false,
    val stopping: Boolean = false,
    val total: Int = 0,
    val done: Int = 0,
    val currentAlbum: String = "",
    val available: Int = 0,
    val missing: Int = 0,
    val failed: Int = 0,
    val firstCheckPrompt: Boolean = false,
    /** Shown once when a run ends; [finishedId] goes up so the screen can tell runs apart. */
    val finishedMessage: String? = null,
    val finishedId: Int = 0,
)

/**
 * Checks many albums for animated artwork on artwork.m8tec.top and fills [AnimatedAvailability].
 *
 * artwork.m8tec.top documents no rate limit and is a small one-person service, so this stays gentle:
 * at most 3 requests a second, one album at a time, albums already checked are skipped, and
 * failures slow it down. After [MAX_FAILS_IN_A_ROW] failures in a row it stops and says why.
 */
object AvailabilityChecker {
    /** Shown before any album has been checked: in Settings and on the first-run home screen. */
    const val INTRO = "Checks which of your albums have animated artwork available for download and marks them with 'Animation available' for easy batch download."
    /** Deep search switch: Settings > Downloads and the first-run check card on the home screen. */
    const val DEEP_SEARCH_SUBTITLE = "Tries up to 5 fallback searches per album. A little slower, but has no flaws."
    /** Set once the user starts or dismisses the check card from the home screen or runs a check. */
    const val PREF_INTRO_DONE = AppPrefs.ANIM_INTRO_DONE

    private const val MAX_FAILS_IN_A_ROW = 5

    sealed class StartResult {
        data class Started(val count: Int) : StartResult()
        data object Busy : StartResult()
        data object NothingToCheck : StartResult()
    }

    private val _state = MutableStateFlow(CheckState())
    val state: StateFlow<CheckState> = _state.asStateFlow()

    @Volatile private var stopFlag: AtomicBoolean? = null

    /** Albums that still need a check: not in the cache and without animated artwork saved. */
    fun uncheckedOf(albums: List<AlbumItem>): List<AlbumItem> =
        albums.filter { a -> !a.hasAnimatedCover && !AnimatedAvailability.isChecked(a) }
            .distinctBy { AnimatedAvailability.keyOf(it) }

    /**
     * Starts checking unchecked albums in [albums] in their current order.
     */
    fun start(ctx: Context, albums: List<AlbumItem>): StartResult {
        val app = ctx.applicationContext
        val targets: List<AlbumItem>
        val flag = AtomicBoolean(false)
        val wasFirstCheck: Boolean
        // Read once: changing Deep search during a run applies to the next run
        val deep = AppPrefs.animDeepSearch(app.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE))
        synchronized(CoverDownloadManager.startLock) {
            if (_state.value.running || CoverDownloadManager.isBusy()) return StartResult.Busy
            targets = uncheckedOf(albums)
            if (targets.isEmpty()) return StartResult.NothingToCheck
            wasFirstCheck = !app.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(PREF_INTRO_DONE, false)
            // Any started check ends the home screen's intro card, also one started from Settings
            if (wasFirstCheck) {
                app.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean(PREF_INTRO_DONE, true).apply()
            }
            stopFlag = flag
            val prevId = _state.value.finishedId
            _state.value = CheckState(
                running = true,
                total = targets.size,
                currentAlbum = targets.first().albumName,
                firstCheckPrompt = false,
                finishedId = prevId,
            )
        }
        CoverDownloadService.start(app)
        Thread {
            var available = 0
            var missing = 0
            var failed = 0
            var stopReason: String? = null
            var done = 0
            try {
                val pace = Net.pacer(ArtworkM8tecApi.REQUEST_INTERVAL_MS)
                var failsInARow = 0
                for (album in targets) {
                    if (flag.get()) break
                    _state.update { it.copy(done = done, currentAlbum = album.albumName) }
                    CoverDownloadService.update(app)
                    AnimatedAvailability.setChecking(album.key, true)
                    val result = runCatching {
                        ArtworkM8tecApi.checkAvailability(album.artistName, album.albumName, pace, deep) { flag.get() }
                    }.getOrDefault(ArtworkM8tecApi.Availability.FAILED)
                    AnimatedAvailability.setChecking(album.key, false)
                    if (flag.get()) break
                    when (result) {
                        ArtworkM8tecApi.Availability.AVAILABLE -> {
                            AnimatedAvailability.markAvailable(album)
                            available++
                            failsInARow = 0
                        }
                        ArtworkM8tecApi.Availability.MISSING -> {
                            AnimatedAvailability.markMissing(album)
                            missing++
                            failsInARow = 0
                        }
                        ArtworkM8tecApi.Availability.FAILED, ArtworkM8tecApi.Availability.RATE_LIMITED -> {
                            failed++
                            failsInARow++
                            if (failsInARow >= MAX_FAILS_IN_A_ROW) {
                                stopReason = if (result == ArtworkM8tecApi.Availability.RATE_LIMITED) {
                                    "artwork.m8tec.top asked to slow down. Try again later."
                                } else {
                                    "artwork.m8tec.top isn't responding. Try again later."
                                }
                            } else {
                                // Waits longer after each failure: 2, 4, 8, 16 s; twice that when asked to slow down
                                val base = if (result == ArtworkM8tecApi.Availability.RATE_LIMITED) 4_000L else 2_000L
                                sleepUnlessStopped(base shl (failsInARow - 1), flag)
                            }
                        }
                    }
                    done++
                    _state.update { it.copy(done = done, available = available, missing = missing, failed = failed) }
                    if (stopReason != null) break
                }
            } finally {
                AnimatedAvailability.flush()
                app.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(PREF_INTRO_DONE, true)
                    .apply()
                val summary = buildString {
                    append(
                        when {
                            stopReason != null -> stopReason
                            flag.get() -> "Check stopped."
                            else -> "Check finished."
                        },
                    )
                    append(" $available available, $missing without animated artwork")
                    if (failed > 0) append(", $failed couldn't be checked")
                    append(".")
                }
                _state.update {
                    CheckState(
                        total = it.total,
                        done = done,
                        available = available,
                        missing = missing,
                        failed = failed,
                        firstCheckPrompt = wasFirstCheck && !flag.get() && available > 0,
                        finishedMessage = summary,
                        finishedId = it.finishedId + 1,
                    )
                }
                CoverDownloadService.finish(
                    app,
                    doneTitle = if (flag.get()) "Availability check stopped" else "Availability check finished",
                    doneText = summary,
                    hasError = failed > 0 || stopReason != null,
                )
            }
        }.start()
        return StartResult.Started(targets.size)
    }

    fun dismissFirstCheckPrompt() {
        _state.update { if (it.firstCheckPrompt) it.copy(firstCheckPrompt = false) else it }
    }

    fun stop() {
        val cur = _state.value
        if (!cur.running) return
        stopFlag?.set(true)
        _state.update { it.copy(stopping = true) }
    }

    private fun sleepUnlessStopped(ms: Long, flag: AtomicBoolean) {
        val until = System.currentTimeMillis() + ms
        while (!flag.get()) {
            val left = until - System.currentTimeMillis()
            if (left <= 0) return
            Thread.sleep(minOf(left, 200L))
        }
    }
}
