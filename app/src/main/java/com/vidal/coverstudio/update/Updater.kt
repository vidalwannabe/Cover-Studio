package com.vidal.coverstudio.update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import com.vidal.coverstudio.BuildConfig
import com.vidal.coverstudio.net.Net
import com.vidal.coverstudio.net.optNonBlank
import com.vidal.coverstudio.util.AppPrefs
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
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

    private const val API = "https://api.github.com/repos/vidalwannabe/Cover-Studio/releases/latest"

    class Release(val version: String, val apkUrl: String)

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
        if (!AppPrefs.autoUpdate(AppPrefs.of(a))) return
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
    private fun isNewer(candidate: String, current: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").removePrefix("V").split('.')
            .map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val a = parts(candidate); val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private val downloading = AtomicBoolean(false)

    /**
     * The latest release, if it is newer than [current] and has an APK attached. Throws when it
     * can't tell (no internet, GitHub down).
     */
    private fun check(current: String): Release? {
        val o = JSONObject(Net.getText(API, label = "GitHub") ?: throw IOException("No release information"))
        val tag = o.optNonBlank("tag_name") ?: return null
        if (!isNewer(tag, current)) return null
        val assets = o.optJSONArray("assets") ?: return null
        val apk = (0 until assets.length()).firstNotNullOfOrNull { i ->
            assets.optJSONObject(i)
                ?.takeIf { it.optString("name").endsWith(".apk", ignoreCase = true) }
                ?.optNonBlank("browser_download_url")
        } ?: return null
        return Release(tag.removePrefix("v").removePrefix("V"), apk)
    }

    /**
     * Looks for a newer version and, if there is one, asks to download and install it. Used when the
     * app opens ([quiet]: says nothing when there is no update or no internet) and when "Auto update"
     * is turned on in Settings (then it reports the result: up to date, or couldn't check).
     */
    fun checkAndOffer(a: Activity, quiet: Boolean) {
        if (busy) return
        busy = true
        val current = BuildConfig.VERSION_NAME
        Thread {
            val result = runCatching { check(current) }
            a.runOnUiThread {
                busy = false
                if (a.isDestroyed) return@runOnUiThread
                val r = result.getOrNull()
                when {
                    r != null -> {
                        busy = true // until the dialog closes
                        _offer.value = Offer(r, current)
                    }
                    quiet -> {}
                    result.isFailure -> Toast.makeText(a, "Couldn't check for updates.", Toast.LENGTH_SHORT).show()
                    else -> Toast.makeText(a, "You have the latest version.", Toast.LENGTH_SHORT).show()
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
        Toast.makeText(a, "Downloading version ${r.version}…", Toast.LENGTH_LONG).show()
        val app = a.applicationContext
        Thread {
            val file = try { download(app, r) } catch (_: Exception) { null } finally { downloading.set(false) }
            a.runOnUiThread {
                when {
                    file == null -> Toast.makeText(app, "Couldn't download the update.", Toast.LENGTH_LONG).show()
                    a.isDestroyed -> pending = file
                    else -> install(a, file)
                }
            }
        }.start()
    }

    /** Downloads the APK to `cacheDir/updates` (as .part first). */
    private fun download(ctx: Context, r: Release): File {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // older APKs
        val file = File(dir, "cover_studio_${r.version}.apk")
        val part = File(file.path + ".part")
        try {
            Net.downloadToFile(r.apkUrl, part, label = "Update")
            if (!part.renameTo(file)) error("could not save the update")
        } finally {
            part.delete()
        }
        return file
    }

    /**
     * Opens Android's installer. Without the permission to install apps from this source, it takes
     * the person to the system screen and keeps the APK in [pending] to try again when they return.
     */
    fun install(a: Activity, file: File) {
        if (!a.packageManager.canRequestPackageInstalls()) {
            pending = file
            a.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${a.packageName}")))
            return
        }
        pending = null
        val uri = Uri.parse("content://${a.packageName}.apk/${file.name}") // ApkProvider authority in the manifest
        a.startActivity(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
