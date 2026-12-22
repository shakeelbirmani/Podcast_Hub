package com.shakeelbirmani.podcasthub.ui

import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.shakeelbirmani.podcasthub.data.DownloadService
import com.shakeelbirmani.podcasthub.data.Store

@Composable
fun ConfirmRemoveDialog() {
    val episode = Store.confirmRemove ?: return
    val context = LocalContext.current
    val downloaded = Store.isDownloaded(episode)
    val close = { Store.confirmRemove = null }

    AlertDialog(
        onDismissRequest = close,
        title = { Text(if (downloaded) "Delete download?" else "Cancel download?") },
        text = {
            Text(
                if (downloaded) "You haven't finished \"${episode.title}\". Delete it from this device?"
                else "\"${episode.title}\" isn't fully downloaded. The partial file will be deleted."
            )
        },
        confirmButton = {
            TextButton(onClick = {
                if (downloaded) {
                    Store.delete(episode)
                } else {
                    Store.cancel(episode)
                    try {
                        val intent = Intent(context, DownloadService::class.java)
                            .setAction(DownloadService.ACTION_CANCEL)
                            .putExtra("url", episode.audioUrl)
                        ContextCompat.startForegroundService(context, intent)
                    } catch (_: Exception) {
                    }
                    Store.tempFile(episode).delete()
                }
                close()
            }) { Text(if (downloaded) "Delete" else "Cancel download") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Keep") } }
    )
}
