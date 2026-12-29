package com.vidal.coverstudio.scan

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

object MediaPermissions {
    fun allScanPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(
                Manifest.permission.READ_MEDIA_AUDIO,
                Manifest.permission.READ_MEDIA_IMAGES,
                Manifest.permission.READ_MEDIA_VIDEO,
            )
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

    fun hasAudio(ctx: Context): Boolean = granted(ctx, Manifest.permission.READ_MEDIA_AUDIO)
    fun hasImages(ctx: Context): Boolean = granted(ctx, Manifest.permission.READ_MEDIA_IMAGES)
    fun hasVideo(ctx: Context): Boolean = granted(ctx, Manifest.permission.READ_MEDIA_VIDEO)

    /** Before Android 13 one storage permission covers all three media types. */
    private fun granted(ctx: Context, mediaPermission: String): Boolean {
        val p = if (Build.VERSION.SDK_INT >= 33) mediaPermission else Manifest.permission.READ_EXTERNAL_STORAGE
        return ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    }
}
