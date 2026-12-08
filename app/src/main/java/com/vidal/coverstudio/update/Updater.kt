package com.vidal.coverstudio.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.vidal.coverstudio.ui.theme.appVersionName
import com.vidal.coverstudio.util.AppPrefs
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Auto update (switch in Settings > About), ported from TTML Studio: when the app comes to the
 * front it looks for a newer GitHub release, downloads the attached APK to the app's cache and
 * opens Android's installer, which always asks the person to confirm. With no internet, no
 * release or no APK attached, it does nothing.
 */
object Updater {

    private const val API = "https://api.github.com/repos/vidalwannabe/Artwork-Fetcher/releases/latest"

    class Release(val version: String, val apkUrl: String, val notes: String)

    /** The newer version offered and the installed one (for the dialog text). */
    class Offer(val release: Release, val current: String)

    private val _offer = MutableStateFlow<Offer?>(null)
    /** "Update available" dialog on screen (ui/UpdateDialog.kt shows this state). */
    val offer: StateFlow<Offer?> = _offer

    /** Screens started right now (between onStart and onStop); going from 0 to 1 means the app came to the front. */
    private var started = 0
    /** The screen that stopped is being recreated: the next start doesn't count as opening the app. */
    private var recreating = false
    /** Checking now, or the dialog is up: don't check again on top of it. */
    private var busy = false

    /**
     * Called from each screen's onStart. When the app comes to the front (opened from scratch or
     * brought back from recents) with "Auto update" on, it quietly looks for a newer version.
     */
    fun onScreenStart(a: Activity) {
        started++
        val came = started == 1 && !recreating
        recreating = false
        if (came && pending != null && !a.packageManager.canRequestPackageInstalls()) pending = null
        if (!came || pending != null) return
        if (!AppPrefs.autoUpdate(a.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE))) return
        checkAndOffer(a, quiet = true)
    }

    /** Called from each screen's onStop. */
    fun onScreenStop(a: Activity) {
        if (started > 0) started--
        if (a.isChangingConfigurations) recreating = true
    }
    /** Downloaded APK waiting for the permission to install apps from this source. */
    @Volatile var pending: File? = null

    /**
     * Compares versions by dot-separated numeric parts ("2.28" > "2.2" because 28 > 2;
     * "2.10" > "2.9"). Ignores a leading "v" and anything that isn't a digit in each part.
     */
    fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V").split('.')
            .map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val a = parts(candidate); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** The last [check] failed (no internet, GitHub down): it can't tell there is no newer version. */
    @Volatile var failed = false
    private val downloading = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The latest release, if it is newer than [current] and has an APK attached. Null on any failure ([failed]). */
    fun check(current: String): Release? = try {
        failed = false
        val con = URL(API).openConnection() as HttpURLConnection
        con.setRequestProperty("User-Agent", "ArtworkFetcher/$current")
        con.setRequestProperty("Accept", "application/vnd.github+json")
        con.connectTimeout = 10000; con.readTimeout = 15000
        try {
            if (con.responseCode != 200) {
                failed = true
                null
            } else {
                val o = JSONObject(con.inputStream.use { String(it.readBytes(), Charsets.UTF_8) })
                val tag = o.optString("tag_name", "")
                val assets = o.optJSONArray("assets")
                var apk: String? = null
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.optJSONObject(i) ?: continue
                    if (a.optString("name").endsWith(".apk", ignoreCase = true)) { apk = a.optString("browser_download_url"); break }
                }
                if (tag.isNotEmpty() && apk != null && apk.isNotEmpty() && isNewer(tag, current))
                    Release(tag.removePrefix("v").removePrefix("V"), apk, o.optString("body", "")) else null
            }
        } finally { con.disconnect() }
    } catch (_: Exception) { failed = true; null }

    /**
     * Looks for a newer version and, if there is one, asks to download and install it. Used when the
     * app opens ([quiet]: says nothing when there is no update or no internet) and when "Auto update"
     * is turned on in Settings (then it reports the result: up to date, or couldn't check).
     */
    fun checkAndOffer(a: Activity, quiet: Boolean) {
        if (busy) return
        busy = true
        val current = a.appVersionName()
        Thread {
            val r = check(current)
            val couldNotCheck = failed
            a.runOnUiThread {
                busy = false
                if (a.isDestroyed) return@runOnUiThread
                when {
                    r != null -> {
                        busy = true // until the dialog closes
                        _offer.value = Offer(r, current)
                    }
                    quiet -> {}
                    couldNotCheck -> android.widget.Toast.makeText(a, "Couldn't check for updates.", android.widget.Toast.LENGTH_SHORT).show()
                    else -> android.widget.Toast.makeText(a, "You have the latest version.", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    /** "Update" in the dialog: closes it and downloads the new version from screen [a]. */
    fun accept(a: Activity) {
        val o = _offer.value ?: return
        _offer.value = null
        busy = false
        downloadAndInstall(a, o.release)
    }

    /** "Later" in the dialog, or the dialog dismissed (back, tap outside). */
    fun later() {
        _offer.value = null
        busy = false
    }

    private fun downloadAndInstall(a: Activity, r: Release) {
        if (!downloading.compareAndSet(false, true)) return
        android.widget.Toast.makeText(a, "Downloading version ${r.version}…", android.widget.Toast.LENGTH_LONG).show()
        val app = a.applicationContext
        Thread {
            val file = try { download(app, r) } catch (_: Exception) { null } finally { downloading.set(false) }
            a.runOnUiThread {
                if (file == null) { android.widget.Toast.makeText(app, "Couldn't download the update.", android.widget.Toast.LENGTH_LONG).show(); return@runOnUiThread }
                if (!a.isDestroyed) install(a, file) else pending = file
            }
        }.start()
    }

    /** Downloads the APK to `cacheDir/updates` (as .part first). */
    fun download(ctx: Context, r: Release): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // older APKs
        val file = File(dir, "artwork_fetcher_${r.version}.apk")
        val part = File(file.path + ".part")
        var url = URL(r.apkUrl)
        var con = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 30000
        }
        // GitHub redirects the download to another host
        var hops = 0
        try {
            while (con.responseCode in 301..308 && hops++ < 5) {
                val next = con.getHeaderField("Location") ?: break
                con.disconnect()
                url = URL(url, next)
                con = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15000
                    readTimeout = 30000
                }
            }
            if (con.responseCode != 200) error("HTTP ${con.responseCode}")
            val total = con.contentLengthLong
            var done = 0L
            con.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); done += n
                    }
                }
            }
            if (total > 0 && done != total) error("incomplete download ($done of $total)")
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally { con.disconnect() }
        if (!part.renameTo(file)) error("could not save the update")
        return file
    }

    /**
     * Opens Android's installer. Without the permission to install apps from this source, it takes
     * the person to the system screen and keeps the APK in [pending] to try again when they return.
     */
    fun install(a: Activity, file: File) {
        if (!a.packageManager.canRequestPackageInstalls()) {
            pending = file
            a.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")))
            return
        }
        pending = null
        val uri = Uri.parse("content://${a.packageName}.apk/${file.name}") // ApkProvider authority in the manifest
        a.startActivity(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
