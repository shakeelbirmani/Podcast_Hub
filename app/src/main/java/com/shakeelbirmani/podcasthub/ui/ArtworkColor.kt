package com.shakeelbirmani.podcasthub.ui

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import com.shakeelbirmani.podcasthub.ui.theme.Sky
import androidx.palette.graphics.Palette
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.shakeelbirmani.podcasthub.ui.theme.Violet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

private val artworkColors = ConcurrentHashMap<String, Pair<Int, Int>>()

// Darkens a colour until white text and icons are easy to read on it
fun readable(color: Color): Color {
    var c = color
    while (c.luminance() > 0.18f) c = lerp(c, Color.Black, 0.1f)
    return c
}

fun cachedArtworkColors(url: String?): Pair<Color, Color>? =
    url?.let { artworkColors[it] }?.let { readable(Color(it.first)) to readable(Color(it.second)) }

// The main colour of the cover plus a second, clearly different one
private fun pickColors(palette: Palette): Pair<Int, Int>? {
    val main = palette.vibrantSwatch ?: palette.dominantSwatch ?: return null
    val biggest = palette.swatches.maxOfOrNull { it.population } ?: 0
    val other = palette.swatches
        .filter { it.population >= biggest / 20 && it.hsl[1] > 0.2f }
        .sortedByDescending { it.population }
        .firstOrNull {
            val gap = kotlin.math.abs(it.hsl[0] - main.hsl[0])
            minOf(gap, 360f - gap) >= 30f
        }
    if (other != null) return main.rgb to other.rgb

    // Only one colour on the cover: shift its shade so the gradient still shows
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(main.rgb, hsv)
    hsv[0] = (hsv[0] + 35f) % 360f
    hsv[2] = hsv[2] * 0.65f
    return main.rgb to android.graphics.Color.HSVToColor(hsv)
}

/** Shared by the player and the wide widget so they always match */
suspend fun loadArtworkColors(context: Context, url: String): Pair<Color, Color>? {
    cachedArtworkColors(url)?.let { return it }
    try {
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(128)
            .allowHardware(false) // Palette needs to read the pixels
            .build()
        val result = context.imageLoader.execute(request) as? SuccessResult ?: return null
        val bitmap = (result.drawable as? BitmapDrawable)?.bitmap ?: return null
        val colors = withContext(Dispatchers.Default) { pickColors(Palette.from(bitmap).generate()) } ?: return null
        artworkColors[url] = colors
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
    }
    return cachedArtworkColors(url)
}

/** Two colours from the cover, or the theme accent if there is no usable artwork */
@Composable
fun rememberArtworkColors(url: String?): Pair<Color, Color> {
    val context = LocalContext.current.applicationContext
    val fallback = readable(Violet) to readable(Sky)
    val found by produceState(cachedArtworkColors(url), url) {
        value = cachedArtworkColors(url)
        if (value == null && !url.isNullOrBlank()) value = loadArtworkColors(context, url)
    }
    val target = found ?: fallback
    val first by animateColorAsState(target.first, tween(400), label = "artworkFirst")
    val second by animateColorAsState(target.second, tween(400), label = "artworkSecond")
    return first to second
}