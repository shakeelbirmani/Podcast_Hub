package com.shakeelbirmani.podcasthub.player

import android.app.Application
import android.content.ComponentName
import android.os.Bundle
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.shakeelbirmani.podcasthub.data.Episode
import com.shakeelbirmani.podcasthub.data.Store
import com.shakeelbirmani.podcasthub.widget.PodcastPlayPauseWidgetProvider
import com.shakeelbirmani.podcasthub.widget.PodcastRichWidgetProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class PlayerViewModel(app: Application) : AndroidViewModel(app) {
    private val controllerFuture = MediaController.Builder(
        app, SessionToken(app, ComponentName(app, PlaybackService::class.java))
    ).buildAsync()

    private var activeController: MediaController? = null
    @Volatile
    private var isCleared = false

    var current by mutableStateOf<Episode?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var isBuffering by mutableStateOf(false)
        private set
    var playerError by mutableStateOf<String?>(null)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var bufferedPosition by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(0L)
        private set
    var speed by mutableFloatStateOf(1f)
        private set

    val upNext = mutableStateListOf<Episode>()

    val sleepLeft: Long
        get() = PlaybackService.sleepLeft

    val sleepDurationMs: Long
        get() = PlaybackService.sleepDurationMs

    val sleepEndOfEpisode: Boolean
        get() = PlaybackService.sleepEndOfEpisode

    private fun notifyAllWidgets() {
        val ctx = getApplication<Application>()
        PodcastPlayPauseWidgetProvider.notifyWidgetChanged(ctx)
        PodcastRichWidgetProvider.notifyWidgetChanged(ctx)
    }

    private var uiVisible = false
    private var pollJob: Job? = null

    /** Called by MainActivity onStart/onStop so we only poll while the UI is on screen. */
    fun setUiVisible(visible: Boolean) {
        if (uiVisible == visible) return
        uiVisible = visible
        if (visible) activeController?.let { syncStateFromController(it) }
        updatePolling()
    }

    private fun updatePolling() {
        val c = activeController
        val needed = uiVisible && !isCleared && c != null &&
                (c.isPlaying || c.playbackState == Player.STATE_BUFFERING)
        if (!needed) {
            pollJob?.cancel()
            pollJob = null
            return
        }
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch {
            while (isActive) {
                val ctl = activeController
                if (ctl != null && ctl.mediaItemCount > 0) {
                    bufferedPosition = ctl.bufferedPosition.coerceAtLeast(0L)
                    if (ctl.isPlaying) {
                        position = ctl.currentPosition.coerceAtLeast(0L)
                        val d = ctl.duration
                        if (d > 0) duration = d
                        isPlaying = true
                    }
                }
                delay(250L)
            }
        }
    }

    private fun syncStateFromController(c: MediaController) {
        isPlaying = c.isPlaying
        isBuffering = c.playbackState == Player.STATE_BUFFERING
        position = c.currentPosition.coerceAtLeast(0L)
        bufferedPosition = c.bufferedPosition.coerceAtLeast(0L)
        duration = if (c.duration > 0) c.duration else 0L
        speed = c.playbackParameters.speed

        val mediaId = c.currentMediaItem?.mediaId
        current = mediaId?.let { PlayerHolder.episodes[it] } ?: Store.lastEpisode

        val currentIdx = c.currentMediaItemIndex
        val synced = ArrayList<Episode>()
        for (i in (currentIdx + 1) until c.mediaItemCount) {
            val id = c.getMediaItemAt(i).mediaId
            PlayerHolder.episodes[id]?.let { synced.add(it) }
        }
        upNext.clear()
        upNext.addAll(synced)
        updatePolling()
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
            if (playing) {
                isBuffering = false
                playerError = null
            }
            activeController?.let { syncStateFromController(it) }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            activeController?.let { syncStateFromController(it) }
        }

        override fun onPlaybackParametersChanged(p: androidx.media3.common.PlaybackParameters) {
            speed = p.speed
        }

        override fun onPlaybackStateChanged(state: Int) {
            isBuffering = state == Player.STATE_BUFFERING
            if (state == Player.STATE_READY || state == Player.STATE_ENDED) {
                isBuffering = false
            }
            activeController?.let { syncStateFromController(it) }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int
        ) {
            activeController?.let { position = it.currentPosition.coerceAtLeast(0L) }
        }

        override fun onPlayerError(error: PlaybackException) {
            isBuffering = false
            playerError = error.localizedMessage ?: "Playback error. Check your network connection."
        }
    }

    init {
        controllerFuture.addListener({
            if (isCleared) return@addListener
            try {
                val c = controllerFuture.get()
                if (isCleared) {
                    c.release()
                    return@addListener
                }
                activeController = c
                c.addListener(listener)
                syncStateFromController(c)
                Log.d("PodcastHub", "MediaController connected to PlaybackService")
            } catch (e: Exception) {
                Log.e("PodcastHub", "MediaController connection failed", e)
            }
        }, ContextCompat.getMainExecutor(app))

    }

    fun play(e: Episode) {
        playerError = null
        val c = activeController
        PlayerHolder.episodes[e.audioUrl] = e
        Store.saveLastEpisode(e)

        if (c == null) {
            PlayerHolder.ensureLoadedAndPlay(getApplication())
            return
        }

        if (current?.audioUrl == e.audioUrl && c.mediaItemCount > 0) {
            if (c.playbackState == Player.STATE_IDLE) {
                isBuffering = true
                c.prepare()
                c.play()
                return
            }
            if (c.playbackState == Player.STATE_ENDED) {
                isBuffering = true
                c.seekTo(0L)
                c.play()
                return
            }
            toggle()
            return
        }

        isBuffering = true
        outroSkippedForUrl = null
        val savedPos = Store.getPos(e.audioUrl)
        val introMs = Store.effectiveSkipIntroSeconds(e) * 1000L
        val startPos = if (savedPos > 0L) savedPos else if (introMs > 0L) introMs else 0L

        val queuedCopies = upNext.filter { it.audioUrl != e.audioUrl }
        val items = buildList {
            add(PlayerHolder.buildMediaItem(e))
            for (q in queuedCopies) add(PlayerHolder.buildMediaItem(q))
        }

        c.setMediaItems(items, 0, startPos)
        c.prepare()
        c.play()
        current = e
        notifyAllWidgets()
    }

    private var outroSkippedForUrl: String? = null

    fun addToQueue(e: Episode) {
        PlayerHolder.episodes[e.audioUrl] = e
        val c = activeController ?: return

        if (c.mediaItemCount == 0) {
            val last = Store.lastEpisode
            if (last != null && last.audioUrl != e.audioUrl) {
                val lastItem = PlayerHolder.buildMediaItem(last)
                val newItem = PlayerHolder.buildMediaItem(e)
                c.setMediaItems(listOf(lastItem, newItem), 0, Store.getPos(last.audioUrl))
                c.prepare()
                current = last
                syncStateFromController(c)
                Store.toast("Added to Up Next: ${e.title}")
                return
            }
            play(e)
            return
        }

        if (current?.audioUrl != e.audioUrl && upNext.none { it.audioUrl == e.audioUrl }) {
            c.addMediaItem(PlayerHolder.buildMediaItem(e))
            syncStateFromController(c)
            Store.toast("Added to Up Next: ${e.title}")
        }
    }

    fun removeFromQueue(index: Int) {
        val c = activeController ?: return
        if (index !in upNext.indices) return
        val targetUrl = upNext[index].audioUrl
        val startIdx = (c.currentMediaItemIndex + 1).coerceAtLeast(0)
        for (i in startIdx until c.mediaItemCount) {
            if (c.getMediaItemAt(i).mediaId == targetUrl) {
                c.removeMediaItem(i)
                break
            }
        }
        syncStateFromController(c)
    }

    fun clearQueue() {
        val c = activeController ?: return
        val keepUntil = (c.currentMediaItemIndex + 1).coerceAtLeast(1)
        if (c.mediaItemCount > keepUntil) {
            c.removeMediaItems(keepUntil, c.mediaItemCount)
        }
        upNext.clear()
    }

    fun toggle() {
        playerError = null
        val c = activeController ?: return
        if (c.isPlaying) {
            c.pause()
        } else {
            if (c.mediaItemCount == 0) {
                current?.let { ep -> play(ep) }
                return
            }
            if (c.playbackState == Player.STATE_IDLE) {
                isBuffering = true
                c.prepare()
                c.play()
                return
            }
            if (c.playbackState == Player.STATE_ENDED) {
                isBuffering = true
                c.seekTo(0L)
                c.play()
                return
            }
            isBuffering = true
            c.play()
        }
    }

    fun retry() {
        playerError = null
        current?.let { ep -> play(ep) }
    }

    fun seekToMs(targetMs: Long) {
        val c = activeController ?: return
        val maxDur = if (duration > 0) duration else Long.MAX_VALUE
        val target = targetMs.coerceIn(0L, maxDur)
        c.seekTo(target)
        position = target
        notifyAllWidgets()
    }

    fun seekBy(ms: Long) {
        val c = activeController ?: return
        seekToMs(c.currentPosition + ms)
    }

    fun seekToFraction(f: Float) {
        if (duration <= 0) return
        seekToMs((duration * f).toLong())
    }

    fun changeDefaultSpeed(s: Float) {
        Store.changeGlobalSpeed(s)
        Store.refreshSpeed()
    }

    fun changeSpeed(s: Float) {
        val c = activeController
        speed = s
        if (c != null) {
            val args = Bundle().apply { putFloat("speed", s) }
            c.sendCustomCommand(PlaybackService.CMD_SET_GLOBAL_SPEED, args)
        } else {
            Store.changeGlobalSpeed(s)
        }
    }

    fun setSleep(minutes: Int) {
        val c = activeController
        if (c != null) {
            val args = Bundle().apply { putInt("minutes", minutes) }
            c.sendCustomCommand(PlaybackService.CMD_SET_SLEEP, args)
        }
    }

    override fun onCleared() {
        isCleared = true
        activeController?.removeListener(listener)
        activeController = null
        MediaController.releaseFuture(controllerFuture)
        super.onCleared()
    }
}