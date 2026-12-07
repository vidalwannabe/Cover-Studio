package com.vidal.coverstudio.cover

import android.content.Context
import android.content.SharedPreferences
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.util.AppPrefs
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Remembers, across app restarts, what artwork.m8tec.top said about each album: it has animated
 * artwork ([available]) or it hasn't ([missing]). Albums in neither set haven't been checked.
 * Checked albums aren't searched again until the user erases this cache in Settings.
 * Also tracks the albums being checked right now (the spinning icon on the album row).
 */
object AnimatedAvailability {
    private const val KEY_MISSING = "anim_missing"
    private const val KEY_AVAILABLE = "anim_available"
    private const val SAVE_DEBOUNCE_MS = 1500L

    private var prefs: SharedPreferences? = null
    private val saveExecutor = Executors.newSingleThreadScheduledExecutor(ThreadFactory { r ->
        Thread(r, "avail-save").apply { isDaemon = true }
    })
    private var pendingSave: ScheduledFuture<*>? = null
    private val stateLock = Any()

    private val _missing = MutableStateFlow<Set<String>>(emptySet())
    val missing: StateFlow<Set<String>> = _missing.asStateFlow()

    private val _available = MutableStateFlow<Set<String>>(emptySet())
    val available: StateFlow<Set<String>> = _available.asStateFlow()

    /** Goes up on every change of [missing] or [available], for screens that refresh on it. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version.asStateFlow()

    private val _checking = MutableStateFlow<Set<String>>(emptySet())
    val checking: StateFlow<Set<String>> = _checking.asStateFlow()

    fun init(ctx: Context) {
        if (prefs != null) return
        val p = ctx.applicationContext.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        _missing.value = p.getStringSet(KEY_MISSING, emptySet()).orEmpty().toSet()
        _available.value = p.getStringSet(KEY_AVAILABLE, emptySet()).orEmpty().toSet()
    }

    fun keyOf(artist: String, album: String): String = Track.norm(artist) + "|" + Track.norm(album)
    fun keyOf(album: AlbumItem): String = keyOf(album.artistName, album.albumName)

    /** true = has animated artwork, false = hasn't, null = not checked yet. */
    fun statusOf(artist: String, album: String): Boolean? {
        val k = keyOf(artist, album)
        return when (k) {
            in _available.value -> true
            in _missing.value -> false
            else -> null
        }
    }

    fun isMissing(album: AlbumItem): Boolean = keyOf(album) in _missing.value
    fun isChecked(album: AlbumItem): Boolean = statusOf(album.artistName, album.albumName) != null

    /** Albums checked so far, both results. */
    val checkedCount: Int get() = _missing.value.size + _available.value.size

    fun markMissing(album: AlbumItem) = mark(keyOf(album), has = false)
    fun markAvailable(album: AlbumItem) = mark(keyOf(album), has = true)

    private fun mark(k: String, has: Boolean) {
        synchronized(stateLock) {
            val into = if (has) _available else _missing
            val other = if (has) _missing else _available
            if (k in into.value && k !in other.value) return
            into.update { it + k }
            other.update { it - k }
            _version.update { it + 1 }
        }
        scheduleSave()
    }

    fun clear() {
        synchronized(stateLock) {
            _missing.value = emptySet()
            _available.value = emptySet()
            _version.update { it + 1 }
        }
        flush()
    }

    fun setChecking(albumKey: String, on: Boolean) {
        _checking.update { if (on) it + albumKey else it - albumKey }
    }

    fun flush() {
        synchronized(stateLock) {
            pendingSave?.cancel(false)
            pendingSave = null
        }
        writePrefsNow()
    }

    private fun scheduleSave() {
        synchronized(stateLock) {
            pendingSave?.cancel(false)
            pendingSave = saveExecutor.schedule({ writePrefsNow() }, SAVE_DEBOUNCE_MS, TimeUnit.MILLISECONDS)
        }
    }

    private fun writePrefsNow() {
        val p = prefs ?: return
        val (miss, avail) = synchronized(stateLock) {
            HashSet(_missing.value) to HashSet(_available.value)
        }
        p.edit()
            .putStringSet(KEY_MISSING, miss)
            .putStringSet(KEY_AVAILABLE, avail)
            .apply()
    }
}
