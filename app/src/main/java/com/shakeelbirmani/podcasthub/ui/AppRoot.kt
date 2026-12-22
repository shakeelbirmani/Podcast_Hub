package com.shakeelbirmani.podcasthub.ui

import com.shakeelbirmani.podcasthub.MainActivity
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.height
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.expandHorizontally
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shakeelbirmani.podcasthub.data.Episode
import com.shakeelbirmani.podcasthub.data.Podcast
import com.shakeelbirmani.podcasthub.data.Store
import com.shakeelbirmani.podcasthub.player.PlayerViewModel
import com.shakeelbirmani.podcasthub.ui.theme.MainGradient
import com.shakeelbirmani.podcasthub.ui.theme.Violet

private data class Screen(val tab: Int, val podcast: Podcast?)

@Composable
fun AppRoot() {
    val pvm: PlayerViewModel = viewModel()
    var tab by androidx.compose.runtime.saveable.rememberSaveable {
        mutableIntStateOf(if (Store.startPage == 3) Store.lastTab else Store.startPage)
    }
    // Only the channel id is saved, so rotating the phone keeps the channel page open
    var discoverId by androidx.compose.runtime.saveable.rememberSaveable { mutableLongStateOf(0L) }
    var libraryId by androidx.compose.runtime.saveable.rememberSaveable { mutableLongStateOf(0L) }
    val discoverPodcast = remember(discoverId) {
        if (discoverId != 0L) Store.podcastById(discoverId) else null
    }
    val libraryPodcast = remember(libraryId) {
        if (libraryId != 0L) Store.podcastById(libraryId) else null
    }
    fun openDiscover(p: Podcast) {
        Store.registerPodcast(p)
        Store.rememberPodcast(p)
        discoverId = p.collectionId
    }
    fun openLibrary(p: Podcast) {
        Store.registerPodcast(p)
        Store.rememberPodcast(p)
        libraryId = p.collectionId
    }
    var showPlayer by remember { mutableStateOf(false) }
    var displayedPlayerEpisode by remember { mutableStateOf<Episode?>(null) }
    val homeGrid = rememberLazyGridState()

    val currentPodcast = when (tab) {
        0 -> discoverPodcast
        1 -> libraryPodcast
        else -> null
    }

    val ctx = LocalContext.current
    var backPressedTime by remember { mutableLongStateOf(0L) }

    LaunchedEffect(pvm.current) {
        if (pvm.current != null) {
            displayedPlayerEpisode = pvm.current
        }
    }

    LaunchedEffect(tab) {
        if (tab in 0..2) Store.setLastTab(tab)
    }

    // Opened from the notification or the widget
    LaunchedEffect(MainActivity.openPlayerRequest) {
        if (MainActivity.openPlayerRequest) {
            if (pvm.current != null || Store.lastEpisode != null) showPlayer = true
            MainActivity.openPlayerRequest = false
        }
    }

    BackHandler(enabled = true) {
        when {
            showPlayer -> showPlayer = false
            tab == 0 && discoverPodcast != null -> discoverId = 0L
            tab == 1 && libraryPodcast != null -> libraryId = 0L
            else -> {
                val now = System.currentTimeMillis()
                if (now - backPressedTime < 2000L) {
                    (ctx as? Activity)?.finish()
                } else {
                    backPressedTime = now
                    Toast.makeText(ctx, "Press back again to exit", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Height of the floating overlay (mini player + nav pill + system bar inset)
    var floatingHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val floatingDp = with(density) { floatingHeightPx.toDp() }

    val hasActiveEpisode = (pvm.current ?: Store.lastEpisode) != null
    val playerEpisode = pvm.current ?: displayedPlayerEpisode ?: Store.lastEpisode
    val showMini = hasActiveEpisode && !showPlayer

    @OptIn(ExperimentalSharedTransitionApi::class)
    SharedTransitionLayout {
        CompositionLocalProvider(LocalSharedScope provides this) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                // Content fills the whole screen and draws underneath the floating bars.
                // Scrolling screens read LocalFloatingInset to keep their last item reachable.
                Scaffold(
                    containerColor = Color.Transparent
                ) { _ ->
                    CompositionLocalProvider(LocalFloatingInset provides floatingDp + 8.dp) {
                        Box(Modifier.fillMaxSize()) {
                            AnimatedContent(
                                targetState = Screen(tab, currentPodcast),
                                transitionSpec = {
                                    // Only a channel opening or closing inside the same tab counts as "detail"
                                    val sameTab = targetState.tab == initialState.tab
                                    val enteringDetail = sameTab && targetState.podcast != null && initialState.podcast == null
                                    val leavingDetail = sameTab && targetState.podcast == null && initialState.podcast != null
                                    val forwardTab = targetState.tab > initialState.tab

                                    when {
                                        enteringDetail -> {
                                            (slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { it / 3 } +
                                                    fadeIn(tween(240))) togetherWith
                                                    (slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { -it / 6 } +
                                                            fadeOut(tween(180)))
                                        }
                                        leavingDetail -> {
                                            (slideInHorizontally(tween(260, easing = FastOutSlowInEasing)) { -it / 6 } +
                                                    fadeIn(tween(220))) togetherWith
                                                    (slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { it / 3 } +
                                                            fadeOut(tween(200)))
                                        }
                                        forwardTab -> {
                                            (slideInHorizontally(tween(250, easing = FastOutSlowInEasing)) { it / 5 } +
                                                    fadeIn(tween(210))) togetherWith
                                                    (slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { -it / 5 } +
                                                            fadeOut(tween(170)))
                                        }
                                        else -> {
                                            (slideInHorizontally(tween(250, easing = FastOutSlowInEasing)) { -it / 5 } +
                                                    fadeIn(tween(210))) togetherWith
                                                    (slideOutHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 5 } +
                                                            fadeOut(tween(170)))
                                        }
                                    }
                                },
                                label = "screenTransition"
                            ) { s ->
                                val p = s.podcast
                                when {
                                    p != null -> ChannelScreen(p, pvm) {
                                        when (tab) {
                                            0 -> discoverId = 0L
                                            1 -> libraryId = 0L
                                        }
                                    }
                                    s.tab == 0 -> HomeScreen(
                                        pvm = pvm,
                                        backEnabled = !showPlayer,
                                        gridState = homeGrid,
                                        onPodcastClick = { openDiscover(it) }
                                    )
                                    s.tab == 1 -> LibraryScreen(
                                        pvm = pvm,
                                        onPodcastClick = { openLibrary(it) }
                                    )
                                    s.tab == 2 -> DownloadsScreen(pvm)
                                    else -> SettingsScreen(pvm)
                                }
                            }
                        }
                    }
                }

                // Floating overlay: mini player card above a pill-shaped navigation bar
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onSizeChanged { floatingHeightPx = it.height }
                        .navigationBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    AnimatedVisibility(
                        visible = showMini,
                        // The card itself animates these, this only keeps it alive long enough
                        enter = fadeIn(tween(260)),
                        exit = fadeOut(tween(260)),
                        label = "miniPlayerVis"
                    ) {
                        CompositionLocalProvider(LocalPlayerVisibility provides this) {
                            Column {
                                MiniPlayer(
                                    pvm = pvm,
                                    onOpen = { showPlayer = true }
                                )
                                Spacer(Modifier.height(10.dp))
                            }
                        }
                    }

                    FloatingNavigationBar(selectedTab = tab, onTabSelected = {
                        tab = it
                    })
                }

                AnimatedVisibility(
                    visible = showPlayer && playerEpisode != null,
                    enter = fadeIn(tween(260)),
                    exit = fadeOut(tween(260)),
                    label = "fullPlayerOverlay"
                ) {
                    CompositionLocalProvider(LocalPlayerVisibility provides this) {
                        PlayerScreen(
                            pvm = pvm,
                            episode = playerEpisode,
                            onClose = { showPlayer = false },
                            onSelectPodcast = { pod ->
                                showPlayer = false
                                when (tab) {
                                    0 -> openDiscover(pod)
                                    1 -> openLibrary(pod)
                                    else -> {
                                        tab = 0
                                        openDiscover(pod)
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FloatingNavigationBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit
) {
    val labels = listOf("Discover", "Library", "Downloads", "Settings")
    val icons = listOf(
        Icons.Rounded.Explore,
        Icons.Rounded.LibraryMusic,
        Icons.Rounded.Download,
        Icons.Rounded.Settings
    )
    val showLabels = Store.showNavLabels
    val barShape = RoundedCornerShape(28.dp)

    // Same width, shadow and gradient as the mini player so the two read as one floating stack
    Row(
        Modifier
            .fillMaxWidth()
            .shadow(
                elevation = 16.dp,
                shape = barShape,
                ambientColor = Violet.copy(alpha = 0.45f),
                spotColor = Violet.copy(alpha = 0.55f)
            )
            .clip(barShape)
            .background(MainGradient)
            .padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        labels.forEachIndexed { i, label ->
            val selected = selectedTab == i
            val backgroundColor by animateColorAsState(
                targetValue = if (selected) Color.White else Color.Transparent,
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                label = "tabBg"
            )
            val contentColor by animateColorAsState(
                targetValue = if (selected) Violet else Color.White.copy(alpha = 0.85f),
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                label = "tabContent"
            )

            ScaleButton(
                onClick = { onTabSelected(i) },
                modifier = Modifier.weight(1f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(21.dp))
                        .background(backgroundColor)
                        .padding(vertical = if (showLabels) 9.dp else 13.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    if (i == 2 && Store.activeEpisodes.isNotEmpty()) {
                        BadgedBox(badge = {
                            Badge { Text("${Store.activeEpisodes.size}") }
                        }) {
                            Icon(icons[i], contentDescription = label, tint = contentColor, modifier = Modifier.size(28.dp))
                        }
                    } else {
                        Icon(icons[i], contentDescription = label, tint = contentColor, modifier = Modifier.size(28.dp))
                    }
                    if (showLabels) {
                        Text(
                            label,
                            color = contentColor,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}