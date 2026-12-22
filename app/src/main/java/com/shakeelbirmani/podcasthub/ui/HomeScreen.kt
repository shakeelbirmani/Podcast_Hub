package com.shakeelbirmani.podcasthub.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.shakeelbirmani.podcasthub.data.*
import com.shakeelbirmani.podcasthub.player.PlayerViewModel
import com.shakeelbirmani.podcasthub.ui.theme.MainGradient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    pvm: PlayerViewModel,
    backEnabled: Boolean,
    vm: HomeViewModel = viewModel(),
    gridState: LazyGridState = rememberLazyGridState(),
    onPodcastClick: (Podcast) -> Unit
) {
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    var showRss by remember { mutableStateOf(false) }
    var countryMenu by remember { mutableStateOf(false) }
    var tuneMenu by remember { mutableStateOf(false) }
    val searchMode = focused || vm.query.isNotEmpty()
    fun exitSearch() {
        vm.onQuery("")
        focus.clearFocus()
    }
    BackHandler(enabled = searchMode && backEnabled) { exitSearch() }

    val continuing = remember(vm.showContinue, Store.history.size, Store.playedUrls.size, pvm.current?.audioUrl) {
        if (vm.showContinue) Store.inProgressEpisodes().take(8).map { it.first } else emptyList()
    }
    val cutoff = System.currentTimeMillis() - 14 * 24 * 60 * 60 * 1000L
    // Reading feedVersion makes this update after a refresh
    val feedVersion = Store.feedVersion
    val newOnes = remember(vm.showNew, feedVersion, Store.subs.size, Store.playedUrls.size) {
        if (!vm.showNew) emptyList() else
            Store.subs.flatMap { Store.memCached(it.collectionId).orEmpty().take(3) }
                .filter { it.publishedAtMs > cutoff && !Store.isPlayed(it) }
                .distinctBy { it.audioUrl }
                .sortedByDescending { it.publishedAtMs }
                .take(10)
    }
    val shows = if (searchMode) vm.results else vm.chart

    // Cards that already played their entrance don't replay it when scrolled back into view
    val seen = remember(searchMode, vm.genre, vm.country, if (searchMode) vm.results else null) { HashSet<Long>() }

    val updatedText = remember(vm.lastUpdated, vm.refreshing) {
        if (vm.lastUpdated == 0L) "" else {
            val minutes = (System.currentTimeMillis() - vm.lastUpdated) / 60_000L
            when {
                minutes < 1 -> "Updated just now"
                minutes < 60 -> "Updated $minutes min ago"
                else -> "Updated ${minutes / 60} h ago"
            }
        }
    }

    val headerCorner by animateDpAsState(
        if (searchMode) 20.dp else 32.dp,
        spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow),
        label = "headerCorner"
    )
    val fieldColor by animateColorAsState(
        if (searchMode) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
        tween(250),
        label = "fieldColor"
    )
    val fieldElevation by animateDpAsState(if (searchMode) 10.dp else 0.dp, tween(250), label = "fieldElevation")

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Column(
            Modifier.fillMaxWidth()
                .animateContentSize(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow))
                .clip(RoundedCornerShape(bottomStart = headerCorner, bottomEnd = headerCorner))
                .background(MainGradient).statusBarsPadding().padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            AnimatedVisibility(
                visible = !searchMode,
                enter = fadeIn(tween(260)) + expandVertically(spring(stiffness = Spring.StiffnessMediumLow)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(220))
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Discover", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold)
                            if (updatedText.isNotEmpty()) {
                                Text(updatedText, color = Color.White.copy(alpha = 0.75f), fontSize = 12.sp)
                            }
                        }
                        Box {
                            IconButton(onClick = { tuneMenu = true }) {
                                Icon(Icons.Rounded.Tune, "Customize Discover", tint = Color.White)
                            }
                            DropdownMenu(expanded = tuneMenu, onDismissRequest = { tuneMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Continue listening") },
                                    leadingIcon = { Checkbox(checked = vm.showContinue, onCheckedChange = null) },
                                    onClick = { vm.updateShowContinue(!vm.showContinue) }
                                )
                                DropdownMenuItem(
                                    text = { Text("New from your subscriptions") },
                                    leadingIcon = { Checkbox(checked = vm.showNew, onCheckedChange = null) },
                                    onClick = { vm.updateShowNew(!vm.showNew) }
                                )
                            }
                        }
                        IconButton(onClick = { showRss = true }) {
                            Icon(Icons.Rounded.RssFeed, "Add RSS feed", tint = Color.White)
                        }
                        RefreshButton(loading = vm.refreshing || vm.chartLoading, onClick = { vm.refresh() })
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            TextField(
                value = vm.query,
                onValueChange = { vm.onQuery(it) },
                placeholder = { Text("Search shows or hosts") },
                leadingIcon = {
                    AnimatedContent(
                        targetState = searchMode,
                        transitionSpec = {
                            (fadeIn(tween(200)) + scaleIn(initialScale = 0.6f)) togetherWith
                                    (fadeOut(tween(120)) + scaleOut(targetScale = 0.6f))
                        },
                        label = "searchLeadingIcon"
                    ) { inSearch ->
                        if (inSearch) IconButton(onClick = { exitSearch() }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Close search")
                        } else Icon(Icons.Rounded.Search, null)
                    }
                },
                trailingIcon = {
                    AnimatedVisibility(
                        visible = vm.query.isNotEmpty(),
                        enter = fadeIn() + scaleIn(initialScale = 0.6f),
                        exit = fadeOut() + scaleOut(targetScale = 0.6f)
                    ) {
                        IconButton(onClick = { vm.onQuery("") }) { Icon(Icons.Rounded.Close, "Clear") }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = fieldColor,
                    unfocusedContainerColor = fieldColor
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    vm.remember(vm.query)
                    vm.onQuery(vm.query, now = true)
                    focus.clearFocus()
                }),
                modifier = Modifier.fillMaxWidth()
                    .shadow(fieldElevation, RoundedCornerShape(28.dp))
                    .onFocusChanged { focused = it.isFocused }
            )
        }

        PullToRefreshBox(
            isRefreshing = vm.refreshing && !searchMode,
            onRefresh = { if (searchMode) vm.onQuery(vm.query, now = true) else vm.refresh() },
            modifier = Modifier.weight(1f).fillMaxWidth()
        ) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                state = if (searchMode) rememberLazyGridState() else gridState,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp + LocalFloatingInset.current),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                fun wide(key: Any? = null, content: @Composable () -> Unit) =
                    item(key = key, span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.animateItem()) { content() }
                    }

                if (searchMode) {
                    if (vm.query.isEmpty()) vm.recents.forEach { term ->
                        wide("recent_$term") {
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    vm.onQuery(term, now = true)
                                    focus.clearFocus()
                                },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Rounded.History, null)
                                Text(term, Modifier.weight(1f).padding(start = 12.dp))
                                IconButton(onClick = { vm.forget(term) }) { Icon(Icons.Rounded.Close, "Remove search") }
                            }
                        }
                    }
                    if (vm.searching && shows.isEmpty()) items(6) { SkeletonCard() }
                    vm.searchError?.let { msg -> wide("search_error") { Retry(msg) { vm.onQuery(vm.query, now = true) } } }
                    if (vm.query.trim().length >= 2 && !vm.searching && vm.searchError == null && shows.isEmpty()) {
                        wide("no_results") {
                            Column(
                                Modifier.fillMaxWidth().padding(vertical = 40.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Icon(Icons.Rounded.SearchOff, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                                Spacer(Modifier.height(8.dp))
                                Text("No shows matched your search.", textAlign = TextAlign.Center)
                            }
                        }
                    }
                } else {
                    if (continuing.isNotEmpty()) wide("continue") {
                        EpisodeRow(
                            "Continue listening", continuing,
                            onHide = {
                                vm.updateShowContinue(false)
                                Store.toast("Hidden. Turn it back on with the tune button.")
                            }
                        ) { pvm.play(it) }
                    }
                    if (newOnes.isNotEmpty()) wide("new") {
                        EpisodeRow(
                            "New from your subscriptions", newOnes,
                            onHide = {
                                vm.updateShowNew(false)
                                Store.toast("Hidden. Turn it back on with the tune button.")
                            }
                        ) { pvm.play(it) }
                    }
                    wide("charts") {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Top charts", fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                Box {
                                    TextButton(onClick = { countryMenu = true }) {
                                        Text(countries.firstOrNull { it.first == vm.country }?.second ?: vm.country)
                                        Icon(Icons.Rounded.ArrowDropDown, "Choose country")
                                    }
                                    DropdownMenu(expanded = countryMenu, onDismissRequest = { countryMenu = false }) {
                                        countries.forEach { (code, name) ->
                                            DropdownMenuItem(text = { Text(name) }, onClick = {
                                                countryMenu = false
                                                vm.chooseCountry(code)
                                            })
                                        }
                                    }
                                }
                            }
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(categories) { (name, id) ->
                                    FilterChip(selected = vm.genre == id, onClick = { vm.chooseGenre(id) }, label = { Text(name) })
                                }
                            }
                        }
                    }
                    vm.chartError?.let { msg -> wide("chart_error") { Retry(msg) { vm.loadChart() } } }
                    if (vm.chartLoading && shows.isEmpty()) items(6) { SkeletonCard() }
                }

                itemsIndexed(shows, key = { _, p -> p.collectionId }) { index, p ->
                    Box(Modifier.animateItem()) {
                        Appear(p.collectionId, index, seen) {
                            ShowCard(p) {
                                if (searchMode) vm.remember(vm.query)
                                focus.clearFocus()
                                onPodcastClick(p)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showRss) RssDialog(onDismiss = { showRss = false }, onOpen = onPodcastClick)
}

// The refresh icon spins while loading
@Composable
private fun RefreshButton(loading: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        if (loading) {
            val spin = rememberInfiniteTransition(label = "refreshSpin")
            val angle by spin.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
                label = "refreshAngle"
            )
            Icon(Icons.Rounded.Refresh, "Refreshing", tint = Color.White, modifier = Modifier.rotate(angle))
        } else {
            Icon(Icons.Rounded.Refresh, "Refresh Discover", tint = Color.White)
        }
    }
}

// Cards fade and slide in one after another, only the first time they appear
@Composable
private fun Appear(id: Long, index: Int, seen: MutableSet<Long>, content: @Composable () -> Unit) {
    val progress = remember { Animatable(if (id in seen) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (progress.value < 1f) {
            delay(minOf(index, 8) * 45L)
            progress.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessLow))
        }
        seen.add(id)
    }
    Box(
        Modifier.graphicsLayer {
            val p = progress.value
            alpha = p.coerceIn(0f, 1f)
            translationY = (1f - p) * 48.dp.toPx()
            val s = 0.92f + 0.08f * p
            scaleX = s
            scaleY = s
        }
    ) { content() }
}

@Composable
private fun SkeletonCard() {
    val transition = rememberInfiniteTransition(label = "skeleton")
    val alpha by transition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.22f,
        animationSpec = infiniteRepeatable(tween(850), RepeatMode.Reverse),
        label = "skeletonAlpha"
    )
    Box(
        Modifier.fillMaxWidth().aspectRatio(0.75f)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
    )
}

@Composable
private fun Retry(message: String, onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(message, Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
        TextButton(onClick = onRetry) { Text("Retry") }
    }
}

@Composable
private fun EpisodeRow(title: String, episodes: List<Episode>, onHide: () -> Unit, onPlay: (Episode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = onHide, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Rounded.Close, "Hide $title",
                    Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(episodes, key = { it.audioUrl }) { e ->
                Column(Modifier.width(132.dp).clickable { onPlay(e) }) {
                    AsyncImage(e.image, null, Modifier.size(132.dp).clip(RoundedCornerShape(16.dp)), contentScale = ContentScale.Crop)
                    Text(e.title, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(episodeInfo(e), fontSize = 11.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
                }
            }
        }
    }
}

@Composable
private fun ShowCard(p: Podcast, onClick: () -> Unit) {
    val subbed = Store.isSub(p)
    Card(onClick = onClick, shape = RoundedCornerShape(20.dp)) {
        Box {
            AsyncImage(p.artworkUrl600, null, Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Crop)
            FilledIconButton(onClick = { Store.toggleSub(p) }, modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)) {
                Icon(if (subbed) Icons.Rounded.Check else Icons.Rounded.Add, if (subbed) "Unsubscribe" else "Subscribe")
            }
        }
        Column(Modifier.padding(12.dp)) {
            Text(p.collectionName.orEmpty(), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(p.artistName.orEmpty(), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RssDialog(onDismiss: () -> Unit, onOpen: (Podcast) -> Unit) {
    var input by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    // Leaving the dialog cancels this scope, so Cancel always works
    val scope = rememberCoroutineScope()
    fun key(u: String?) = u.orEmpty().substringAfter("://").trimEnd('/').lowercase()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add RSS feed") },
        text = {
            OutlinedTextField(input, { input = it }, placeholder = { Text("example.com/feed.xml") }, singleLine = true)
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        confirmButton = {
            TextButton(enabled = !loading && input.isNotBlank(), onClick = {
                val url = input.trim().let { if ("://" in it) it else "https://$it" }
                val existing = Store.subs.firstOrNull { key(it.feedUrl) == key(url) }
                if (existing != null) {
                    onDismiss()
                    onOpen(existing)
                } else scope.launch {
                    loading = true
                    val feed = Rss.loadFull(url)
                    loading = false
                    if (feed.episodes.isEmpty() && feed.title.isBlank()) {
                        Store.toast("Couldn't load that feed")
                    } else {
                        val pod = Rss.makeCustomPodcast(url, feed)
                        Store.cacheEpisodes(pod.collectionId, feed.episodes)
                        onDismiss()
                        onOpen(pod)
                    }
                }
            }) { Text(if (loading) "Loading\u2026" else "Open") }
        }
    )
}