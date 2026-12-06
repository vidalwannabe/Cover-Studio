package com.vidal.coverstudio.cover

import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.net.ArtworkM8tecApi
import com.vidal.coverstudio.net.Net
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
    /** Settings switch: check unchecked albums after each scan. */
    const val PREF_CHECK_AFTER_SCAN = "anim_check_after_scan"
    /** Shown before any album has been checked: in Settings and on the first-run card above the list. */
    const val INTRO = "Checks which of your albums has animated artwork available for download and marks them with 'Available' for easy batch download."
    /** Set once the user starts a check from the first-run card or closes it. */
    const val PREF_INTRO_DONE = "anim_check_intro_done"

    private const val REQUEST_INTERVAL_MS = 334L
    private const val MAX_FAILS_IN_A_ROW = 5

    private val _state = MutableStateFlow(CheckState())
    val state: StateFlow<CheckState> = _state.asStateFlow()

    @Volatile private var stopFlag: AtomicBoolean? = null

    /** Albums that still need a check: not in the cache and without an animated cover saved. */
    fun uncheckedOf(albums: List<AlbumItem>): List<AlbumItem> =
        albums.filter { a -> !a.hasAnimatedCover && !AnimatedAvailability.isChecked(a) }
            .distinctBy { AnimatedAvailability.keyOf(it) }

    /** Starts checking the unchecked albums of [albums]; returns how many will be checked (0 = nothing started). */
    fun start(albums: List<AlbumItem>): Int {
        if (_state.value.running || CoverDownloadManager.batchState.value.running) return 0
        val targets = uncheckedOf(albums)
        if (targets.isEmpty()) return 0
        val flag = AtomicBoolean(false)
        stopFlag = flag
        val prevId = _state.value.finishedId
        _state.value = CheckState(running = true, total = targets.size, currentAlbum = targets.first().albumName, finishedId = prevId)
        Thread {
            val pace = Net.pacer(REQUEST_INTERVAL_MS)
            var available = 0
            var missing = 0
            var failed = 0
            var failsInARow = 0
            var stopReason: String? = null
            var done = 0
            for (album in targets) {
                if (flag.get()) break
                _state.update { it.copy(done = done, currentAlbum = album.albumName) }
                AnimatedAvailability.setChecking(album.key, true)
                val result = runCatching {
                    ArtworkM8tecApi.checkAvailability(album.artistName, album.albumName, pace) { flag.get() }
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
                    finishedMessage = summary,
                    finishedId = it.finishedId + 1,
                )
            }
        }.start()
        return targets.size
    }

    fun stop() {
        if (!_state.value.running) return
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
