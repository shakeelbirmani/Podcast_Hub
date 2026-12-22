package com.shakeelbirmani.podcasthub.player

import com.shakeelbirmani.podcasthub.MainActivity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.shakeelbirmani.podcasthub.R
import com.shakeelbirmani.podcasthub.data.Episode
import com.shakeelbirmani.podcasthub.data.Store
import com.shakeelbirmani.podcasthub.widget.PodcastPlayPauseWidgetProvider
import com.shakeelbirmani.podcasthub.widget.PodcastRichWidgetProvider
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService(), SensorEventListener {

    companion object {
        private const val TAG = "PodcastHubService"
        private const val SESSION_ID = "PodcastHubSession"
        private const val ROOT_ID = "root"
        private const val SUBSCRIPTIONS_ID = "subscriptions"
        private const val RECENT_ID = "recent"

        val CMD_REWIND_10 = SessionCommand("REWIND_10", Bundle.EMPTY)
        val CMD_FORWARD_30 = SessionCommand("FORWARD_30", Bundle.EMPTY)
        val CMD_SET_SLEEP = SessionCommand("SET_SLEEP", Bundle.EMPTY)
        val CMD_SET_GLOBAL_SPEED = SessionCommand("SET_GLOBAL_SPEED", Bundle.EMPTY)
        val CMD_TOGGLE_BOOST = SessionCommand("TOGGLE_BOOST", Bundle.EMPTY)

        var sleepLeft by mutableLongStateOf(0L)
            private set
        var sleepDurationMs = 0L
            private set
        var sleepEndOfEpisode = false
            private set

        private fun resetSleepState() {
            sleepLeft = 0L
            sleepDurationMs = 0L
            sleepEndOfEpisode = false
        }
    }

    private lateinit var player: ExoPlayer
    private var session: MediaLibrarySession? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var outroSkippedForUrl: String? = null
    private var lastMediaId: String? = null
    private var lastObservedPosMs = 0L

    private var sleepJob: Job? = null
    private var sensorManager: SensorManager? = null
    private var accelerometer: Sensor? = null
    private var lastShakeTime = 0L

    private fun notifyWidgets() {
        PodcastPlayPauseWidgetProvider.notifyWidgetChanged(this)
        PodcastRichWidgetProvider.notifyWidgetChanged(this)
    }

    private fun applyAudioEffects() {
        if (!::player.isInitialized) return
        player.skipSilenceEnabled = Store.skipSilence
        val sessionId = player.audioSessionId
        if (sessionId != C.AUDIO_SESSION_ID_UNSET && sessionId != 0) {
            try {
                if (loudnessEnhancer == null) {
                    loudnessEnhancer = LoudnessEnhancer(sessionId)
                }
                loudnessEnhancer?.setTargetGain(if (Store.volumeBoost) 900 else 0)
                loudnessEnhancer?.enabled = Store.volumeBoost
            } catch (e: Exception) {
                Log.w(TAG, "LoudnessEnhancer error: ${e.message}")
            }
        }
    }

    private fun applyEpisodeSpeed(ep: Episode) {
        if (!::player.isInitialized) return
        val effective = Store.effectiveSpeedForEpisode(ep)
        player.setPlaybackSpeed(effective)
    }

    private fun saveCurrentPosition() {
        if (!::player.isInitialized) return
        val mediaId = player.currentMediaItem?.mediaId
        val dur = player.duration
        val atEnd = dur > 0L && player.currentPosition >= dur - 1_000L
        if (mediaId != null && dur > 0L) Store.setDuration(mediaId, dur)
        if (mediaId != null && player.currentPosition > 0 && !atEnd) {
            Store.setPos(mediaId, player.currentPosition)
        }
    }

    private var shakeRegistered = false

    private fun registerShakeListener() {
        if (!shakeRegistered && Store.shakeToResetSleep && accelerometer != null) {
            sensorManager?.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI)
            shakeRegistered = true
        }
    }

    private fun unregisterShakeListener() {
        if (shakeRegistered) {
            sensorManager?.unregisterListener(this)
            shakeRegistered = false
        }
    }

    fun setSleepTimer(minutes: Int) {
        sleepJob?.cancel()
        sleepJob = null
        unregisterShakeListener()
        if (::player.isInitialized) {
            player.setPauseAtEndOfMediaItems(false)
            player.volume = 1f
        }
        resetSleepState()

        if (minutes > 0) {
            sleepDurationMs = minutes * 60_000L
            sleepLeft = sleepDurationMs
            sleepJob = serviceScope.launch {
                val me = coroutineContext[Job]
                var lastTickElapsed = SystemClock.elapsedRealtime()
                while (sleepLeft > 0L && isActive) {
                    delay(1000L)
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val deltaMs = (nowElapsed - lastTickElapsed).coerceAtLeast(0L)
                    lastTickElapsed = nowElapsed
                    if (::player.isInitialized && player.isPlaying) {
                        sleepLeft = (sleepLeft - deltaMs).coerceAtLeast(0L)
                    }
                    // Shake-to-extend only works in the last minute, so only listen then
                    if (sleepLeft in 1L..60_000L) registerShakeListener() else unregisterShakeListener()
                }
                try {
                    unregisterShakeListener()
                    if (::player.isInitialized) {
                        for (i in 10 downTo 0) {
                            player.volume = i / 10f
                            delay(150L)
                        }
                        player.pause()
                    }
                } finally {
                    if (::player.isInitialized) player.volume = 1f
                    // Only reset if a newer timer hasn't replaced this one
                    if (sleepJob === me) {
                        resetSleepState()
                        notifyWidgets()
                    }
                }
            }
        } else if (minutes < 0) {
            sleepEndOfEpisode = true
            if (::player.isInitialized) {
                player.setPauseAtEndOfMediaItems(true)
            }
        }
        notifyWidgets()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
        if (!Store.shakeToResetSleep || sleepLeft <= 0L || sleepLeft > 60_000L) return

        val x = event.values[0] / SensorManager.GRAVITY_EARTH
        val y = event.values[1] / SensorManager.GRAVITY_EARTH
        val z = event.values[2] / SensorManager.GRAVITY_EARTH
        val gForce = sqrt(x * x + y * y + z * z)
        if (gForce > 2.3f) {
            val now = System.currentTimeMillis()
            if (now - lastShakeTime > 2000L) {
                lastShakeTime = now
                sleepLeft += 5 * 60_000L
                Store.toast("Sleep timer extended +5 min")
                notifyWidgets()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun browseItem(
        mediaId: String,
        title: String,
        subtitle: String? = null,
        artworkUri: Uri? = null,
        isBrowsable: Boolean,
        isPlayable: Boolean
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(subtitle)
            .setArtworkUri(artworkUri)
            .setIsBrowsable(isBrowsable)
            .setIsPlayable(isPlayable)
            .setMediaType(
                if (isBrowsable) MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS
                else MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE
            )
            .build()
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setMediaMetadata(metadata)
            .build()
    }

    private inner class CustomCallback : MediaLibrarySession.Callback {
        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val root = browseItem(
                mediaId = ROOT_ID,
                title = getString(R.string.app_name),
                isBrowsable = true,
                isPlayable = false
            )
            return Futures.immediateFuture(LibraryResult.ofItem(root, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            Store.init(applicationContext)
            val children: List<MediaItem> = when (parentId) {
                ROOT_ID -> listOf(
                    browseItem(
                        mediaId = RECENT_ID,
                        title = "Recent & Downloaded",
                        isBrowsable = true,
                        isPlayable = false
                    ),
                    browseItem(
                        mediaId = SUBSCRIPTIONS_ID,
                        title = "Subscriptions",
                        isBrowsable = true,
                        isPlayable = false
                    )
                )
                RECENT_ID -> {
                    val items = LinkedHashMap<String, Episode>()
                    Store.lastEpisode?.let { items[it.audioUrl] = it }
                    for (entry in Store.history) items[entry.episode.audioUrl] = entry.episode
                    for (ep in Store.downloaded) items[ep.audioUrl] = ep
                    items.values.take(30).map { ep ->
                        PlayerHolder.episodes[ep.audioUrl] = ep
                        browseItem(
                            mediaId = ep.audioUrl,
                            title = ep.title,
                            subtitle = ep.podcastTitle,
                            artworkUri = ep.image?.let { Uri.parse(it) },
                            isBrowsable = false,
                            isPlayable = true
                        )
                    }
                }
                SUBSCRIPTIONS_ID -> Store.subs.map { pod ->
                    browseItem(
                        mediaId = "sub_${pod.collectionId}",
                        title = pod.collectionName ?: "Podcast",
                        subtitle = pod.artistName,
                        artworkUri = pod.artworkUrl600?.let { Uri.parse(it) },
                        isBrowsable = true,
                        isPlayable = false
                    )
                }
                else -> {
                    if (parentId.startsWith("sub_")) {
                        val showId = parentId.removePrefix("sub_").toLongOrNull()
                        val eps = showId?.let { Store.cachedEpisodes(it) }.orEmpty()
                        eps.take(30).map { ep ->
                            PlayerHolder.episodes[ep.audioUrl] = ep
                            browseItem(
                                mediaId = ep.audioUrl,
                                title = ep.title,
                                subtitle = ep.podcastTitle,
                                artworkUri = ep.image?.let { Uri.parse(it) },
                                isBrowsable = false,
                                isPlayable = true
                            )
                        }
                    } else {
                        emptyList()
                    }
                }
            }
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(children), params))
        }

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val baseResult = super.onConnect(session, controller)
            val customCommands = baseResult.availableSessionCommands.buildUpon()
                .add(CMD_REWIND_10)
                .add(CMD_FORWARD_30)
                .add(CMD_SET_SLEEP)
                .add(CMD_SET_GLOBAL_SPEED)
                .add(CMD_TOGGLE_BOOST)
                .build()
            val layout = listOf(
                CommandButton.Builder()
                    .setDisplayName("-10s")
                    .setIconResId(R.drawable.ic_notif_rewind)
                    .setSessionCommand(CMD_REWIND_10)
                    .build(),
                CommandButton.Builder()
                    .setDisplayName("+30s")
                    .setIconResId(R.drawable.ic_notif_forward)
                    .setSessionCommand(CMD_FORWARD_30)
                    .build()
            )
            val playerCommands = if (session.isMediaNotificationController(controller)) {
                baseResult.availablePlayerCommands.buildUpon()
                    .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .remove(Player.COMMAND_SEEK_TO_NEXT)
                    .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .build()
            } else {
                baseResult.availablePlayerCommands
            }
            return MediaSession.ConnectionResult.accept(
                customCommands,
                playerCommands
            ).also {
                session.setCustomLayout(layout)
            }
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            val p = session.player
            when (customCommand.customAction) {
                CMD_REWIND_10.customAction -> {
                    val pos = (p.currentPosition - 10_000L).coerceAtLeast(0L)
                    p.seekTo(pos)
                }
                CMD_FORWARD_30.customAction -> {
                    val dur = p.duration.coerceAtLeast(0L)
                    val pos = (p.currentPosition + 30_000L).let { if (dur > 0L) it.coerceAtMost(dur) else it }
                    p.seekTo(pos)
                }
                CMD_SET_SLEEP.customAction -> {
                    val minutes = args.getInt("minutes", 0)
                    setSleepTimer(minutes)
                }
                CMD_SET_GLOBAL_SPEED.customAction -> {
                    val spd = args.getFloat("speed", 1f)
                    val ep = p.currentMediaItem?.mediaId?.let { PlayerHolder.episodes[it] }
                    val showId = ep?.let { Store.findPodcastIdForEpisode(it) }
                    val override = showId?.let { Store.showOverrides[it] }
                    if (showId != null && override != null && override.speed > 0f) {
                        Store.setShowOverride(showId, override.copy(speed = spd))
                    } else {
                        Store.changeGlobalSpeed(spd)
                    }
                    p.setPlaybackSpeed(spd)
                }
                CMD_TOGGLE_BOOST.customAction -> {
                    Store.changeVolumeBoost(!Store.volumeBoost)
                    applyAudioEffects()
                }
            }
            notifyWidgets()
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>
        ): ListenableFuture<List<MediaItem>> {
            val resolved = mediaItems.map { item ->
                val ep = PlayerHolder.episodes[item.mediaId] ?: Store.findEpisode(item.mediaId)
                if (ep != null) PlayerHolder.buildMediaItem(ep) else item
            }
            return Futures.immediateFuture(resolved)
        }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val last = Store.lastEpisode ?: Store.history.firstOrNull()?.episode ?: Store.downloaded.firstOrNull()
            if (last != null) {
                val item = PlayerHolder.buildMediaItem(last)
                val pos = Store.getPos(last.audioUrl)
                val intro = Store.effectiveSkipIntroSeconds(last) * 1000L
                val startPos = if (pos > 0L) pos else if (intro > 0L) intro else 0L
                return Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(listOf(item), 0, startPos)
                )
            }
            return super.onPlaybackResumption(mediaSession, controller)
        }

        @Suppress("DEPRECATION")
        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent
        ): Boolean {
            val event = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
            if (event != null && event.action == KeyEvent.ACTION_DOWN) {
                val p = session.player
                if (Store.earbudButtonMode == 0) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                            val dur = p.duration.coerceAtLeast(0L)
                            val pos = (p.currentPosition + 30_000L).let { if (dur > 0L) it.coerceAtMost(dur) else it }
                            p.seekTo(pos)
                            return true
                        }
                        KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                            val pos = (p.currentPosition - 10_000L).coerceAtLeast(0L)
                            p.seekTo(pos)
                            return true
                        }
                    }
                } else {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_NEXT -> {
                            if (p.hasNextMediaItem()) {
                                p.seekToNextMediaItem()
                                return true
                            }
                        }
                        KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                            if (p.hasPreviousMediaItem()) {
                                p.seekToPreviousMediaItem()
                                return true
                            }
                        }
                    }
                }
            }
            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }
    }

    private fun saveQueue() {
        val from = player.currentMediaItemIndex
        Store.saveQueue(
            (from until player.mediaItemCount).take(50)
                .mapNotNull { PlayerHolder.episodes[player.getMediaItemAt(it).mediaId] }
        )
    }

    private fun restoreQueue() {
        val queue = Store.loadQueue()
        val first = queue.firstOrNull() ?: return
        val saved = Store.getPos(first.audioUrl)
        val start = if (saved > 0L) saved else Store.effectiveSkipIntroSeconds(first) * 1000L
        player.setMediaItems(queue.map { PlayerHolder.buildMediaItem(it) }, 0, start)
        lastMediaId = first.audioUrl
        applyEpisodeSpeed(first)
    }

    private val playerListener = object : Player.Listener {
        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) saveQueue()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                oldPosition.mediaItem?.mediaId
                    ?.let { PlayerHolder.episodes[it] }
                    ?.let { Store.setPlayed(it, true) }
            } else if (reason == Player.DISCONTINUITY_REASON_SEEK &&
                oldPosition.mediaItemIndex == newPosition.mediaItemIndex
            ) {
                saveCurrentPosition()
            } else if (oldPosition.mediaItem?.mediaId != newPosition.mediaItem?.mediaId) {
                val old = oldPosition.mediaItem?.mediaId?.let { PlayerHolder.episodes[it] }
                if (old != null && oldPosition.positionMs > 0 && !Store.isPlayed(old)) {
                    Store.setPos(old.audioUrl, oldPosition.positionMs)
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && sleepEndOfEpisode) {
                player.currentMediaItem?.mediaId
                    ?.let { PlayerHolder.episodes[it] }
                    ?.let { Store.setPlayed(it, true) }
                sleepEndOfEpisode = false
                player.setPauseAtEndOfMediaItems(false)
                notifyWidgets()
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) startTicker() else stopTicker()
            applyAudioEffects()
            if (!isPlaying) saveCurrentPosition()
            notifyWidgets()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            saveQueue()
            // Streaming needs the Wi-Fi lock; local files do not
            mediaItem?.localConfiguration?.uri?.scheme?.let { sc ->
                player.setWakeMode(
                    if (sc == "http" || sc == "https") C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL
                )
            }
            val prevId = lastMediaId
            lastMediaId = mediaItem?.mediaId
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && prevId == lastMediaId) return
            lastObservedPosMs = 0L
            val ep = mediaItem?.mediaId?.let { PlayerHolder.episodes[it] } ?: Store.lastEpisode

            if (ep != null) {
                Store.saveLastEpisode(ep)
                Store.recordHistory(ep, completed = false)
                applyEpisodeSpeed(ep)
                outroSkippedForUrl = null

                val savedPos = Store.getPos(ep.audioUrl)
                val introMs = Store.effectiveSkipIntroSeconds(ep) * 1000L
                val targetPos = if (savedPos > 0L) savedPos else if (introMs > 0L) introMs else 0L
                if (targetPos > 0L && abs(player.currentPosition - targetPos) > 1000L) {
                    player.seekTo(targetPos)
                }
            }

            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && !Store.continuousPlayback && prevId != null) {
                player.pause()
            }

            notifyWidgets()
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_READY) {
                applyAudioEffects()
            }
            if (state == Player.STATE_ENDED) {
                val ep = player.currentMediaItem?.mediaId?.let { PlayerHolder.episodes[it] } ?: Store.lastEpisode
                ep?.let {
                    Store.setPlayed(it, true)
                    Store.setPos(it.audioUrl, 0L)
                }

                if (sleepEndOfEpisode) {
                    sleepEndOfEpisode = false
                    player.setPauseAtEndOfMediaItems(false)
                }
            }
            notifyWidgets()
        }
    }

    override fun onCreate() {
        super.onCreate()
        Store.init(applicationContext)
        resetSleepState()

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                180_000,
                180_000,
                2_500,
                5_000
            )
            .build()

        player = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        PlayerHolder.bindPlayer(player)
        restoreQueue()
        player.addListener(playerListener)

        serviceScope.launch {
            snapshotFlow { Store.skipSilence to Store.volumeBoost }.collect { applyAudioEffects() }
        }

        val builder = MediaLibrarySession.Builder(this, player, CustomCallback())
            .setId(SESSION_ID)

        // Tapping the media notification opens the full player
        builder.setSessionActivity(
            PendingIntent.getActivity(
                this, 0, MainActivity.openPlayerIntent(this),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        session = builder.build()
        if (player.isPlaying) startTicker()
    }

    private var tickJob: Job? = null
    private var tick = 0

    private fun isScreenOn(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true

    // The 1-second housekeeping loop only runs while audio is actually playing
    private fun startTicker() {
        if (tickJob?.isActive == true) return
        tickJob = serviceScope.launch {
            while (isActive) {
                delay(1000)
                if (::player.isInitialized && player.isPlaying) {
                    tick++
                    // Persist every 5 s (pause/seek/destroy also save), not every second
                    if (tick % 5 == 0) saveCurrentPosition()
                    val ep = player.currentMediaItem?.mediaId?.let { PlayerHolder.episodes[it] } ?: Store.lastEpisode
                    if (ep != null) {
                        val dur = player.duration
                        val curPos = player.currentPosition
                        val jumpedForward = curPos - lastObservedPosMs > 5_000L
                        lastObservedPosMs = curPos
                        val outroMs = Store.effectiveSkipOutroSeconds(ep) * 1000L
                        if (!jumpedForward && outroMs > 0L && dur > outroMs) {
                            val remaining = dur - curPos
                            if (remaining in 1..outroMs && outroSkippedForUrl != ep.audioUrl) {
                                outroSkippedForUrl = ep.audioUrl
                                val stop = sleepEndOfEpisode
                                if (!stop && Store.continuousPlayback && player.hasNextMediaItem()) {
                                    player.seekToNextMediaItem()
                                } else {
                                    player.pause()
                                    player.seekTo(dur)
                                }
                                if (stop) {
                                    sleepEndOfEpisode = false
                                    player.setPauseAtEndOfMediaItems(false)
                                    notifyWidgets()
                                }
                                Store.setPlayed(ep, true)
                            }
                        }
                    }
                    // Widgets refresh on state changes; progress only every 15 s
                    if (tick % 15 == 0 && isScreenOn()) notifyWidgets()
                }
            }
        }
    }

    private fun stopTicker() {
        tickJob?.cancel()
        tickJob = null
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!::player.isInitialized || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        saveCurrentPosition()
        unregisterShakeListener()
        resetSleepState()
        serviceScope.cancel()
        try {
            loudnessEnhancer?.release()
            loudnessEnhancer = null
        } catch (_: Exception) {
        }
        val boundPlayer = if (::player.isInitialized) player else null
        PlayerHolder.unbindPlayer(boundPlayer)
        if (boundPlayer != null) {
            boundPlayer.removeListener(playerListener)
            boundPlayer.release()
        }
        session?.release()
        session = null
        super.onDestroy()
    }
}