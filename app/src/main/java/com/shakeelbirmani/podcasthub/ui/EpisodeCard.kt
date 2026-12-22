package com.shakeelbirmani.podcasthub.ui

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.shakeelbirmani.podcasthub.data.*
import com.shakeelbirmani.podcasthub.player.PlayerViewModel
import com.shakeelbirmani.podcasthub.ui.theme.MainGradient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val MIN_SIZE = 100_000L // smaller figures in feeds are junk
private val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
private val limit = Semaphore(3)

internal data class Meta(val size: Long, val duration: Long, val estimated: Boolean, val checking: Boolean)
private val memory = java.util.concurrent.ConcurrentHashMap<String, Meta>()
private val probe = Semaphore(1)

/** Asks the audio server for the file size without downloading it. */
private fun serverSize(url: String): Long = try {
    val head = client.newCall(Request.Builder().url(url).head().build()).execute().use {
        if (it.isSuccessful) it.header("Content-Length")?.toLongOrNull() ?: 0L else 0L
    }
    if (head > MIN_SIZE) head
    else client.newCall(Request.Builder().url(url).header("Range", "bytes=0-0").build()).execute().use {
        it.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: 0L
    }
} catch (_: Exception) {
    0L
}

private fun fileDuration(ctx: Context, e: Episode): Long {
    val uri = Store.localUri(e) ?: return 0L
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(ctx, uri)
        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (_: Exception) {
        0L
    } finally {
        r.release()
    }
}

// Handles "3599.5" or "00:45:12.3", which the normal parser misses
private fun looseDuration(text: String): Long {
    val parts = text.trim().split(':').map { it.toDoubleOrNull() ?: return 0L }
    return (parts.fold(0.0) { total, p -> total * 60 + p } * 1000).toLong()
}

/** Reads the length from the start of the online audio file. */
private fun serverDuration(url: String): Long {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(url, mapOf("User-Agent" to "PodcastHub/1.0"))
        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
    } catch (_: Exception) {
        0L
    } finally {
        r.release()
    }
}

// The one place every screen gets size and length from
@Composable
internal fun rememberMeta(e: Episode): Meta {
    val ctx = LocalContext.current.applicationContext
    val done = Store.isDownloaded(e)
    val fresh = Store.memCached(e.podcastId)?.firstOrNull { it.audioUrl == e.audioUrl }
        ?: Store.findEpisode(e.audioUrl)
    val feedSize = maxOf(e.sizeBytes, fresh?.sizeBytes ?: 0L)
    var known = Store.durationMs(e)
    if (known <= 0L) known = looseDuration(e.duration)
    if (known <= 0L && fresh != null) known = Store.durationMs(fresh)
    val start = memory[e.audioUrl] ?: Meta(feedSize, known, false, true)
    val meta by produceState(start, e.audioUrl, done, feedSize, known) {
        val prefs = ctx.getSharedPreferences("epinfo", Context.MODE_PRIVATE)
        var size = prefs.getLong(e.audioUrl, 0L).takeIf { it > MIN_SIZE } ?: feedSize
        var duration = known
        value = Meta(size, duration, false, true)
        if (done) withContext(Dispatchers.IO) {
            Store.fileSizeBytes(e).takeIf { it > 0L }?.let { size = it }
            if (duration <= 0L) duration = fileDuration(ctx, e)
        } else {
            if (size <= MIN_SIZE) limit.withPermit { size = withContext(Dispatchers.IO) { serverSize(e.audioUrl) } }
            // -1 means the server was already tried and had no answer
            if (duration <= 0L && prefs.getLong("t_" + e.audioUrl, 0L) == 0L) probe.withPermit {
                duration = withContext(Dispatchers.IO) { serverDuration(e.audioUrl) }
                if (duration <= 0L) prefs.edit().putLong("t_" + e.audioUrl, -1L).apply()
            }
        }
        if (duration > 0L) Store.setDuration(e.audioUrl, duration)
        if (size > MIN_SIZE) prefs.edit().putLong(e.audioUrl, size).apply()
        // Last resort: estimate from the size at a typical 128 kbps
        val estimated = duration <= 0L && size > MIN_SIZE
        if (estimated) duration = size / 16L
        value = Meta(size, duration, estimated, false).also { memory[e.audioUrl] = it }
    }
    return meta
}

private fun length(ms: Long): String {
    val m = (ms / 60_000L).coerceAtLeast(1L)
    return if (m >= 60) "${m / 60}h ${m % 60}m" else "$m min"
}

internal fun timeText(m: Meta) = when {
    m.duration > 0L -> (if (m.estimated) "~" else "") + length(m.duration)
    m.checking -> "Checking\u2026"
    else -> "Length unknown"
}

internal fun sizeText(m: Meta) = when {
    m.size > MIN_SIZE -> DownloadService.formatMb(m.size)
    m.checking -> "Checking\u2026"
    else -> "Size unknown"
}

@Composable
fun episodeInfo(e: Episode): String {
    val m = rememberMeta(e)
    return "${timeText(m)} \u2022 ${sizeText(m)}"
}

@Composable
private fun InfoChip(icon: ImageVector, text: String) {
    Row(
        Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(icon, null, Modifier.size(12.dp))
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeCard(
    ep: Episode,
    pvm: PlayerViewModel,
    modifier: Modifier = Modifier,
    fallbackImage: String? = null,
    status: String? = null
) {
    var menu by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    val m = rememberMeta(ep)
    val current = pvm.current?.audioUrl == ep.audioUrl
    val playing = current && pvm.isPlaying
    val played = Store.isPlayed(ep)
    val done = Store.isDownloaded(ep)
    val progress = Store.progress[ep.audioUrl]
    val pos = if (current) pvm.position else Store.getPos(ep.audioUrl)
    val total = if (current && pvm.duration > 0) pvm.duration else m.duration
    val date = remember(ep.publishedAtMs) {
        if (ep.publishedAtMs > 0) SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(ep.publishedAtMs)) else ""
    }
    val started = !played && pos > 5_000L && total > pos
    val playLabel = when {
        playing -> "Pause"
        started -> "Resume"
        played -> "Replay"
        else -> "Play"
    }
    val colors = MaterialTheme.colorScheme

    Surface(
        onClick = { details = true },
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = if (current) colors.primaryContainer else colors.surface,
        border = BorderStroke(1.dp, if (current) colors.primary else colors.onSurface.copy(alpha = 0.08f)),
        shadowElevation = 2.dp
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AsyncImage(
                    ep.image ?: fallbackImage, null,
                    Modifier.size(72.dp).clip(RoundedCornerShape(16.dp)).background(colors.surfaceVariant),
                    contentScale = ContentScale.Crop
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        listOf(status ?: date, ep.podcastTitle).filter { it.isNotEmpty() }.joinToString(" \u2022 "),
                        fontSize = 11.sp, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        ep.title, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold,
                        color = colors.onSurface.copy(alpha = if (played) 0.55f else 1f),
                        maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        InfoChip(Icons.Rounded.Schedule, timeText(m))
                        InfoChip(Icons.Rounded.SdStorage, sizeText(m))
                    }
                }
            }
            if (started) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LinearProgressIndicator(
                    progress = { (pos.toFloat() / total).coerceIn(0f, 1f) },
                    modifier = Modifier.weight(1f).height(5.dp).clip(CircleShape)
                )
                Text("${length(total - pos)} left", fontSize = 11.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.clip(CircleShape).background(MainGradient).clickable { pvm.play(ep) }
                        .heightIn(min = 40.dp).padding(start = 14.dp, end = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, tint = Color.White)
                    Text(playLabel, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
                Spacer(Modifier.weight(1f))
                if (played) Icon(Icons.Rounded.CheckCircle, "Played", tint = colors.primary)
                IconButton(onClick = { if (done || progress != null) Store.requestRemove(ep) else Store.download(ep) }) {
                    when {
                        done -> Icon(Icons.Rounded.DownloadDone, "Delete download", tint = colors.primary)
                        progress == null -> Icon(Icons.Rounded.Download, "Download")
                        progress < 0f -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        else -> CircularProgressIndicator(progress = { progress }, modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More options") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Add to Up Next") }, onClick = { menu = false; pvm.addToQueue(ep) })
                        DropdownMenuItem(
                            text = { Text(if (played) "Mark unplayed" else "Mark played") },
                            onClick = { menu = false; Store.setPlayed(ep, !played) }
                        )
                    }
                }
            }
        }
    }

    if (details) ModalBottomSheet(onDismissRequest = { details = false }) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(ep.title, fontSize = 19.sp, fontWeight = FontWeight.Bold)
            Text(listOf(date, timeText(m), sizeText(m)).filter { it.isNotEmpty() }.joinToString(" \u2022 "), fontSize = 13.sp)
            Button(onClick = { details = false; pvm.play(ep) }) { Text(playLabel) }
            Text(ep.description.ifBlank { "No show notes." }, fontSize = 14.sp, lineHeight = 21.sp)
        }
    }
}