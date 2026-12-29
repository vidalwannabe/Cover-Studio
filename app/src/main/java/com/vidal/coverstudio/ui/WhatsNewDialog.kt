package com.vidal.coverstudio.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.vidal.coverstudio.util.AppPrefs

/** Version code the notes below belong to: raise it together with new notes. */
private const val NOTES_VERSION = 3

/** Same text as the GitHub release. */
private val NOTES = listOf(
    "New download queue: keep adding albums while others download",
    "Quality options show the real size, codec and format, such as 2160x2160 HEVC MP4, and follow the Square or Tall aspect",
)

/** Release notes, shown the first time the app opens after an update and never on a new install. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun WhatsNewDialog() {
    val ctx = LocalContext.current
    var visible by remember { mutableStateOf(hasUnseenNotes(ctx)) }
    if (!visible) return
    val close = {
        markNotesSeen(ctx)
        visible = false
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("What's new") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (note in NOTES) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("•")
                        Text(note)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = close, shapes = ButtonDefaults.shapes()) { Text("OK") }
        },
    )
}

private fun hasUnseenNotes(ctx: Context): Boolean {
    if (AppPrefs.of(ctx).getInt(AppPrefs.NOTES_SEEN, 0) >= NOTES_VERSION) return false
    val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
    val updated = info.lastUpdateTime != info.firstInstallTime
    // A new install has nothing to compare with: these notes never show there, not even after later updates
    if (!updated) markNotesSeen(ctx)
    return updated
}

private fun markNotesSeen(ctx: Context) =
    AppPrefs.of(ctx).edit().putInt(AppPrefs.NOTES_SEEN, NOTES_VERSION).apply()
