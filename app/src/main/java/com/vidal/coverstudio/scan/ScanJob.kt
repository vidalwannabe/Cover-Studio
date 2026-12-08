package com.vidal.coverstudio.scan

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.vidal.coverstudio.model.MusicFolder
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.util.AppPrefs
import com.vidal.coverstudio.util.CrashLog
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class ScanDone(
    val id: Long,
    val result: ScannerResult,
    val missingPermission: Boolean = false,
)

data class ScanState(
    val running: Boolean = false,
    val found: Int = -1,
    val done: ScanDone? = null,
    /** Bumped when the WebP check after a scan moved covers of the current tracks. */
    val refined: Long = 0L,
)

object ScanJob {

    val main = Handler(Looper.getMainLooper())
    val tracks: MutableList<Track> = mutableListOf()
    val folderCounts: MutableMap<String, Int> = ConcurrentHashMap()
    @Volatile var needsRescan = false

    @Volatile var running = false
        private set
    @Volatile var found = -1
        private set
    private var again = false
    private val doneSeq = AtomicLong(0L)
    private val scanGen = AtomicLong(0L)
    private val _state = MutableStateFlow(ScanState())
    val state: StateFlow<ScanState> = _state.asStateFlow()

    fun tracksSnapshot(): List<Track> = synchronized(tracks) { tracks.toList() }

    fun request(ctx: Context) {
        if (running) {
            again = true
            return
        }
        val app = ctx.applicationContext
        val folders = MusicFolder.load(app.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE))
        if (!MediaPermissions.hasAudio(app)) {
            synchronized(tracks) { tracks.clear() }
            folderCounts.clear()
            val empty = ScannerResult(emptyList(), emptyMap(), emptyList())
            _state.value = ScanState(
                running = false,
                found = -1,
                done = ScanDone(doneSeq.incrementAndGet(), empty, missingPermission = folders.isNotEmpty()),
            )
            return
        }

        running = true
        found = 0
        val gen = scanGen.incrementAndGet()
        _state.value = _state.value.copy(running = true, found = 0)
        Thread {
            var last = 0L
            val result = try {
                MediaStoreScanner(app).scan(folders) { n ->
                    found = n
                    val now = SystemClock.uptimeMillis()
                    if (now - last >= 80) {
                        last = now
                        main.post {
                            if (running) _state.value = _state.value.copy(running = true, found = found)
                        }
                    }
                }
            } catch (e: Throwable) {
                CrashLog.note(app, e)
                ScannerResult(emptyList(), emptyMap(), listOf("MediaStore scan failed"))
            }
            main.post {
                synchronized(tracks) {
                    tracks.clear()
                    tracks.addAll(result.tracks)
                }
                folderCounts.clear()
                folderCounts.putAll(result.counts)
                running = false
                found = -1
                _state.value = _state.value.copy(
                    running = false,
                    found = -1,
                    done = ScanDone(doneSeq.incrementAndGet(), result, missingPermission = false),
                )
                if (again) {
                    again = false
                    request(app)
                }
            }
            // The list is already on screen; now read the WebP headers and fix the covers in place
            val refine = result.refine ?: return@Thread
            val changed = try {
                refine()
            } catch (e: Throwable) {
                CrashLog.note(app, e)
                false
            }
            if (changed) {
                main.post {
                    if (scanGen.get() == gen) _state.value = _state.value.copy(refined = _state.value.refined + 1)
                }
            }
        }.start()
    }
}
