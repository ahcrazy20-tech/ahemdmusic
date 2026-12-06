package com.ahmedsoliman.asmusic.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ahmedsoliman.asmusic.core.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** "A new version is ready" prompt: download inside the app, then open the installer. */
@Composable
fun UpdateDialog(info: Updater.Info, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val progress by Updater.progress.collectAsState()
    var error by remember { mutableStateOf<String?>(null) }
    var file by remember { mutableStateOf<java.io.File?>(null) }

    fun installNow(f: java.io.File) {
        if (!Updater.canInstall(ctx)) {
            error = "Allow Tarab to install updates, then tap Install again."
            Updater.askInstallPermission(ctx)
        } else {
            runCatching { Updater.install(ctx, f) }.onFailure { error = "Couldn't open the installer." }
        }
    }

    AlertDialog(
        onDismissRequest = { if (progress == null) onDismiss() },
        title = { Text("Update available") },
        text = {
            Column {
                Text("Build ${info.code} is ready (you have ${Updater.installedCode(ctx)}).")
                if (info.notes.isNotBlank()) Text(
                    info.notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
                if (info.sizeMb > 0) Text(
                    "%.1f MB · your library and settings stay.".format(info.sizeMb),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp)
                )
                progress?.let {
                    LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = progress == null,
                onClick = {
                    error = null
                    val ready = file
                    if (ready != null && ready.exists()) installNow(ready)
                    else scope.launch {
                        val f = withContext(Dispatchers.IO) { Updater.download(ctx, info) }
                        if (f == null) error = "Download failed. Check your connection." else { file = f; installNow(f) }
                    }
                }
            ) { Text(if (file != null) "Install" else "Update now") }
        },
        dismissButton = {
            TextButton(enabled = progress == null, onClick = onDismiss) { Text("Later") }
        }
    )
}
