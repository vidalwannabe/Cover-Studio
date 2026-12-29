package com.vidal.coverstudio.cover

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.net.MusicHoardersRemoteServer
import com.vidal.coverstudio.ui.main.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates manual animated cover selection via `covers.musichoarders.xyz` using a loopback
 * HTTP server (`remote.port`) and Custom Tabs (or the default browser as fallback).
 */
object MusicHoardersPicker {
    private val lock = Any()
    private var activeServer: MusicHoardersRemoteServer? = null

    private val _waitingAlbumKey = MutableStateFlow<String?>(null)
    val waitingAlbumKey: StateFlow<String?> = _waitingAlbumKey.asStateFlow()

    @Volatile var waitingAlbumName: String? = null
        private set

    fun isWaiting(): Boolean = _waitingAlbumKey.value != null

    fun start(
        ctx: Context,
        album: AlbumItem,
        darkTheme: Boolean,
        covers: CoverLoader,
        onBeforeDownload: () -> Unit,
        onDownloadCompleted: () -> Unit,
    ): Boolean {
        if (CoverDownloadManager.isBusy() || AvailabilityChecker.state.value.running) return false
        onBeforeDownload()

        val app = ctx.applicationContext
        val server: MusicHoardersRemoteServer
        synchronized(lock) {
            activeServer?.stop()
            activeServer = null
            server = MusicHoardersRemoteServer(
                onPick = { pick ->
                    // Start download before clearing waitingAlbumKey so CoverDownloadService stays active seamlessly
                    CoverDownloadManager.downloadAnimatedFromUrl(
                        ctx = app,
                        album = album,
                        pick = pick,
                        covers = covers,
                        onCompleted = onDownloadCompleted,
                    )
                    synchronized(lock) {
                        activeServer = null
                        _waitingAlbumKey.value = null
                        waitingAlbumName = null
                    }
                    runCatching {
                        app.startActivity(
                            Intent(app, MainActivity::class.java).apply {
                                addFlags(
                                    Intent.FLAG_ACTIVITY_NEW_TASK or
                                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                                )
                            },
                        )
                    }
                },
                // Nobody picked in time: without this the notification would wait forever
                onTimeout = { cancel(app) },
            )
            activeServer = server
            _waitingAlbumKey.value = album.key
            waitingAlbumName = album.albumName
        }

        CoverDownloadService.start(app)

        val url = MusicHoardersRemoteServer.buildPickerUrl(
            artist = album.artistName,
            album = album.albumName,
            port = server.port,
            darkTheme = darkTheme,
        )
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
            putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
            putExtra("androidx.browser.customtabs.extra.COLOR_SCHEME", if (darkTheme) 2 else 1)
            if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            ctx.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            cancel(app)
            Toast.makeText(ctx, "No browser found to open Music Hoarders.", Toast.LENGTH_SHORT).show()
            false
        }
    }

    fun cancel(ctx: Context? = null) {
        val prev: MusicHoardersRemoteServer?
        synchronized(lock) {
            prev = activeServer
            activeServer = null
            _waitingAlbumKey.value = null
            waitingAlbumName = null
        }
        prev?.stop()
        if (ctx != null) {
            CoverDownloadService.finish(ctx.applicationContext)
        }
    }
}
