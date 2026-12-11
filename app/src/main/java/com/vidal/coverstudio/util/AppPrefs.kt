package com.vidal.coverstudio.util

import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.vidal.coverstudio.model.Sort
import com.vidal.coverstudio.net.AnimatedFormat
import com.vidal.coverstudio.net.AnimatedQualityPref
import com.vidal.coverstudio.net.StaticFormat
import com.vidal.coverstudio.net.StaticQuality

/** Centralized SharedPreferences keys and typed readers for app-wide settings. */
object AppPrefs {
    const val PREFS_NAME = "app"
    const val DEFAULT_COVER_NAME = "cover"

    const val THEME = "theme"
    const val DYNAMIC = "dynamic"
    const val BLACK = "black"
    const val GROUP_BY_ARTIST = "groupByArtist"
    const val SORT = "sort"
    const val SORT_ASC = "sortAsc"
    const val MEDIA_PERM_ASKED = "mediaPermAsked"
    const val AUTO_UPDATE = "autoUpdate"

    const val ANIM_NAME = "anim_name"
    const val ANIM_TALL = "anim_tall"
    const val ANIM_QUALITY = "anim_quality"
    const val ANIM_FORMAT = "anim_format"
    const val ANIM_INTRO_DONE = "anim_check_intro_done"
    const val ANIM_DEEP_SEARCH = "anim_deep_search"

    const val STATIC_NAME = "static_name"
    const val STATIC_QUALITY = "static_quality"
    const val STATIC_FORMAT = "static_format"
    const val STATIC_CAA_PICK = "static_caa_pick"

    /** Columns in the static cover grid of Browse (card and batch dock). */
    const val BROWSE_GRID = "browse_grid"
    const val BROWSE_GRID_MIN = 2
    const val BROWSE_GRID_MAX = 6

    private val INVALID_FILE_CHARS = Regex("[/\\\\:*?\"<>|\\n\\r\\t\\u0000]")
    private val KNOWN_EXT_SUFFIX = Regex("\\.(mp4|webp|png|jpe?g)$", RegexOption.IGNORE_CASE)

    fun sanitizeCoverName(raw: String?): String {
        if (raw == null) return DEFAULT_COVER_NAME
        var s = raw.replace(INVALID_FILE_CHARS, "").trim().trimEnd('.', ' ')
        val stripped = s.replace(KNOWN_EXT_SUFFIX, "")
        if (stripped.isNotBlank() && stripped != s) {
            s = stripped.trim().trimEnd('.', ' ')
        }
        return if (s.isEmpty() || s == "." || s == "..") DEFAULT_COVER_NAME else s
    }

    fun animName(prefs: SharedPreferences): String = sanitizeCoverName(prefs.getString(ANIM_NAME, DEFAULT_COVER_NAME))
    fun animTall(prefs: SharedPreferences): Boolean = prefs.getBoolean(ANIM_TALL, true)
    fun animQuality(prefs: SharedPreferences): AnimatedQualityPref =
        AnimatedQualityPref.of(prefs.getString(ANIM_QUALITY, AnimatedQualityPref.Q2160_HEVC.key))
    fun animFormat(prefs: SharedPreferences): AnimatedFormat =
        AnimatedFormat.of(prefs.getString(ANIM_FORMAT, AnimatedFormat.MP4.key))
    /** Extra fallbacks in every animated artwork search (card, batch and check); off by default because it's slower. */
    fun animDeepSearch(prefs: SharedPreferences): Boolean = prefs.getBoolean(ANIM_DEEP_SEARCH, false)

    fun staticName(prefs: SharedPreferences): String = sanitizeCoverName(prefs.getString(STATIC_NAME, DEFAULT_COVER_NAME))
    fun staticQuality(prefs: SharedPreferences): StaticQuality =
        StaticQuality.of(prefs.getString(STATIC_QUALITY, StaticQuality.ORIGINAL.key))
    fun staticFormat(prefs: SharedPreferences): StaticFormat =
        StaticFormat.of(prefs.getString(STATIC_FORMAT, StaticFormat.PNG.key))
    /** Cover Art Archive in every static search (card and batch); off by default because it loads slowly. */
    fun staticCaaPick(prefs: SharedPreferences): Boolean = prefs.getBoolean(STATIC_CAA_PICK, false)

    fun browseGrid(prefs: SharedPreferences): Int =
        prefs.getInt(BROWSE_GRID, BROWSE_GRID_MIN).coerceIn(BROWSE_GRID_MIN, BROWSE_GRID_MAX)

    fun autoUpdate(prefs: SharedPreferences): Boolean = prefs.getBoolean(AUTO_UPDATE, false)
    fun groupByArtist(prefs: SharedPreferences): Boolean = prefs.getBoolean(GROUP_BY_ARTIST, false)
    fun sort(prefs: SharedPreferences): Sort = Sort.of(prefs.getString(SORT, null))
    fun sortAsc(prefs: SharedPreferences, sort: Sort): Boolean = prefs.getBoolean(SORT_ASC, sort.natural)
}

/** Reads a value from [prefs] and keeps it current while the composable is on screen. */
@Composable
internal fun <T> rememberPref(prefs: SharedPreferences, read: SharedPreferences.() -> T): T {
    val state = remember(prefs) { mutableStateOf(prefs.read()) }
    DisposableEffect(prefs) {
        state.value = prefs.read()
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, _ -> state.value = p.read() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state.value
}
