package com.shakeelbirmani.podcasthub.ui

import androidx.compose.foundation.layout.offset
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.Job
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.min
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.shakeelbirmani.podcasthub.data.Chapter
import com.shakeelbirmani.podcasthub.data.Episode
import com.shakeelbirmani.podcasthub.data.Podcast
import com.shakeelbirmani.podcasthub.data.Store
import com.shakeelbirmani.podcasthub.player.PlayerViewModel
import com.shakeelbirmani.podcasthub.ui.theme.MainGradient
import com.shakeelbirmani.podcasthub.ui.theme.Violet
import kotlin.math.abs
import androidx.compose.ui.draw.shadow

@Composable
fun MiniPlayer(
    pvm: PlayerViewModel,
    onOpen: () -> Unit
) {
    val e = pvm.current ?: Store.lastEpisode ?: return
    val rawFrac = if (pvm.duration > 0)
        (pvm.position.toFloat() / pvm.duration).coerceIn(0f, 1f) else 0f
    val frac = rawFrac // no per-tick animation: avoids constant redraws while playing

    val (art, art2) = rememberArtworkColors(e.image)
    val cardShape = RoundedCornerShape(28.dp)
    // Same colours as the full player: taken from the artwork
    Box(
        Modifier
            .fillMaxWidth()
            .playerSurface(fadeInMs = 160, fadeInDelay = 80, fadeOutMs = 90, fadeOutDelay = 0)
            .shadow(
                elevation = 14.dp,
                shape = cardShape,
                ambientColor = art.copy(alpha = 0.40f),
                spotColor = art.copy(alpha = 0.50f)
            )
            .clip(cardShape)
            .background(Brush.horizontalGradient(listOf(art, art2)))
            .clickable { onOpen() }
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(
                    model = e.image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .sharedCover()
                        .size(56.dp)
                        .clip(RoundedCornerShape(16.dp))
                )
                Column(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = 14.dp)
                ) {
                    Text(
                        e.title,
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        e.podcastTitle,
                        color = Color.White.copy(alpha = 0.75f),
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    PlayerGlassButton(Icons.Rounded.Replay10, 34.dp) { pvm.seekBy(-10_000) }
                    PressButton(
                        onClick = {
                            if (pvm.current == null) pvm.play(e) else pvm.toggle()
                        }
                    ) {
                        Box(
                            Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            if (pvm.isBuffering) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    color = art,
                                    strokeWidth = 2.5.dp
                                )
                            } else {
                                AnimatedContent(
                                    targetState = pvm.isPlaying,
                                    transitionSpec = {
                                        (fadeIn(animationSpec = tween(150)) + scaleIn(initialScale = 0.75f, animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy)))
                                            .togetherWith(fadeOut(animationSpec = tween(150)) + scaleOut(targetScale = 0.75f, animationSpec = tween(150)))
                                    },
                                    label = "playPauseAnim"
                                ) { playing ->
                                    Icon(
                                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = null,
                                        tint = art,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                        }
                    }
                    PlayerGlassButton(Icons.Rounded.Forward30, 34.dp) { pvm.seekBy(30_000) }
                }
            }
            LinearProgressIndicator(
                progress = { frac },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 8.dp)
                    .height(4.dp)
                    .clip(CircleShape),
                color = Color.White,
                trackColor = Color.White.copy(alpha = 0.18f)
            )
        }
    }
}

@Composable
fun ChaptersDialog(chapters: List<Chapter>, currentPosMs: Long, onSelect: (Long) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Chapters (${chapters.size})") },
        text = {
            LazyColumn(
                modifier = Modifier.height(300.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(chapters) { ch ->
                    val isActive = ch == chapters.lastOrNull { currentPosMs >= it.startMs }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable {
                                onSelect(ch.startMs)
                                onDismiss()
                            }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            ch.title,
                            fontSize = 14.sp,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            fmt(ch.startMs),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
fun QueueDialog(pvm: PlayerViewModel, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Up Next (${pvm.upNext.size})")
                if (pvm.upNext.isNotEmpty()) {
                    TextButton(onClick = { pvm.clearQueue() }) {
                        Text("Clear")
                    }
                }
            }
        },
        text = {
            if (pvm.upNext.isEmpty()) {
                Text(
                    "Your queue is empty. Tap + on any episode to add it here.",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
            } else {
                LazyColumn(
                    modifier = Modifier.height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    itemsIndexed(pvm.upNext.toList(), key = { idx, ep -> "${idx}_${ep.audioUrl}" }) { idx, ep ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable {
                                    pvm.removeFromQueue(idx)
                                    pvm.play(ep)
                                    onDismiss()
                                }
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    ep.title,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    ep.podcastTitle,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                                )
                            }
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = "Remove",
                                modifier = Modifier
                                    .size(20.dp)
                                    .clickable { pvm.removeFromQueue(idx) }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
fun SleepDialog(pvm: PlayerViewModel, onDismiss: () -> Unit) {
    var picked by remember { mutableStateOf(20f) }
    val minutesPicked = picked.roundToInt()
    fun start(minutes: Int) {
        pvm.setSleep(minutes)
        onDismiss()
    }
    val remainingEpMs = (pvm.duration - pvm.position).coerceAtLeast(0L)
    val status = when {
        pvm.sleepEndOfEpisode -> "Stops at end of episode (${fmt(remainingEpMs)} remaining)"
        pvm.sleepLeft > 0 -> "Stops in ${fmt(pvm.sleepLeft)}"
        else -> "Timer is off"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Sleep timer") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    status,
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Text(
                    "$minutesPicked min",
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Slider(
                    value = picked,
                    onValueChange = { picked = it },
                    valueRange = 1f..180f
                )
                TextButton(
                    onClick = { start(minutesPicked) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Start $minutesPicked minute timer") }

                val presets = listOf(
                    "5 min" to 5, "15 min" to 15, "30 min" to 30,
                    "45 min" to 45, "1 hour" to 60, "2 hours" to 120,
                    "End of episode" to -1, "Off" to 0
                )
                presets.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (label, minutes) ->
                            Text(
                                label,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { start(minutes) }
                                    .padding(vertical = 10.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
fun SpeedDialog(pvm: PlayerViewModel, onDismiss: () -> Unit) {
    val speeds = listOf(0.8f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(28.dp),
        title = { Text("Playback speed") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                speeds.forEach { s ->
                    val selected = abs(pvm.speed - s) < 0.01f
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                pvm.changeSpeed(s)
                                onDismiss()
                            }
                            .padding(horizontal = 12.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "${s}x",
                            fontSize = 16.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                        )
                        if (selected) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
fun PlayerScreen(
    pvm: PlayerViewModel,
    onClose: () -> Unit,
    onSelectPodcast: ((Podcast) -> Unit)? = null,
    episode: Episode? = pvm.current
) {
    val e = episode ?: pvm.current ?: return
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var showSleep by remember { mutableStateOf(false) }
    var showSpeed by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showChapters by remember { mutableStateOf(false) }
    val car = false
    val (art, art2) = rememberArtworkColors(e.image)
    // Smaller spacing and buttons on shorter phones. Scrolling is only for very short screens (landscape).
    val screenHeight = LocalConfiguration.current.screenHeightDp
    val compact = screenHeight < 760
    val short = screenHeight < 560
    // Only changes when the chapter changes, not on every position tick
    val activeChapter = remember(e.chapters) {
        androidx.compose.runtime.derivedStateOf { e.chapters.lastOrNull { pvm.position >= it.startMs } }
    }.value

    val artworkScale by animateFloatAsState(
        targetValue = if (pvm.isPlaying) 1f else 0.94f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "artworkScale"
    )

    val bgBrush = if (car) {
        Brush.verticalGradient(listOf(Color(0xFF0A0A0C), Color(0xFF14141A), Color(0xFF000000)))
    } else {
        Brush.linearGradient(listOf(art, art2, lerp(art2, Color.Black, 0.7f)))
    }

    // Swipe down to close
    var pull by remember { mutableFloatStateOf(0f) }
    val closePlayer by rememberUpdatedState(onClose)

    // Double-tap skip label: -1 back, 1 forward, 0 hidden
    var skipShown by remember { mutableIntStateOf(0) }
    var skipTap by remember { mutableIntStateOf(0) }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(skipTap) {
        delay(600)
        skipShown = 0
    }

    Box(
        Modifier
            .fillMaxSize()
            .offset { androidx.compose.ui.unit.IntOffset(0, pull.toInt()) }
            .playerSurface(fadeInMs = 180, fadeInDelay = 60, fadeOutMs = 180, fadeOutDelay = 60)
            .pointerInput(short) {
                // Very short screens scroll instead
                if (!short) {
                    val closeAt = 120.dp.toPx()
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (pull > closeAt) closePlayer()
                            else scope.launch { animate(pull, 0f) { value, _ -> pull = value } }
                        },
                        onDragCancel = { pull = 0f }
                    ) { _, amount -> pull = (pull + amount).coerceAtLeast(0f) }
                }
            }
            .background(bgBrush)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .then(if (short) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                .padding(horizontal = 24.dp, vertical = if (compact) 8.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val topBtn = if (car) 52.dp else 44.dp
                // Equal-width sides keep the title centered
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    PlayerGlassButton(Icons.Rounded.KeyboardArrowDown, topBtn) { onClose() }
                }
                Text(
                    if (car) "CAR MODE \u2022 NOW PLAYING" else "NOW PLAYING",
                    color = Color.White.copy(alpha = 0.85f),
                    fontSize = if (car) 14.sp else 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
                Spacer(Modifier.weight(1f))
            }

            Spacer(Modifier.height(if (compact) 8.dp else 16.dp))

            // The cover takes whatever height the controls leave free
            BoxWithConstraints(
                modifier = (if (short) Modifier.height(200.dp) else Modifier.weight(1f))
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { tap ->
                            val forward = tap.x > size.width / 2
                            pvm.seekBy(if (forward) 30_000 else -10_000)
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            skipShown = if (forward) 1 else -1
                            skipTap++
                        })
                    },
                contentAlignment = Alignment.Center
            ) {
                val side = min(maxWidth * 0.85f, maxHeight)
                Box(Modifier.sharedCover().size(side)) {
                    AnimatedContent(
                        targetState = e.image to e.audioUrl,
                        transitionSpec = {
                            (scaleIn(initialScale = 0.92f, animationSpec = tween(260, easing = FastOutSlowInEasing)) +
                                    fadeIn(tween(240))) togetherWith
                                    (scaleOut(targetScale = 0.94f, animationSpec = tween(200)) + fadeOut(tween(180)))
                        },
                        label = "playerArtwork"
                    ) { (artUrl, _) ->
                        AsyncImage(
                            model = artUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer(scaleX = artworkScale, scaleY = artworkScale)
                                .shadow(24.dp, RoundedCornerShape(32.dp))
                                .clip(RoundedCornerShape(32.dp))
                        )
                    }
                }
                if (skipShown != 0) {
                    Text(
                        if (skipShown > 0) "+30s" else "-10s",
                        color = Color.White,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(if (skipShown > 0) Alignment.CenterEnd else Alignment.CenterStart)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f))
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }

            Spacer(Modifier.height(if (compact) 8.dp else 16.dp))

            Text(
                e.title,
                color = Color.White,
                fontSize = if (car) 24.sp else 21.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Text(
                e.podcastTitle,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = if (car) 16.sp else 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        if (onSelectPodcast != null) {
                            scope.launch {
                                val pod = Store.resolvePodcast(e)
                                if (pod != null) {
                                    onClose()
                                    onSelectPodcast(pod)
                                } else {
                                    Store.toast("Couldn't find this channel")
                                }
                            }
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )

            if (activeChapter != null) {
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.16f))
                        .clickable { showChapters = true }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                ) {
                    Text(
                        "Chapter: ${activeChapter.title}",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(Modifier.height(if (compact) 8.dp else 12.dp))

            // Frosted panel holding the seek bar, transport buttons and tools
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(32.dp))
                    .background(Color.White.copy(alpha = 0.10f))
                    .padding(horizontal = 16.dp, vertical = if (compact) 6.dp else 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                PlayerSeekBar(pvm, e, car)
                Spacer(Modifier.height(if (compact) 8.dp else 16.dp))

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val seekSize = if (car) 72.dp else if (compact) 52.dp else 60.dp
                    val playSize = if (car) 92.dp else if (compact) 68.dp else 80.dp
                    PlayerGlassButton(Icons.Rounded.Replay10, seekSize) { pvm.seekBy(-10_000) }
                    Spacer(Modifier.width(28.dp))
                    PressButton(onClick = { if (pvm.current == null) pvm.play(e) else pvm.toggle() }) {
                        Box(
                            Modifier
                                .size(playSize)
                                .clip(CircleShape)
                                .background(Color.White),
                            contentAlignment = Alignment.Center
                        ) {
                            // Spinner and play/pause pop into each other
                            AnimatedContent(
                                targetState = pvm.isBuffering to pvm.isPlaying,
                                transitionSpec = {
                                    (scaleIn(initialScale = 0.5f, animationSpec = tween(180)) + fadeIn(tween(180))) togetherWith
                                            (scaleOut(targetScale = 0.5f, animationSpec = tween(120)) + fadeOut(tween(120)))
                                },
                                contentAlignment = Alignment.Center,
                                label = "playIcon"
                            ) { (buffering, playing) ->
                                if (buffering) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(if (car) 36.dp else 30.dp),
                                        color = if (car) Color.Black else art,
                                        strokeWidth = 3.dp
                                    )
                                } else {
                                    Icon(
                                        if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (playing) "Pause" else "Play",
                                        tint = if (car) Color.Black else art,
                                        modifier = Modifier.size(if (car) 52.dp else 46.dp)
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.width(28.dp))
                    PlayerGlassButton(Icons.Rounded.Forward30, seekSize) { pvm.seekBy(30_000) }
                }

                if (pvm.playerError != null) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Text(
                            pvm.playerError ?: "",
                            color = Color.White,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        TextButton(onClick = { pvm.retry() }) {
                            Text("Retry", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Spacer(Modifier.height(if (compact) 10.dp else 18.dp))

                // Icon-only tools: equal size, nothing to cut. Small captions only show live values.
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val speedText = if (pvm.speed % 1f == 0f) "${pvm.speed.toInt()}x" else "${pvm.speed}x"
                    PlayerToolButton(activeTint = art, Modifier.weight(1f), caption = speedText, active = pvm.speed != 1f, onClick = { showSpeed = true }) { tint ->
                        Icon(Icons.Rounded.Speed, contentDescription = "Playback speed", tint = tint, modifier = Modifier.size(22.dp))
                    }

                    SleepToolButton(pvm, art, Modifier.weight(1f)) { showSleep = true }

                    if (e.chapters.isNotEmpty()) {
                        PlayerToolButton(activeTint = art, Modifier.weight(1f), caption = null, active = false, onClick = { showChapters = true }) { tint ->
                            Icon(Icons.Rounded.Bookmarks, contentDescription = "Chapters", tint = tint, modifier = Modifier.size(22.dp))
                        }
                    }

                    PlayerToolButton(activeTint = art, Modifier.weight(1f), caption = null, active = false, onClick = { showQueue = true }) { tint ->
                        Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Queue", tint = tint, modifier = Modifier.size(22.dp))
                    }

                    val isDownloaded = Store.isDownloaded(e)
                    val dlProgress = Store.progress[e.audioUrl]
                    val isStartingDownload = dlProgress != null && dlProgress < 0f
                    val dlCaption = if (dlProgress != null && !isStartingDownload) {
                        "${(dlProgress.coerceIn(0f, 1f) * 100).toInt()}%"
                    } else null
                    PlayerToolButton(
                        activeTint = art,
                        Modifier.weight(1f),
                        caption = dlCaption,
                        active = isDownloaded,
                        onClick = {
                            if (isDownloaded) Store.requestRemove(e)
                            else if (dlProgress == null) Store.download(e)
                            else Store.requestRemove(e)
                        }
                    ) { tint ->
                        when {
                            isDownloaded -> Icon(
                                Icons.Rounded.DownloadDone,
                                contentDescription = "Downloaded",
                                tint = tint,
                                modifier = Modifier.size(22.dp)
                            )
                            isStartingDownload -> CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = tint,
                                strokeWidth = 2.dp
                            )
                            dlProgress != null -> CircularProgressIndicator(
                                progress = { dlProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.size(20.dp),
                                color = tint,
                                strokeWidth = 2.dp
                            )
                            else -> Icon(
                                Icons.Rounded.Download,
                                contentDescription = "Download",
                                tint = tint,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            } // end of frosted panel
        }
    }

    if (showSleep) SleepDialog(pvm) { showSleep = false }
    if (showSpeed) SpeedDialog(pvm) { showSpeed = false }
    if (showQueue) QueueDialog(pvm) { showQueue = false }
    if (showChapters) ChaptersDialog(e.chapters, pvm.position, { pvm.seekToMs(it) }) { showChapters = false }
}

// Kept separate so position updates redraw only the bar and times, not the whole player
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PlayerSeekBar(pvm: PlayerViewModel, e: Episode, car: Boolean) {
    var drag by remember { mutableStateOf<Float?>(null) }
    var showRemainingTime by remember { mutableStateOf(false) }
    val frac = if (pvm.duration > 0)
        (pvm.position.toFloat() / pvm.duration).coerceIn(0f, 1f) else 0f
    // Downloaded episodes are already fully on the phone
    val bufferedFrac = when {
        Store.isDownloaded(e) -> 1f
        pvm.duration > 0 -> (pvm.bufferedPosition.toFloat() / pvm.duration).coerceIn(0f, 1f)
        else -> 0f
    }

    Column(Modifier.fillMaxWidth()) {
        Slider(
            value = drag ?: frac,
            onValueChange = { drag = it },
            onValueChangeFinished = {
                drag?.let { pvm.seekToFraction(it) }
                drag = null
            },
            // No visible knob. This keeps a large touch area.
            thumb = { Spacer(Modifier.width(4.dp).height(44.dp)) },
            track = {
                // The bar grows while you drag it
                val barHeight by androidx.compose.animation.core.animateDpAsState(
                    targetValue = if (drag != null) 24.dp else 16.dp,
                    label = "seekBarHeight"
                )
                Box(
                    Modifier.fillMaxWidth().height(24.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(barHeight)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.18f)) // not loaded
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(bufferedFrac)
                                .height(barHeight)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.4f)) // buffered
                        )
                        Box(
                            Modifier
                                .fillMaxWidth(drag ?: frac)
                                .height(barHeight)
                                .clip(CircleShape)
                                .background(Color.White) // played
                        )
                    }
                }
            }
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmt(pvm.position), color = Color.White.copy(alpha = 0.85f), fontSize = if (car) 14.sp else 12.sp)
            val remaining = (pvm.duration - pvm.position).coerceAtLeast(0L)
            val rightText = if (showRemainingTime) "-${fmt(remaining)}" else fmt(pvm.duration)
            Text(
                rightText,
                color = Color.White.copy(alpha = 0.85f),
                fontSize = if (car) 14.sp else 12.sp,
                modifier = Modifier.clickable { showRemainingTime = !showRemainingTime }
            )
        }
    }
}

@Composable
private fun SleepToolButton(pvm: PlayerViewModel, tintColor: Color, modifier: Modifier, onClick: () -> Unit) {
    val active = pvm.sleepEndOfEpisode || pvm.sleepLeft > 0
    val caption = when {
        pvm.sleepEndOfEpisode -> fmt((pvm.duration - pvm.position).coerceAtLeast(0L))
        pvm.sleepLeft > 0 -> fmt(pvm.sleepLeft)
        else -> null
    }
    PlayerToolButton(activeTint = tintColor, modifier, caption = caption, active = active, onClick = onClick) { tint ->
        Icon(Icons.Rounded.Bedtime, contentDescription = "Sleep timer", tint = tint, modifier = Modifier.size(22.dp))
    }
}

// One icon button in the player tools row: fixed height, icon centered, optional tiny live value.
// Active buttons turn white with a coloured icon so you can see what is switched on.
@Composable
private fun PlayerToolButton(
    activeTint: Color,
    modifier: Modifier,
    caption: String?,
    active: Boolean,
    onClick: () -> Unit,
    icon: @Composable (tint: Color) -> Unit
) {
    val tint = if (active) activeTint else Color.White
    PressButton(onClick = onClick, modifier = modifier) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(if (LocalConfiguration.current.screenHeightDp < 760) 48.dp else 58.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(if (active) Color.White else Color.White.copy(alpha = 0.18f)),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { icon(tint) }
            if (caption != null) {
                Text(
                    caption,
                    color = tint,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 10.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
}

// Shrinks on touch, bounces back and gives a light vibration. Even a very quick tap shows the full press.
@Composable
private fun PressButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val source = remember { MutableInteractionSource() }
    val scale = remember { Animatable(1f) }
    val haptics = LocalHapticFeedback.current

    LaunchedEffect(source) {
        var job: Job? = null
        source.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    job?.cancel()
                    job = launch { scale.animateTo(0.85f, tween(70)) }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    val press = job
                    job = launch {
                        press?.join()
                        scale.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = Spring.StiffnessMedium))
                    }
                }
            }
        }
    }

    Box(
        modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .clickable(interactionSource = source, indication = null, role = Role.Button) {
                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

// Round translucent button. The skip icons also twist in their skip direction when tapped.
@Composable
private fun PlayerGlassButton(icon: ImageVector, size: Dp = 44.dp, onClick: () -> Unit) {
    val rotation = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val twist = when (icon) {
        Icons.Rounded.Replay10 -> -45f
        Icons.Rounded.Forward30 -> 45f
        else -> 0f
    }

    PressButton(
        onClick = {
            onClick()
            if (twist != 0f) scope.launch {
                rotation.animateTo(twist, tween(90))
                rotation.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow))
            }
        }
    ) {
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.22f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = when (icon) {
                    Icons.Rounded.Replay10 -> "Back 10 seconds"
                    Icons.Rounded.Forward30 -> "Forward 30 seconds"
                    else -> "Close player"
                },
                tint = Color.White,
                modifier = Modifier
                    .size(size * 0.55f)
                    .graphicsLayer { rotationZ = rotation.value }
            )
        }
    }
}

// One timing for the card and the cover, so they arrive together
@OptIn(ExperimentalSharedTransitionApi::class)
private val playerBounds = androidx.compose.animation.BoundsTransform { _, _ ->
    tween(260, easing = FastOutSlowInEasing)
}

// The full player shrinks into the mini player card, and grows out of it
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Modifier.playerSurface(fadeInMs: Int, fadeInDelay: Int, fadeOutMs: Int, fadeOutDelay: Int): Modifier {
    val shared = LocalSharedScope.current ?: return this
    val visibility = LocalPlayerVisibility.current ?: return this
    return with(shared) {
        this@playerSurface.sharedBounds(
            rememberSharedContentState("playerSurface"),
            visibility,
            enter = fadeIn(tween(fadeInMs, delayMillis = fadeInDelay)),
            exit = fadeOut(tween(fadeOutMs, delayMillis = fadeOutDelay)),
            boundsTransform = playerBounds,
            resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(28.dp))
        )
    }
}

// Lets the cover art fly between the mini player and the full player
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalPlayerVisibility = compositionLocalOf<AnimatedVisibilityScope?> { null }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Modifier.sharedCover(): Modifier {
    val shared = LocalSharedScope.current ?: return this
    val visibility = LocalPlayerVisibility.current ?: return this
    return with(shared) {
        this@sharedCover.sharedElement(
            rememberSharedContentState("playerCover"),
            visibility,
            boundsTransform = playerBounds,
            zIndexInOverlay = 1f // stays above the growing or shrinking card
        )
    }
}