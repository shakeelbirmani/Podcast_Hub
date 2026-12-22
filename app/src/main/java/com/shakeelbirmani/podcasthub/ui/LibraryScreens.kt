package com.shakeelbirmani.podcasthub.ui

import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.BookmarkRemove
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.shakeelbirmani.podcasthub.data.DownloadService
import com.shakeelbirmani.podcasthub.data.Episode
import com.shakeelbirmani.podcasthub.data.Podcast
import com.shakeelbirmani.podcasthub.data.ChannelInfo
import com.shakeelbirmani.podcasthub.data.Store
import com.shakeelbirmani.podcasthub.player.PlayerViewModel
import com.shakeelbirmani.podcasthub.ui.theme.MainGradient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun formatHistoryDate(ms: Long): String {
    if (ms <= 0L) return ""
    return SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(ms))
}

@Composable
fun LibraryScreen(
    pvm: PlayerViewModel,
    onPodcastClick: (Podcast) -> Unit
) {
    var subTab by remember { mutableIntStateOf(0) } // 0 = Subscriptions, 1 = Continue, 2 = History

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Library",
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold
            )
            if (subTab == 0) {
                ScaleButton(onClick = { Store.refreshAllSubscriptions() }) {
                    Box(
                        Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        if (Store.isRefreshingSubs) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                Icons.Rounded.Refresh,
                                contentDescription = "Refresh subscriptions",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            } else if (subTab == 2 && Store.history.isNotEmpty()) {
                TextButton(onClick = { Store.clearHistory() }) {
                    Text("Clear")
                }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val tabs = listOf("Subscriptions", "Continue", "History")
            tabs.forEachIndexed { idx, label ->
                val selected = subTab == idx
                val tabModifier = if (selected) {
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(brush = MainGradient)
                        .clickable { subTab = idx }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                } else {
                    Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                        .clickable { subTab = idx }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                }
                Box(modifier = tabModifier) {
                    Text(
                        label,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        AnimatedContent(
            targetState = subTab,
            transitionSpec = {
                fadeIn(tween(200)) togetherWith fadeOut(tween(150))
            },
            label = "librarySubTab"
        ) { activeTab ->
            when (activeTab) {
                0 -> SubscriptionsGrid(onPodcastClick = onPodcastClick)
                1 -> ContinueListeningList(pvm = pvm)
                else -> ListeningHistoryList(pvm = pvm)
            }
        }
    }
}

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
private fun SubscriptionsGrid(onPodcastClick: (Podcast) -> Unit) {
    val subs = Store.subs.toList()
    if (subs.isEmpty()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                "No subscriptions yet",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Subscribe to podcasts in Discover to see them here.",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
            )
        }
        return
    }

    var pendingUnsub by remember { mutableStateOf<Podcast?>(null) }
    pendingUnsub?.let { pod ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingUnsub = null },
            title = { Text("Unsubscribe?") },
            text = { Text("Remove \"${pod.collectionName ?: "this podcast"}\" from your library?") },
            confirmButton = {
                TextButton(onClick = {
                    Store.toggleSub(pod)
                    pendingUnsub = null
                }) { Text("Unsubscribe") }
            },
            dismissButton = { TextButton(onClick = { pendingUnsub = null }) { Text("Keep") } }
        )
    }

    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = Store.isRefreshingSubs,
        onRefresh = { Store.refreshAllSubscriptions() },
        modifier = Modifier.fillMaxSize()
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp + LocalFloatingInset.current),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(subs, key = { it.collectionId }) { pod ->
                val unplayed = Store.unplayedCount(pod.collectionId)
                val context = androidx.compose.ui.platform.LocalContext.current
                // Read from storage in the background so scrolling stays smooth
                val newest by androidx.compose.runtime.produceState(0L, pod.collectionId, Store.feedVersion, unplayed) {
                    value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        Store.cachedEpisodes(pod.collectionId)?.maxOfOrNull { it.publishedAtMs } ?: 0L
                    }
                }
                LaunchedEffect(pod.collectionId, newest) {
                    ChannelInfo.startTracking(context, pod.collectionId, newest)
                }
                val hasNew = ChannelInfo.hasNew(context, pod.collectionId, newest)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .clickable { onPodcastClick(pod) }
                        .padding(12.dp)
                ) {
                    Box {
                        AsyncImage(
                            model = pod.artworkUrl600,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(148.dp)
                                .clip(RoundedCornerShape(16.dp))
                        )
                        if (hasNew) {
                            Box(
                                Modifier
                                    .align(Alignment.TopStart)
                                    .padding(8.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(brush = MainGradient)
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text("NEW", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (unplayed > 0) {
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(8.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(brush = MainGradient)
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    "$unplayed",
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        pod.collectionName ?: "Podcast",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        pod.artistName ?: pod.primaryGenreName ?: "",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = { pendingUnsub = pod },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Icon(
                                Icons.Rounded.BookmarkRemove,
                                contentDescription = "Unsubscribe",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Remove", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContinueListeningList(pvm: PlayerViewModel) {
    val itemsList = remember(
        Store.history.size,
        Store.downloaded.size,
        Store.playedUrls.size,
        pvm.current?.audioUrl
    ) {
        Store.inProgressEpisodes()
    }

    if (itemsList.isEmpty()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                "Nothing in progress",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                "Episodes you start listening to will appear here so you can jump right back in.",
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp + LocalFloatingInset.current),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(itemsList, key = { it.first.audioUrl }) { (ep, _) ->
            EpisodeCard(ep, pvm)
        }
    }
}

@Composable
private fun ListeningHistoryList(pvm: PlayerViewModel) {
    val hist = Store.history.toList()
    if (hist.isEmpty()) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                Icons.Rounded.History,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "No listening history yet",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp + LocalFloatingInset.current),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        itemsIndexed(hist, key = { idx, entry -> "${entry.episode.audioUrl}_$idx" }) { _, entry ->
            val label = if (entry.completed) "Completed" else "Listened"
            EpisodeCard(entry.episode, pvm, status = "$label ${formatHistoryDate(entry.timestampMs)}")
        }
    }
}

@Composable
fun DownloadsScreen(pvm: PlayerViewModel) {
    val ctx = LocalContext.current
    val activeList = Store.activeEpisodes.toList()
    val failedEntries = Store.downloadErrors.entries.toList()
    val savedList = remember(Store.downloaded.toList()) {
        val seen = HashSet<String>()
        Store.downloaded.filter { seen.add(it.audioUrl) }
    }

    val sizes = remember { mutableStateMapOf<String, Long>() }
    LaunchedEffect(Store.downloaded.toList()) {
        val snapshot = savedList
        // File and content-resolver queries must stay off the main thread
        val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            snapshot.associate { it.audioUrl to Store.fileSizeBytes(it) }
        }
        sizes.putAll(result)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Downloads",
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                Store.folderLabel,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (activeList.isEmpty() && failedEntries.isEmpty() && savedList.isEmpty()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    Icons.Rounded.FolderOff,
                    contentDescription = null,
                    modifier = Modifier.size(44.dp),
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "No downloaded episodes",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "Download episodes from any podcast to listen offline.",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                )
            }
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp + LocalFloatingInset.current),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (activeList.isNotEmpty()) {
                item(key = "active_header") {
                    Text(
                        "Active & Queued (${activeList.size})",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                items(activeList, key = { "active_${it.audioUrl}" }) { ep ->
                    val prog = Store.progress[ep.audioUrl] ?: -1f
                    val bytes = Store.byteProgress[ep.audioUrl]
                    val isPaused = Store.paused[ep.audioUrl] == true || Store.isPaused(ep)
                    val animFrac by animateFloatAsState(
                        targetValue = if (prog < 0f) 0f else prog.coerceIn(0f, 1f),
                        animationSpec = tween(200, easing = FastOutSlowInEasing),
                        label = "dlProgAnim"
                    )

                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(
                                model = ep.image,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    ep.title,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val statusLine = when {
                                    isPaused -> "Paused"
                                    bytes != null && bytes.second > 0L ->
                                        "${DownloadService.formatMb(bytes.first)} / ${DownloadService.formatMb(bytes.second)}"
                                    bytes != null && bytes.first > 0L ->
                                        "${DownloadService.formatMb(bytes.first)} downloaded"
                                    prog < 0f -> "Queued\u2026"
                                    else -> "${(prog * 100).toInt()}%"
                                }
                                Text(
                                    statusLine,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ScaleButton(
                                    onClick = {
                                        if (isPaused) {
                                            Store.resume(ep)
                                        } else {
                                            Store.pause(ep)
                                            try {
                                                val intent = Intent(ctx, DownloadService::class.java).apply {
                                                    action = DownloadService.ACTION_PAUSE
                                                    putExtra("url", ep.audioUrl)
                                                }
                                                ContextCompat.startForegroundService(ctx, intent)
                                            } catch (_: Exception) {
                                            }
                                        }
                                    }
                                ) {
                                    Box(
                                        Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surface),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                            contentDescription = if (isPaused) "Resume" else "Pause",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                ScaleButton(
                                    onClick = {
                                        Store.requestRemove(ep)
                                    }
                                ) {
                                    Box(
                                        Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surface),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Rounded.Close,
                                            contentDescription = "Cancel",
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = !isPaused,
                            enter = fadeIn() + expandVertically(),
                            exit = fadeOut() + shrinkVertically()
                        ) {
                            Column {
                                Spacer(Modifier.height(8.dp))
                                if (prog < 0f) {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                } else {
                                    LinearProgressIndicator(
                                        progress = { animFrac },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (failedEntries.isNotEmpty()) {
                item(key = "failed_header") {
                    Text(
                        "Failed (${failedEntries.size})",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                items(failedEntries, key = { "failed_${it.key}" }) { (url, errMsg) ->
                    val ep = Store.findEpisode(url)
                        ?: Store.history.firstOrNull { it.episode.audioUrl == url }?.episode
                        ?: Episode(
                            title = url.substringAfterLast("/").substringBefore("?").ifBlank { "Episode" },
                            podcastTitle = "Podcast",
                            audioUrl = url,
                            image = null
                        )
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                ep.title,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                errMsg,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { Store.download(ep) }) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Retry", fontSize = 12.sp)
                        }
                        androidx.compose.material3.IconButton(onClick = {
                            Store.downloadErrors.remove(url)
                            Store.tempFile(ep).delete()
                        }) { Icon(Icons.Rounded.Close, contentDescription = "Dismiss") }
                    }
                }
            }

            if (savedList.isNotEmpty()) {
                item(key = "saved_header") {
                    Text(
                        "Downloaded (${savedList.size})",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                itemsIndexed(savedList, key = { idx, ep -> "saved_${ep.audioUrl}_$idx" }) { _, ep ->
                    EpisodeCard(ep, pvm)
                }
            }
        }
    }
}

@Composable
private fun EpisodeProgressBar(ep: Episode, pvm: PlayerViewModel, completed: Boolean = false) {
    // The playing episode follows the player so its bar moves live
    val isCurrent = pvm.current?.audioUrl == ep.audioUrl && pvm.duration > 0L
    val pos = if (isCurrent) pvm.position else Store.getPos(ep.audioUrl)
    val total = if (isCurrent) pvm.duration else Store.durationMs(ep)
    val fraction = when {
        total > 0L && pos > 0L -> (pos.toFloat() / total).coerceIn(0f, 1f)
        completed -> 1f
        else -> 0f
    }
    Spacer(Modifier.height(6.dp))
    LinearProgressIndicator(
        progress = { fraction },
        modifier = Modifier.fillMaxWidth().height(4.dp)
    )
}