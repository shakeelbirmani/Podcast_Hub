package com.shakeelbirmani.podcasthub.widget

import com.shakeelbirmani.podcasthub.MainActivity
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.os.Bundle
import androidx.compose.ui.graphics.toArgb
import com.shakeelbirmani.podcasthub.ui.theme.Accents
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.shakeelbirmani.podcasthub.ui.cachedArtworkColors
import com.shakeelbirmani.podcasthub.ui.loadArtworkColors
import com.shakeelbirmani.podcasthub.ui.readable
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import com.shakeelbirmani.podcasthub.R
import com.shakeelbirmani.podcasthub.data.Store
import com.shakeelbirmani.podcasthub.player.PlayerHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.LinkedHashMap

class PodcastRichWidgetProvider : AppWidgetProvider() {

    companion object {
        const val ACTION_RICH_TOGGLE = "com.shakeelbirmani.podcasthub.widget.RICH_TOGGLE"
        const val ACTION_RICH_REW = "com.shakeelbirmani.podcasthub.widget.RICH_REW"
        const val ACTION_RICH_FF = "com.shakeelbirmani.podcasthub.widget.RICH_FF"

        private val client = OkHttpClient()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val mainHandler = Handler(Looper.getMainLooper())
        private val artCache = object : LinkedHashMap<String, Bitmap>(12, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 12
        }

        // Avoid starting the same download twice and hammering a broken image URL
        private val inFlight = HashSet<String>()
        private val failedAt = HashMap<String, Long>()

        fun notifyWidgetChanged(context: Context) {
            mainHandler.post {
                val appCtx = context.applicationContext
                val mgr = AppWidgetManager.getInstance(appCtx)
                val cn = ComponentName(appCtx, PodcastRichWidgetProvider::class.java)
                val ids = mgr.getAppWidgetIds(cn)
                if (ids.isNotEmpty()) {
                    val provider = PodcastRichWidgetProvider()
                    for (id in ids) {
                        provider.updateAppWidget(appCtx, mgr, id)
                    }
                }
            }
        }

        private fun decodeSampledBitmap(bytes: ByteArray, reqWidth: Int = 200, reqHeight: Int = 200): Bitmap? {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            var sample = 1
            while (opts.outWidth / sample > reqWidth * 2 || opts.outHeight / sample > reqHeight * 2) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        }

        private fun getRoundedBitmap(src: Bitmap, cornerRadiusPx: Float = 28f): Bitmap {
            val output = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val rect = RectF(0f, 0f, src.width.toFloat(), src.height.toFloat())
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(src, 0f, 0f, paint)
            return output
        }
    }

    // Artwork colours, or the theme accent until they are known
    private fun playerColors(artUrl: String?): Pair<Int, Int> {
        val accent = Accents[Store.accent.coerceIn(0, Accents.lastIndex)]
        val colors = cachedArtworkColors(artUrl) ?: (readable(accent.start) to readable(accent.end))
        return colors.first.toArgb() to colors.second.toArgb()
    }

    // Same diagonal gradient as the full player
    private fun playerBackground(ctx: Context, appWidgetId: Int, colors: Pair<Int, Int>): Bitmap {
        val options = AppWidgetManager.getInstance(ctx).getAppWidgetOptions(appWidgetId)
        val wDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320).coerceIn(200, 500)
        val hDp = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 90).coerceIn(60, 200)
        val scale = ctx.resources.displayMetrics.density.coerceAtMost(2f)
        val w = (wDp * scale).toInt()
        val h = (hDp * scale).toInt()

        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val radius = 28f * scale
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val (first, second) = colors
        val end = Color.rgb(
            (Color.red(second) * 0.3f).toInt(),
            (Color.green(second) * 0.3f).toInt(),
            (Color.blue(second) * 0.3f).toInt()
        )
        paint.shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(first, second, end), null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, paint)
        return output
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        updateAppWidget(context.applicationContext, appWidgetManager, appWidgetId)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateAppWidget(context.applicationContext, appWidgetManager, id)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val appCtx = context.applicationContext
        when (intent.action) {
            ACTION_RICH_TOGGLE -> {
                mainHandler.post {
                    PlayerHolder.ensureLoadedAndPlay(appCtx)
                    notifyWidgetChanged(appCtx)
                    PodcastPlayPauseWidgetProvider.notifyWidgetChanged(appCtx)
                }
            }
            ACTION_RICH_REW -> {
                mainHandler.post {
                    val p = PlayerHolder.get(appCtx) ?: return@post
                    p.seekTo((p.currentPosition - 10_000L).coerceAtLeast(0L))
                    notifyWidgetChanged(appCtx)
                }
            }
            ACTION_RICH_FF -> {
                mainHandler.post {
                    val p = PlayerHolder.get(appCtx) ?: return@post
                    val dur = p.duration.coerceAtLeast(0L)
                    val target = (p.currentPosition + 30_000L).let { if (dur > 0L) it.coerceAtMost(dur) else it }
                    p.seekTo(target)
                    notifyWidgetChanged(appCtx)
                }
            }
        }
    }

    private fun actionPi(ctx: Context, action: String, reqCode: Int): PendingIntent {
        val intent = Intent(ctx, PodcastRichWidgetProvider::class.java).apply { this.action = action }
        return PendingIntent.getBroadcast(
            ctx,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildBaseViews(appCtx: Context, appWidgetId: Int): RemoteViews {
        Store.init(appCtx)
        val player = PlayerHolder.get(appCtx)
        val ep = player?.currentMediaItem?.mediaId?.let { PlayerHolder.episodes[it] } ?: Store.lastEpisode

        val views = RemoteViews(appCtx.packageName, R.layout.widget_4x1)
        views.setTextViewText(R.id.rich_title, ep?.title ?: "Podcast Hub")
        views.setTextViewText(R.id.rich_subtitle, ep?.podcastTitle ?: "Tap play to resume")
        views.setImageViewResource(
            R.id.rich_play_pause,
            if (player?.isPlaying == true) R.drawable.ic_widget_pause else R.drawable.ic_widget_play
        )
        val colors = playerColors(ep?.image)
        views.setInt(R.id.rich_play_pause, "setColorFilter", colors.first)
        views.setImageViewBitmap(R.id.rich_bg, playerBackground(appCtx, appWidgetId, colors))

        val dur = player?.duration ?: 0L
        val pos = if (player != null && player.mediaItemCount > 0) player.currentPosition else (ep?.let { Store.getPos(it.audioUrl) } ?: 0L)
        val pct = if (dur > 0L) ((pos * 100) / dur).toInt().coerceIn(0, 100) else 0
        views.setProgressBar(R.id.rich_progress, 100, pct, false)

        views.setOnClickPendingIntent(R.id.rich_play_pause, actionPi(appCtx, ACTION_RICH_TOGGLE, appWidgetId * 10 + 1))
        views.setOnClickPendingIntent(R.id.rich_rew, actionPi(appCtx, ACTION_RICH_REW, appWidgetId * 10 + 2))
        views.setOnClickPendingIntent(R.id.rich_ff, actionPi(appCtx, ACTION_RICH_FF, appWidgetId * 10 + 3))

        // Tapping the widget (outside its buttons) opens the full player
        val openPi = PendingIntent.getActivity(
            appCtx, appWidgetId * 10 + 4, MainActivity.openPlayerIntent(appCtx),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.rich_root, openPi)
        return views
    }

    fun updateAppWidget(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int) {
        val appCtx = context.applicationContext
        Store.init(appCtx)
        val player = PlayerHolder.get(appCtx)
        val ep = player?.currentMediaItem?.mediaId?.let { PlayerHolder.episodes[it] } ?: Store.lastEpisode
        val views = buildBaseViews(appCtx, appWidgetId)

        val artUrl = ep?.image
        if (!artUrl.isNullOrBlank()) {
            val cached = synchronized(artCache) { artCache[artUrl] }
            if (cached != null) {
                views.setImageViewBitmap(R.id.rich_art, cached)
                appWidgetManager.updateAppWidget(appWidgetId, views)
                return
            }
            appWidgetManager.updateAppWidget(appWidgetId, views)
            val skip = synchronized(artCache) {
                val failed = failedAt[artUrl]
                inFlight.contains(artUrl) ||
                        (failed != null && System.currentTimeMillis() - failed < 10 * 60_000L)
            }
            if (skip) return
            synchronized(artCache) { inFlight.add(artUrl) }
            scope.launch {
                var ok = false
                try {
                    val req = Request.Builder().url(artUrl).header("User-Agent", "PodcastHub/1.0").build()
                    client.newCall(req).execute().use { resp ->
                        val bytes = resp.body?.bytes() ?: return@launch
                        val rawBmp = decodeSampledBitmap(bytes, 200, 200) ?: return@launch
                        val bmp = getRoundedBitmap(rawBmp, 28f)
                        loadArtworkColors(appCtx, artUrl)
                        synchronized(artCache) { artCache[artUrl] = bmp }
                        ok = true
                        mainHandler.post {
                            val updatedViews = buildBaseViews(appCtx, appWidgetId)
                            updatedViews.setImageViewBitmap(R.id.rich_art, bmp)
                            appWidgetManager.updateAppWidget(appWidgetId, updatedViews)
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    synchronized(artCache) {
                        inFlight.remove(artUrl)
                        if (!ok) failedAt[artUrl] = System.currentTimeMillis()
                    }
                }
            }
        } else {
            views.setImageViewResource(R.id.rich_art, R.mipmap.ic_launcher)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }
}