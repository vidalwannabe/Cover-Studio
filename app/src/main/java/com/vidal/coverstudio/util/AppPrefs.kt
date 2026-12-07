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
import com.vidal.coverstudio.net.StaticSource

/** Centralized SharedPreferences keys and typed readers for app-wide settings. */
object AppPrefs {
    const val PREFS_NAME = "app"

    const val THEME = "theme"
    const val DYNAMIC = "dynamic"
    const val BLACK = "black"
    const val GROUP_BY_ARTIST = "groupByArtist"
    const val SORT = "sort"
    const val SORT_ASC = "sortAsc"
    const val MEDIA_PERM_ASKED = "mediaPermAsked"

    const val ANIM_ENABLED = "anim_enabled"
    const val ANIM_TALL = "anim_tall"
    const val ANIM_QUALITY = "anim_quality"
    const val ANIM_FORMAT = "anim_format"
    const val ANIM_CHECK_AFTER_SCAN = "anim_check_after_scan"
    const val ANIM_INTRO_DONE = "anim_check_intro_done"

    const val SRC_ITUNES = "src_itunes"
    const val SRC_DEEZER = "src_deezer"
    const val SRC_CAA = "src_caa"
    const val STATIC_QUALITY = "static_quality"
    const val STATIC_FORMAT = "static_format"

    fun animEnabled(prefs: SharedPreferences): Boolean = prefs.getBoolean(ANIM_ENABLED, true)
    fun animTall(prefs: SharedPreferences): Boolean = prefs.getBoolean(ANIM_TALL, true)
    fun animQuality(prefs: SharedPreferences): AnimatedQualityPref =
        AnimatedQualityPref.of(prefs.getString(ANIM_QUALITY, AnimatedQualityPref.Q2160_HEVC.key))
    fun animFormat(prefs: SharedPreferences): AnimatedFormat =
        AnimatedFormat.of(prefs.getString(ANIM_FORMAT, AnimatedFormat.MP4.key))
    fun animCheckAfterScan(prefs: SharedPreferences): Boolean = prefs.getBoolean(ANIM_CHECK_AFTER_SCAN, false)

    fun staticQuality(prefs: SharedPreferences): StaticQuality =
        StaticQuality.of(prefs.getString(STATIC_QUALITY, StaticQuality.ORIGINAL.key))
    fun staticFormat(prefs: SharedPreferences): StaticFormat =
        StaticFormat.of(prefs.getString(STATIC_FORMAT, StaticFormat.PNG.key))

    fun enabledStaticSources(prefs: SharedPreferences): Set<StaticSource> = buildSet {
        if (prefs.getBoolean(SRC_ITUNES, true)) add(StaticSource.ITUNES)
        if (prefs.getBoolean(SRC_DEEZER, true)) add(StaticSource.DEEZER)
        if (prefs.getBoolean(SRC_CAA, true)) add(StaticSource.COVER_ART_ARCHIVE)
    }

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
