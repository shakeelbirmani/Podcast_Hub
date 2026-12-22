package com.shakeelbirmani.podcasthub.player

import androidx.media3.common.Player
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.shakeelbirmani.podcasthub.data.Episode
import com.shakeelbirmani.podcasthub.data.Store
import java.util.concurrent.ConcurrentHashMap

object PlayerHolder {
    @Volatile
    private var activePlayer: ExoPlayer? = null
    val episodes = ConcurrentHashMap<String, Episode>()

    fun bindPlayer(p: ExoPlayer) {
        activePlayer = p
    }

    fun unbindPlayer(p: ExoPlayer? = null) {
        if (p == null || activePlayer === p) {
            activePlayer = null
        }
    }

    fun peek(): ExoPlayer? = activePlayer

    @OptIn(UnstableApi::class)
    fun get(ctx: Context): ExoPlayer? {
        Store.init(ctx.applicationContext)
        return activePlayer
    }

    fun buildMediaItem(e: Episode): MediaItem {
        episodes[e.audioUrl] = e
        val uri = Store.localUri(e) ?: Uri.parse(e.audioUrl)
        return MediaItem.Builder()
            .setMediaId(e.audioUrl)
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(e.title)
                    .setArtist(e.podcastTitle)
                    .setArtworkUri(e.image?.let { Uri.parse(it) })
                    .build()
            )
            .build()
    }

    @OptIn(UnstableApi::class)
    fun ensureLoadedAndPlay(ctx: Context) {
        val appCtx = ctx.applicationContext
        Store.init(appCtx)
        val p = activePlayer
        if (p == null) {
            // Service not running: send a Play media button so Media3 resumes the
            // last episode (onPlaybackResumption) and goes foreground itself
            if (Store.lastEpisode == null) return
            val play = Intent(Intent.ACTION_MEDIA_BUTTON)
                .setClass(appCtx, PlaybackService::class.java)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY))
            try {
                ContextCompat.startForegroundService(appCtx, play)
            } catch (_: Exception) {
            }
            return
        }
        if (p.isPlaying) {
            p.pause()
            return
        }
        if (p.mediaItemCount == 0) {
            val last = Store.lastEpisode ?: return
            val savedPos = Store.getPos(last.audioUrl)
            val introMs = Store.effectiveSkipIntroSeconds(last) * 1000L
            val startPos = if (savedPos == 0L && introMs > 0L) introMs else savedPos
            p.setMediaItem(buildMediaItem(last), startPos)
            p.prepare()
        }
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }
}
