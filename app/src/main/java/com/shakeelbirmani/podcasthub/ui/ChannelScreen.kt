package com.shakeelbirmani.podcasthub.ui

import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.LocalContentColor
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.shakeelbirmani.podcasthub.data.Episode
import com.shakeelbirmani.podcasthub.data.Podcast
import com.shakeelbirmani.podcasthub.data.Rss
import com.shakeelbirmani.podcasthub.data.Store
import com.shakeelbirmani.podcasthub.data.ChannelInfo
import com.shakeelbirmani.podcasthub.player.PlayerViewModel
import com.shakeelbirmani.podcasthub.ui.theme.Violet

// ---------------------------------------------------------------------------
// Channel page. AppRoot.kt calls ChannelScreen(...) instead of the old DetailScreen.
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChannelScreen(p: Podcast, pvm: PlayerViewModel, onBack: () -> Unit) {
    val id = p.collectionId
    var episodes by remember(id) { mutableStateOf(emptyList<com.shakeelbirmani.podcasthub.data.Episode>()) }
    var loading by remember(id) { mutableStateOf(true) }
    var failed by remember(id) { mutableStateOf(false) }
    var refreshing by remember(id) { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var description by remember(id) { mutableStateOf(ChannelInfo.description(context, id).orEmpty()) }
    var reloadKey by remember(id) { mutableIntStateOf(0) }

    var newestFirst by rememberSaveable(id) { mutableStateOf(true) }
    var unplayedOnly by rememberSaveable(id) { mutableStateOf(false) }
    var searching by rememberSaveable(id) { mutableStateOf(false) }
    var query by rememberSaveable(id) { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    // How many episodes are on screen; grows by 25 with "Load more"
    var shown by rememberSaveable(id) { mutableStateOf(25) }

    // Downloads only on the first visit or when you pull to refresh
    LaunchedEffect(id, reloadKey) {
        // Saved episodes are read in the background so the page opens without a stutter
        if (episodes.isEmpty()) episodes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Store.cachedEpisodes(id).orEmpty() }
        if (reloadKey == 0 && episodes.isNotEmpty() && ChannelInfo.description(context, id) != null) {
            loading = false
            return@LaunchedEffect
        }
        val feed = p.feedUrl
        if (feed.isNullOrBlank()) {
            loading = false
            failed = episodes.isEmpty()
            return@LaunchedEffect
        }
        if (episodes.isEmpty()) loading = true
        refreshing = true
        val parsed = Rss.loadFull(feed, p.collectionName.orEmpty(), p.artworkUrl600, id)
        if (parsed.failed) {
            if (episodes.isEmpty()) failed = true
        } else {
            val list = Store.withOldIfPartial(id, parsed)
            if (list.isNotEmpty()) {
                episodes = list
                Store.cacheEpisodes(id, list)
            }
            if (parsed.description.isNotBlank()) description = parsed.description
            ChannelInfo.saveDescription(context, id, description)
            failed = false
        }
        loading = false
        refreshing = false
    }

    // Picks up what a background check saved
    LaunchedEffect(id, Store.feedVersion) {
        val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Store.cachedEpisodes(id) }
        if (!saved.isNullOrEmpty()) episodes = saved
    }

    // Opening the channel clears its "New" bubble
    LaunchedEffect(id, episodes) {
        ChannelInfo.markSeen(context, id, episodes.maxOfOrNull { it.publishedAtMs } ?: 0L)
    }

    val visible by remember(episodes, newestFirst, unplayedOnly, query) {
        derivedStateOf {
            var list = if (newestFirst) episodes.sortedByDescending { it.publishedAtMs }
            else episodes.sortedBy { it.publishedAtMs }
            if (unplayedOnly) list = list.filter { !Store.isPlayed(it) }
            val q = query.trim()
            if (q.isNotEmpty()) list = list.filter {
                it.title.contains(q, ignoreCase = true) || it.description.contains(q, ignoreCase = true)
            }
            list
        }
    }
    val totalRuntime by remember(episodes) {
        derivedStateOf { formatTotal(episodes.sumOf { durationToMs(it.duration) }) }
    }
    val unplayedCount by remember(episodes) {
        derivedStateOf { episodes.count { !Store.isPlayed(it) } }
    }

    val isSub = Store.subs.any { it.collectionId == id }
    val autoDl = Store.autoDownloadChannels[id] == true

    val listState = rememberLazyListState()
    val showBar by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 420 }
    }
    val barAlpha by animateFloatAsState(if (showBar) 1f else 0f, tween(180), label = "barAlpha")

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { reloadKey++ },
            modifier = Modifier.fillMaxSize()
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = LocalFloatingInset.current)
            ) {
                item(key = "hero") {
                    ChannelHero(
                        podcast = p,
                        description = description,
                        episodeCount = episodes.size,
                        unplayed = unplayedCount,
                        totalRuntime = totalRuntime,
                        isSub = isSub,
                        onToggleSub = { Store.toggleSub(p) },
                        autoDl = autoDl,
                        onAutoDl = { Store.toggleChannelAutoDownload(id, it) },
                        canPlay = episodes.isNotEmpty(),
                        onPlayLatest = {
                            val newest = episodes.sortedByDescending { it.publishedAtMs }
                            (newest.firstOrNull { !Store.isPlayed(it) } ?: newest.firstOrNull())
                                ?.let { pvm.play(it) }
                        }
                    )
                }

                stickyHeader(key = "filters") {
                    FilterBar(
                        newestFirst = newestFirst,
                        onToggleSort = { newestFirst = !newestFirst; shown = 25 },
                        unplayedOnly = unplayedOnly,
                        onToggleUnplayed = { unplayedOnly = !unplayedOnly; shown = 25 },
                        searching = searching,
                        onToggleSearch = {
                            searching = !searching
                            if (!searching) query = ""
                            shown = 25
                        },
                        query = query,
                        onQuery = { query = it; shown = 25 }
                    )
                }

                when {
                    loading && episodes.isEmpty() -> items(6) { SkeletonRow() }
                    failed && episodes.isEmpty() -> item(key = "error") {
                        MessageState(
                            icon = { Icon(Icons.Rounded.CloudOff, null, Modifier.size(40.dp)) },
                            title = "Couldn't load this channel",
                            body = "Check your connection and try again.",
                            actionLabel = "Retry",
                            onAction = { failed = false; reloadKey++ }
                        )
                    }
                    visible.isEmpty() -> item(key = "empty") {
                        MessageState(
                            icon = { Icon(Icons.Rounded.Search, null, Modifier.size(40.dp)) },
                            title = "No episodes found",
                            body = if (unplayedOnly || query.isNotBlank()) "Try clearing the filters." else "This feed has no episodes yet.",
                            actionLabel = if (unplayedOnly || query.isNotBlank()) "Clear filters" else null,
                            onAction = { unplayedOnly = false; query = ""; searching = false; shown = 25 }
                        )
                    }
                    else -> {
                        items(visible.take(shown), key = { it.audioUrl }) { ep ->
                            val current = pvm.current?.audioUrl == ep.audioUrl
                            EpisodeRow(
                                ep = ep,
                                fallbackArt = p.artworkUrl600,
                                isCurrent = current,
                                isPlaying = current && pvm.isPlaying,
                                onPlay = { if (current) pvm.toggle() else pvm.play(ep) },
                                onQueue = {
                                    pvm.addToQueue(ep)
                                    Store.toast("Added to queue")
                                }
                            )
                        }
                        if (visible.size > shown) item(key = "loadMore") {
                            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                GradientButton(onClick = { shown += 25 }, look = ButtonLook.Outlined) { Text("Load ${minOf(25, visible.size - shown)} more") }
                            }
                        }
                    }
                }
            }
        }

        // Floating top bar: transparent over the hero, solid once scrolled
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background.copy(alpha = barAlpha))
                .statusBarsPadding()
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = MaterialTheme.colorScheme.background.copy(alpha = 0.55f * (1f - barAlpha))
                )
            ) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back") }
            Text(
                p.collectionName.orEmpty(),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
                    .alpha(barAlpha),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = MaterialTheme.colorScheme.background.copy(alpha = 0.55f * (1f - barAlpha))
                    )
                ) { Icon(Icons.Rounded.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Refresh") },
                        onClick = { menuOpen = false; reloadKey++ }
                    )
                    DropdownMenuItem(
                        text = { Text("Mark all as played") },
                        onClick = { menuOpen = false; Store.markAllEpisodesPlayed(id, episodes) }
                    )
                    DropdownMenuItem(
                        text = { Text("Mark all as unplayed") },
                        onClick = { menuOpen = false; Store.clearAllEpisodesPlayed(id, episodes) }
                    )
                    DropdownMenuItem(
                        text = { Text("Download latest 3") },
                        onClick = { menuOpen = false; Store.downloadLatestEpisodes(episodes, 3) }
                    )
                    DropdownMenuItem(
                        text = { Text("Download latest 5") },
                        onClick = { menuOpen = false; Store.downloadLatestEpisodes(episodes, 5) }
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Hero header
// ---------------------------------------------------------------------------

@Composable
private fun ChannelHero(
    podcast: Podcast,
    description: String,
    episodeCount: Int,
    unplayed: Int,
    totalRuntime: String,
    isSub: Boolean,
    onToggleSub: () -> Unit,
    autoDl: Boolean,
    onAutoDl: (Boolean) -> Unit,
    canPlay: Boolean,
    onPlayLatest: () -> Unit
) {
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val bg = MaterialTheme.colorScheme.background

    Box(Modifier.fillMaxWidth()) {
        // Blurred artwork backdrop (blur needs Android 12+, older phones just see a dimmed cover)
        AsyncImage(
            model = podcast.artworkUrl600,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .matchParentSize()
                .blur(40.dp)
                .alpha(0.45f)
        )
        Box(
            Modifier
                .matchParentSize()
                .background(Brush.verticalGradient(listOf(Color.Transparent, bg.copy(alpha = 0.85f), bg)))
        )

        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = topInset + 64.dp, start = 16.dp, end = 16.dp, bottom = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AsyncImage(
                model = podcast.artworkUrl600,
                contentDescription = podcast.collectionName,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(156.dp)
                    .shadow(20.dp, RoundedCornerShape(26.dp), ambientColor = Violet, spotColor = Violet)
                    .clip(RoundedCornerShape(26.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            )
            Spacer(Modifier.height(16.dp))
            Text(
                podcast.collectionName.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            if (!podcast.artistName.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    podcast.artistName.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!podcast.primaryGenreName.isNullOrBlank()) {
                    Pill(podcast.primaryGenreName.orEmpty())
                }
                if (episodeCount > 0) {
                    Pill("$episodeCount episodes")
                    if (unplayed > 0) Pill("$unplayed unplayed", highlight = true)
                }
            }
            if (totalRuntime.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Pill("$totalRuntime total", icon = Icons.Rounded.Schedule)
            }

            Spacer(Modifier.height(18.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isSub) {
                    GradientButton(onClick = onToggleSub, look = ButtonLook.Tinted) {
                        Icon(Icons.Rounded.Check, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Following")
                    }
                } else {
                    GradientButton(onClick = onToggleSub, look = ButtonLook.Outlined) {
                        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Follow")
                    }
                }
                GradientButton(onClick = onPlayLatest, look = ButtonLook.Filled, enabled = canPlay) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Play latest")
                }
            }

            if (isSub) {
                Spacer(Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Auto-download new episodes", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (Store.autoDownloadEnabled) "Keeps the newest ${Store.autoDownloadCount} unplayed episodes"
                                else "Turn on auto-download in Settings first",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = autoDl, onCheckedChange = onAutoDl)
                    }
                }
            }

            if (description.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                ExpandableText(description, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Pill(text: String, highlight: Boolean = false, icon: ImageVector? = null) {
    val tint = if (highlight) Violet else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(50),
        color = if (highlight) Violet.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(text, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
        }
    }
}

@Composable
private fun ExpandableText(text: String, modifier: Modifier = Modifier) {
    var expanded by remember(text) { mutableStateOf(false) }
    var overflows by remember(text) { mutableStateOf(false) }
    Column(modifier.animateContentSize()) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (expanded) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) overflows = it.hasVisualOverflow }
        )
        if (overflows || expanded) {
            TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                Text(if (expanded) "Show less" else "Read more", color = Violet)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Sticky filter bar
// ---------------------------------------------------------------------------

@Composable
private fun FilterBar(
    newestFirst: Boolean,
    onToggleSort: () -> Unit,
    unplayedOnly: Boolean,
    onToggleUnplayed: () -> Unit,
    searching: Boolean,
    onToggleSearch: () -> Unit,
    query: String,
    onQuery: (String) -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    GradientButton(
                        onClick = onToggleUnplayed,
                        look = if (unplayedOnly) ButtonLook.Filled else ButtonLook.Outlined
                    ) {
                        if (unplayedOnly) {
                            Icon(Icons.Rounded.Check, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                        }
                        Text("Unplayed")
                    }
                    GradientButton(onClick = onToggleSort, look = ButtonLook.Outlined) {
                        Icon(Icons.Rounded.SwapVert, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (newestFirst) "Newest first" else "Oldest first")
                    }
                }
                CircleAction(onClick = onToggleSearch, active = searching) {
                    Icon(
                        if (searching) Icons.Rounded.Close else Icons.Rounded.Search,
                        contentDescription = if (searching) "Close search" else "Search episodes"
                    )
                }
            }
            if (searching) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQuery,
                    singleLine = true,
                    placeholder = { Text("Search this channel") },
                    shape = RoundedCornerShape(28.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 4.dp)
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Episode row
// ---------------------------------------------------------------------------

@Composable
private fun EpisodeRow(
    ep: Episode,
    fallbackArt: String?,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onQueue: () -> Unit
) {
    val played = Store.isPlayed(ep)
    var expanded by remember(ep.audioUrl) { mutableStateOf(false) }

    // Saved position is read off the main composition path (getPos can touch disk)
    var posMs by remember(ep.audioUrl) { mutableLongStateOf(0L) }
    LaunchedEffect(ep.audioUrl, isCurrent, played) { posMs = Store.getPos(ep.audioUrl) }
    // Same lookup as the other episode cards: feed, saved file, then the audio server
    val info = rememberMeta(ep)
    val durMs = info.duration
    val fraction = if (durMs > 0L && !played) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f
    val started = fraction in 0.01f..0.99f
    val leftMin = if (started) ((durMs - posMs) / 60000L).coerceAtLeast(1L) else 0L

    val meta = ep.date

    Surface(
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, if (isCurrent) Violet else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)),
        color = if (isCurrent) Violet.copy(alpha = 0.10f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                    AsyncImage(
                        model = ep.image ?: fallbackArt,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .alpha(if (played) 0.55f else 1f)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        ep.title.ifBlank { "Untitled episode" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (played) FontWeight.Normal else FontWeight.SemiBold,
                        color = when {
                            isCurrent -> Violet
                            played -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (meta.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            meta,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Pill(timeText(info), icon = Icons.Rounded.Schedule)
                        Pill(sizeText(info), icon = Icons.Rounded.SdStorage)
                        if (ep.chapters.isNotEmpty()) Pill("${ep.chapters.size} chapters")
                    }
                }
            }

            if (ep.description.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    ep.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expanded) 30 else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { expanded = !expanded }
                        .animateContentSize()
                )
            }

            if (started) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        color = Violet,
                        modifier = Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(CircleShape)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "$leftMin min left",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                GradientButton(
                    onClick = onPlay,
                    look = if (isCurrent) ButtonLook.Filled else ButtonLook.Tinted
                ) {
                    Icon(
                        if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(if (isPlaying) "Pause" else if (started) "Resume" else "Play")
                }
                Spacer(Modifier.weight(1f))
                CircleAction(onClick = onQueue) {
                    Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, contentDescription = "Add to queue")
                }
                CircleAction(onClick = { Store.setPlayed(ep, !played) }, active = played) {
                    Icon(
                        Icons.Rounded.TaskAlt,
                        contentDescription = if (played) "Mark as unplayed" else "Mark as played",
                        tint = LocalContentColor.current
                    )
                }
                DownloadButton(ep)
            }
        }
    }
}

@Composable
private fun DownloadButton(ep: Episode) {
    val url = ep.audioUrl
    val prog = Store.progress[url]
    val downloaded = Store.isDownloaded(ep)
    val error = Store.downloadErrors[url]

    Box(
        Modifier.padding(4.dp).size(40.dp).circleLook(active = prog == null && downloaded),
        contentAlignment = Alignment.Center
    ) {
        when {
            prog != null -> IconButton(onClick = { Store.requestRemove(ep) }) {
                Box(contentAlignment = Alignment.Center) {
                    // -1 means "starting": show the spinning indicator until real progress arrives
                    val f = if (prog > 1f) prog / 100f else prog
                    if (f < 0f) {
                        CircularProgressIndicator(Modifier.size(26.dp), color = MaterialTheme.colorScheme.primary, strokeWidth = 2.5.dp)
                    } else {
                        CircularProgressIndicator(
                            progress = { f.coerceIn(0f, 1f) },
                            modifier = Modifier.size(26.dp),
                            color = MaterialTheme.colorScheme.primary,
                            strokeWidth = 2.5.dp
                        )
                    }
                    Icon(Icons.Rounded.Close, contentDescription = "Cancel download", modifier = Modifier.size(12.dp))
                }
            }
            downloaded -> {
                IconButton(onClick = { Store.requestRemove(ep) }) {
                    Icon(Icons.Rounded.DownloadDone, contentDescription = "Downloaded", tint = Color.White)
                }
            }
            error != null -> IconButton(onClick = { Store.download(ep) }) {
                Icon(
                    Icons.Rounded.ErrorOutline,
                    contentDescription = "Download failed, tap to retry",
                    tint = MaterialTheme.colorScheme.error
                )
            }
            else -> IconButton(onClick = { Store.download(ep) }) {
                Icon(Icons.Rounded.Download, contentDescription = "Download")
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Loading / empty / error states
// ---------------------------------------------------------------------------

@Composable
private fun Modifier.shimmer(): Modifier {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val a by transition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.2f,
        animationSpec = infiniteRepeatable(tween(850), RepeatMode.Reverse),
        label = "shimmerAlpha"
    )
    return this.background(MaterialTheme.colorScheme.onSurface.copy(alpha = a), RoundedCornerShape(10.dp))
}

@Composable
private fun SkeletonRow() {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(60.dp).shimmer())
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth(0.85f).height(14.dp).shimmer())
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(0.5f).height(11.dp).shimmer())
        }
    }
}

@Composable
private fun MessageState(
    icon: @Composable () -> Unit,
    title: String,
    body: String,
    actionLabel: String?,
    onAction: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.alpha(0.6f)) { icon() }
        Spacer(Modifier.height(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        if (actionLabel != null) {
            Spacer(Modifier.height(16.dp))
            GradientButton(onClick = onAction, look = ButtonLook.Filled) {
                Text(actionLabel)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

// Understands "42 min", "1h 5m", "45:12" and "01:02:03"
private fun durationToMs(raw: String): Long {
    val t = raw.trim().lowercase()
    if (t.isEmpty()) return 0L
    if (':' in t) {
        val parts = t.split(":").mapNotNull { it.trim().toLongOrNull() }
        return when (parts.size) {
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]) * 1000L
            2 -> (parts[0] * 60 + parts[1]) * 1000L
            else -> 0L
        }
    }
    val h = Regex("(\\d+)\\s*h").find(t)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    val m = Regex("(\\d+)\\s*m").find(t)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
    return (h * 3600 + m * 60) * 1000L
}

private fun formatTotal(ms: Long): String {
    if (ms <= 0L) return ""
    val totalMin = ms / 60000L
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) "${h}h ${m}m" else "$m min"
}

private fun formatSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) "${mb.toInt()} MB" else "${(bytes / 1024).coerceAtLeast(1)} KB"
}