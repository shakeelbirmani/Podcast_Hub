package com.shakeelbirmani.podcasthub.widget

import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import androidx.compose.ui.graphics.toArgb
import com.shakeelbirmani.podcasthub.ui.theme.Accents
import com.shakeelbirmani.podcasthub.MainActivity
import kotlin.concurrent.thread
import java.net.URL
import java.io.File
import android.os.Looper
import android.os.Handler
import android.graphics.Rect
import android.graphics.Paint
import android.graphics.Canvas
import android.graphics.BitmapFactory
import android.graphics.Bitmap
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.shakeelbirmani.podcasthub.R
import com.shakeelbirmani.podcasthub.data.Store
import com.shakeelbirmani.podcasthub.player.PlaybackService
import com.shakeelbirmani.podcasthub.player.PlayerHolder

class PodcastPlayPauseWidgetProvider : AppWidgetProvider() {

    companion object {
        private const val SIZE = 300
        const val ACTION_TOGGLE = "com.shakeelbirmani.podcasthub.ACTION_WIDGET_TOGGLE"
        const val ACTION_REWIND = "com.shakeelbirmani.podcasthub.ACTION_WIDGET_REWIND"
        const val ACTION_FORWARD = "com.shakeelbirmani.podcasthub.ACTION_WIDGET_FORWARD"

        fun notifyWidgetChanged(context: Context) {
            val appCtx = context.applicationContext
            val mgr = AppWidgetManager.getInstance(appCtx)
            val ids = mgr.getAppWidgetIds(ComponentName(appCtx, PodcastPlayPauseWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                val intent = Intent(appCtx, PodcastPlayPauseWidgetProvider::class.java).apply {
                    action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                }
                appCtx.sendBroadcast(intent)
            }
        }

        internal fun updateAllWidgets(context: Context, mgr: AppWidgetManager, ids: IntArray) {
            val appCtx = context.applicationContext
            Store.init(appCtx)
            val player = PlayerHolder.get(appCtx)
            val isPlaying = player?.isPlaying == true
            val art = artUrl(appCtx)?.let { cachedArt(appCtx, it) }

            for (id in ids) {
                val views = RemoteViews(appCtx.packageName, R.layout.widget_1x1)
                views.setImageViewResource(
                    R.id.widget_play_pause,
                    if (isPlaying) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
                )

                val toggleIntent = Intent(appCtx, PodcastPlayPauseWidgetProvider::class.java).apply {
                    action = ACTION_TOGGLE
                }
                val togglePi = PendingIntent.getBroadcast(
                    appCtx, 101, toggleIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                views.setOnClickPendingIntent(R.id.widget_play_pause, togglePi)

                // Tapping the widget (outside the button) opens the full player
                val launchPi = PendingIntent.getActivity(
                    appCtx, 100, MainActivity.openPlayerIntent(appCtx),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                views.setOnClickPendingIntent(R.id.widget_bg, launchPi)

                // Draw in the widget's own shape, so there is no empty space and no zooming
                val (width, height) = bitmapSize(appCtx, mgr, id)
                views.setImageViewBitmap(R.id.widget_bg, squircle(art, width, height))

                mgr.updateAppWidget(id, views)
            }
        }

        // Current episode, or the last one played when the player is empty
        private fun artUrl(context: Context): String? {
            val id = PlayerHolder.get(context)?.currentMediaItem?.mediaId
            val episode = id?.let { PlayerHolder.episodes[it] } ?: Store.lastEpisode
            // Channel banner first, the episode's own cover only if the channel has none
            val channelArt = episode?.let { Store.findPodcast(it)?.artworkUrl600 }
            return (channelArt ?: episode?.image)?.takeIf { it.isNotBlank() }
        }

        // Superellipse (squircle): rounder than a plain rounded square, like iOS icons
        private fun squirclePath(width: Float, height: Float): Path {
            val path = Path()
            val halfW = width / 2f
            val halfH = height / 2f
            val steps = 160
            for (i in 0..steps) {
                val t = 2.0 * Math.PI * i / steps
                val c = Math.cos(t)
                val s = Math.sin(t)
                val x = halfW + halfW * Math.signum(c) * Math.pow(Math.abs(c), 2.0 / 5.0)
                val y = halfH + halfH * Math.signum(s) * Math.pow(Math.abs(s), 2.0 / 5.0)
                if (i == 0) path.moveTo(x.toFloat(), y.toFloat()) else path.lineTo(x.toFloat(), y.toFloat())
            }
            path.close()
            return path
        }

        // Pixel size matching the widget's current shape on the home screen
        private fun bitmapSize(context: Context, mgr: AppWidgetManager, id: Int): Pair<Int, Int> {
            val options = mgr.getAppWidgetOptions(id)
            val portrait = context.resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE
            val w = options.getInt(
                if (portrait) AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH
            )
            val h = options.getInt(
                if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
            )
            if (w <= 0 || h <= 0) return SIZE to SIZE
            val ratio = (h.toFloat() / w).coerceIn(0.5f, 2f)
            return if (ratio >= 1f) SIZE to (SIZE * ratio).toInt() else (SIZE / ratio).toInt() to SIZE
        }

        // Whole cover in the middle, a blurred copy of it behind, all inside a squircle.
        // Until a cover is loaded it shows the app's accent gradient.
        private fun squircle(art: Bitmap?, width: Int, height: Int): Bitmap {
            val content = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(content)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            if (art != null) {
                // Shrinking and enlarging again gives a soft blur on every Android version
                val tiny = Bitmap.createScaledBitmap(art, 12, 12, true)
                val soft = Bitmap.createScaledBitmap(tiny, 48, 48, true)
                val fill = maxOf(width, height)
                val x = (width - fill) / 2
                val y = (height - fill) / 2
                canvas.drawBitmap(soft, null, Rect(x, y, x + fill, y + fill), paint)
                canvas.drawColor(Color.argb(60, 0, 0, 0))

                val scale = minOf(width.toFloat() / art.width, height.toFloat() / art.height)
                val w = (art.width * scale).toInt()
                val h = (art.height * scale).toInt()
                val left = (width - w) / 2
                val top = (height - h) / 2
                canvas.drawBitmap(art, null, Rect(left, top, left + w, top + h), paint)
            } else {
                val accent = Accents[Store.accent.coerceIn(0, Accents.lastIndex)].start.toArgb()
                val dark = Color.rgb(
                    (Color.red(accent) * 0.45f).toInt(),
                    (Color.green(accent) * 0.45f).toInt(),
                    (Color.blue(accent) * 0.45f).toInt()
                )
                paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), accent, dark, Shader.TileMode.CLAMP)
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            }

            val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val outCanvas = Canvas(out)
            val mask = Paint(Paint.ANTI_ALIAS_FLAG)
            outCanvas.drawPath(squirclePath(width.toFloat(), height.toFloat()), mask)
            mask.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            outCanvas.drawBitmap(content, 0f, 0f, mask)
            return out
        }

        private fun artFile(context: Context, url: String) =
            File(context.cacheDir, "widget_art_full_" + Integer.toHexString(url.hashCode()) + ".png")

        // Saved on disk so the art is there instantly and also works offline
        @Volatile private var memUrl: String? = null
        @Volatile private var memBitmap: Bitmap? = null

        private fun cachedArt(context: Context, url: String): Bitmap? {
            if (memUrl == url) memBitmap?.let { return it }
            val bmp = artFile(context, url).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
            if (bmp != null) {
                memUrl = url
                memBitmap = bmp
            }
            return bmp
        }

        private fun downloadArt(context: Context, url: String): Boolean = try {
            val connection = URL(url).openConnection()
            connection.connectTimeout = 4_000
            connection.readTimeout = 4_000
            connection.setRequestProperty("User-Agent", "PodcastHub/1.0")
            val bytes = connection.getInputStream().use { it.readBytes() }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)!!

            // Keep the whole cover, only made smaller
            val scale = SIZE.toFloat() / maxOf(source.width, source.height)
            val out = Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1),
                true
            )
            artFile(context, url).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAllWidgets(context, appWidgetManager, appWidgetIds)

        val appCtx = context.applicationContext
        val url = artUrl(appCtx) ?: return
        if (artFile(appCtx, url).exists()) return
        val pending = goAsync()
        thread {
            val loaded = downloadArt(appCtx, url)
            Handler(Looper.getMainLooper()).post {
                if (loaded) updateAllWidgets(appCtx, appWidgetManager, appWidgetIds)
                pending.finish()
            }
        }
    }

    // Redraw when the launcher changes the widget's size
    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        updateAllWidgets(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val appCtx = context.applicationContext
        Store.init(appCtx)

        when (intent.action) {
            ACTION_TOGGLE -> {
                PlayerHolder.ensureLoadedAndPlay(appCtx)
                notifyWidgetChanged(appCtx)
            }
        }
    }
}