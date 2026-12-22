package com.shakeelbirmani.podcasthub.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.BookmarkAdded
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RemoveDone
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.shakeelbirmani.podcasthub.data.Episode
import com.shakeelbirmani.podcasthub.data.Podcast
import com.shakeelbirmani.podcasthub.data.Rss
import com.shakeelbirmani.podcasthub.data.ShowOverride
import com.shakeelbirmani.podcasthub.data.Store
import com.shakeelbirmani.podcasthub.player.PlayerViewModel
import com.shakeelbirmani.podcasthub.ui.theme.MainGradient
import com.shakeelbirmani.podcasthub.ui.theme.Violet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

private fun formatPubDate(ms: Long): String {
    if (ms <= 0L) return ""
    val sdf = java.text.SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    return sdf.format(java.util.Date(ms))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    podcast: Podcast,
    pvm: PlayerViewModel,
    onBack: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val memCached = remember(podcast.collectionId) { Store.memCached(podcast.collectionId) }
    var episodes by remember(podcast.collectionId) { mutableStateOf(memCached ?: emptyList()) }
    var loading by remember(podcast.collectionId) { mutableStateOf(memCached == null) }
    var error by remember(podcast.collectionId) { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    var showOverridesDialog by remember { mutableStateOf(false) }
    var episodeFilter by remember { mutableIntStateOf(0) } // 0 = All, 1 = Unplayed, 2 = Downloaded
    var visibleCount by remember(podcast.collectionId) { mutableIntStateOf(25) }

    val subbed = Store.isSub(podcast)
    val autoDlEnabled = Store.autoDownloadChannels[podcast.collectionId] == true

    var refreshing by remember(podcast.collectionId) { mutableStateOf(false) }

    val reloadLock = remember(podcast.collectionId) { kotlinx.coroutines.sync.Mutex() }

    suspend fun reload() {
        // If a load is already running, wait for it instead of starting another
        if (!reloadLock.tryLock()) {
            reloadLock.lock()
            reloadLock.unlock()
            return
        }
        error = null
        if (episodes.isEmpty()) loading = true
        try {
            val feed = podcast.feedUrl?.takeIf { it.isNotBlank() }
                ?: Store.findFeedUrl(podcast.collectionName)
            var failed = false
            val loaded = withContext(Dispatchers.IO) {
                if (feed.isNullOrBlank()) {
                    emptyList()
                } else {
                    val parsed = Rss.loadFull(feed, podcast.collectionName ?: "", podcast.artworkUrl600, podcast.collectionId)
                    failed = parsed.failed || parsed.partial
                    Store.withOldIfPartial(podcast.collectionId, parsed)
                }
            }
            if (loaded.isNotEmpty()) {
                episodes = loaded
                Store.cacheEpisodes(podcast.collectionId, loaded)
            }
            if (episodes.isEmpty()) {
                error = if (failed) "Couldn't load episodes. Check your connection."
                else "No episodes found in feed."
            } else if (loaded.isEmpty()) {
                Store.toast("Couldn't refresh. Check your connection.")
            }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (episodes.isEmpty()) {
                error = e.localizedMessage ?: "Couldn't load episodes."
            } else {
                Store.toast("Couldn't refresh. Check your connection.")
            }
        } finally {
            loading = false
            reloadLock.unlock()
        }
    }

    // Show new episodes after a library or background refresh
    LaunchedEffect(Store.feedVersion) {
        Store.memCached(podcast.collectionId)?.takeIf { it.isNotEmpty() }?.let {
            episodes = it
            loading = false
            error = null
        }
    }

    LaunchedEffect(podcast.collectionId, podcast.feedUrl) {
        Store.rememberPodcast(podcast)
        val cached = Store.cachedEpisodes(podcast.collectionId)
        if (!cached.isNullOrEmpty()) {
            episodes = cached
            loading = false
        } else {
            loading = true
        }
        reload()
    }

    val dedupedEpisodes = remember(episodes) {
        val seen = HashSet<String>(episodes.size)
        episodes.filter { ep -> seen.add(ep.audioUrl) }
    }

    val playedVersion = Store.playedUrls.size
    val downloadedVersion = Store.downloaded.size
    val filteredEpisodes = remember(dedupedEpisodes, searchQuery, episodeFilter, playedVersion, downloadedVersion) {
        dedupedEpisodes.filter { ep ->
            val matchesQuery = searchQuery.isBlank() ||
                    ep.title.contains(searchQuery, ignoreCase = true)
            val matchesFilter = when (episodeFilter) {
                1 -> Store.playedUrls[ep.audioUrl] != true
                2 -> Store.isDownloaded(ep)
                else -> true
            }
            matchesQuery && matchesFilter
        }
    }

    val pagedEpisodes = remember(filteredEpisodes, visibleCount) {
        filteredEpisodes.take(visibleCount)
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        TopAppBar(
            title = {
                Text(
                    podcast.collectionName ?: "Podcast",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.Bold
                )
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
            },
            actions = {
                IconButton(onClick = { searchOpen = !searchOpen }) {
                    Icon(
                        if (searchOpen) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = "Search episodes"
                    )
                }
                IconButton(onClick = { showOverridesDialog = true }) {
                    Icon(Icons.Rounded.Tune, contentDescription = "Show playback settings")
                }
                if (dedupedEpisodes.isNotEmpty()) {
                    val allPlayed = dedupedEpisodes.all { Store.playedUrls[it.audioUrl] == true }
                    IconButton(
                        onClick = {
                            if (allPlayed) {
                                Store.clearAllEpisodesPlayed(podcast.collectionId, dedupedEpisodes)
                            } else {
                                Store.markAllEpisodesPlayed(podcast.collectionId, dedupedEpisodes)
                            }
                        }
                    ) {
                        Icon(
                            if (allPlayed) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll,
                            contentDescription = if (allPlayed) "Mark all unplayed" else "Mark all played"
                        )
                    }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent
            )
        )

        AnimatedVisibility(
            visible = searchOpen,
            enter = fadeIn(tween(180)) + slideInVertically(tween(180)) { -it / 2 },
            exit = fadeOut(tween(150)) + slideOutVertically(tween(150)) { -it / 2 }
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    visibleCount = 25
                },
                placeholder = { Text("Search episodes in this show\u2026") },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true // set right away so the spinner can't stick
                scope.launch {
                    try {
                        reload()
                        kotlinx.coroutines.delay(300)
                    } finally {
                        refreshing = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().weight(1f)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + LocalFloatingInset.current),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "header") {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(16.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AsyncImage(
                                model = podcast.artworkUrl600,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(92.dp)
                                    .clip(RoundedCornerShape(20.dp))
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    podcast.collectionName ?: "Podcast",
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    podcast.artistName ?: podcast.primaryGenreName ?: "Podcast",
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val unplayed = Store.unplayedCount(podcast.collectionId)
                                if (dedupedEpisodes.isNotEmpty()) {
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        "${dedupedEpisodes.size} episodes \u2022 $unplayed unplayed",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (subbed) {
                                OutlinedButton(
                                    onClick = { Store.toggleSub(podcast) },
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.BookmarkAdded, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Subscribed", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            } else {
                                Button(
                                    onClick = { Store.toggleSub(podcast) },
                                    shape = RoundedCornerShape(16.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Violet),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Subscribe", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }

                            if (dedupedEpisodes.isNotEmpty()) {
                                Button(
                                    onClick = { pvm.play(dedupedEpisodes.first()) },
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Play latest", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        if (subbed && Store.autoDownloadEnabled) {
                            Spacer(Modifier.height(10.dp))
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Auto-download new episodes",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Switch(
                                    checked = autoDlEnabled,
                                    onCheckedChange = {
                                        Store.toggleChannelAutoDownload(podcast.collectionId, it)
                                    }
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = episodeFilter == 0,
                                onClick = {
                                    episodeFilter = 0
                                    visibleCount = 25
                                },
                                label = { Text("All") }
                            )
                            FilterChip(
                                selected = episodeFilter == 1,
                                onClick = {
                                    episodeFilter = 1
                                    visibleCount = 25
                                },
                                label = { Text("Unplayed") }
                            )
                            FilterChip(
                                selected = episodeFilter == 2,
                                onClick = {
                                    episodeFilter = 2
                                    visibleCount = 25
                                },
                                label = { Text("Downloaded") }
                            )
                        }
                    }
                }

                if (loading && pagedEpisodes.isEmpty()) {
                    item(key = "loading") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (error != null && pagedEpisodes.isEmpty()) {
                    item(key = "error") {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(error ?: "Couldn't load episodes.", fontSize = 14.sp)
                            Spacer(Modifier.height(10.dp))
                            Button(onClick = {
                                loading = true
                                error = null
                                scope.launch { reload() }
                            }) {
                                Text("Retry")
                            }
                        }
                    }
                } else if (pagedEpisodes.isEmpty()) {
                    item(key = "empty") {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "No matching episodes found.",
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                            )
                        }
                    }
                } else {
                    items(pagedEpisodes, key = { it.audioUrl }) { ep ->
                        EpisodeCard(ep, pvm, fallbackImage = podcast.artworkUrl600)
                    }

                    item(key = "load_more") {
                        Box(
                            Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val remaining = filteredEpisodes.size - visibleCount
                            if (remaining > 0) {
                                OutlinedButton(
                                    onClick = { visibleCount += 25 },
                                    shape = RoundedCornerShape(16.dp)
                                ) {
                                    Text("Load more episodes ($remaining remaining)")
                                }
                            } else {
                                Text(
                                    "All ${filteredEpisodes.size} episodes shown",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showOverridesDialog) {
        val currentOv = Store.getShowOverride(podcast.collectionId)
        var speedVal by remember(currentOv) { mutableStateOf(if (currentOv.speed > 0f) currentOv.speed else Store.globalSpeed) }
        var customSpeed by remember(currentOv) { mutableStateOf(currentOv.speed > 0f) }
        var skipIntro by remember(currentOv) { mutableIntStateOf(if (currentOv.skipIntroSeconds >= 0) currentOv.skipIntroSeconds else 0) }
        var customIntro by remember(currentOv) { mutableStateOf(currentOv.skipIntroSeconds >= 0) }
        var skipOutro by remember(currentOv) { mutableIntStateOf(if (currentOv.skipOutroSeconds >= 0) currentOv.skipOutroSeconds else 0) }
        var customOutro by remember(currentOv) { mutableStateOf(currentOv.skipOutroSeconds >= 0) }

        AlertDialog(
            onDismissRequest = { showOverridesDialog = false },
            shape = RoundedCornerShape(28.dp),
            title = { Text("Show settings") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Custom speed", fontSize = 14.sp)
                        Switch(checked = customSpeed, onCheckedChange = { customSpeed = it })
                    }
                    if (customSpeed) {
                        Text("${String.format(Locale.US, "%.2f", speedVal)}x", fontSize = 13.sp)
                        Slider(
                            value = speedVal,
                            onValueChange = { speedVal = (Math.round(it * 20f) / 20f).coerceIn(0.5f, 2.5f) },
                            valueRange = 0.5f..2.5f
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Custom skip intro", fontSize = 14.sp)
                        Switch(checked = customIntro, onCheckedChange = { customIntro = it })
                    }
                    if (customIntro) {
                        Text("${skipIntro}s", fontSize = 13.sp)
                        Slider(
                            value = skipIntro.toFloat(),
                            onValueChange = { skipIntro = it.toInt() },
                            valueRange = 0f..180f
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Custom skip outro", fontSize = 14.sp)
                        Switch(checked = customOutro, onCheckedChange = { customOutro = it })
                    }
                    if (customOutro) {
                        Text("${skipOutro}s", fontSize = 13.sp)
                        Slider(
                            value = skipOutro.toFloat(),
                            onValueChange = { skipOutro = it.toInt() },
                            valueRange = 0f..180f
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        Store.setShowOverride(podcast.collectionId, ShowOverride())
                        showOverridesDialog = false
                    }
                ) {
                    Text("Reset")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        Store.setShowOverride(
                            podcast.collectionId,
                            ShowOverride(
                                speed = if (customSpeed) speedVal else 0f,
                                skipIntroSeconds = if (customIntro) skipIntro else -1,
                                skipOutroSeconds = if (customOutro) skipOutro else -1
                            )
                        )
                        showOverridesDialog = false
                    }
                ) {
                    Text("Save")
                }
            }
        )
    }
}