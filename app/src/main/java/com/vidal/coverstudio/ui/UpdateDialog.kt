package com.vidal.coverstudio.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vidal.coverstudio.update.Updater

/**
 * "Update available" dialog for auto update ([Updater.offer]). Each screen calls it inside its own
 * theme; only the visible screen shows it (the state is read only while the screen is in front),
 * and "Update" downloads the new version from that screen.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UpdateDialog() {
    val activity = LocalActivity.current ?: return
    val offer by Updater.offer.collectAsStateWithLifecycle()
    val o = offer ?: return
    AlertDialog(
        onDismissRequest = { Updater.later() },
        title = { Text("Update available") },
        text = { Text("Version ${o.release.version} is available (you have ${o.current}).") },
        confirmButton = {
            TextButton(onClick = { Updater.accept(activity) }, shapes = ButtonDefaults.shapes()) { Text("Update") }
        },
        dismissButton = {
            TextButton(onClick = { Updater.later() }, shapes = ButtonDefaults.shapes()) { Text("Later") }
        },
    )
}
