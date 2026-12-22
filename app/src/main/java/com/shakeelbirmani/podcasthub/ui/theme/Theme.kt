package com.shakeelbirmani.podcasthub.ui.theme

import android.app.Activity
import android.graphics.drawable.ColorDrawable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.shakeelbirmani.podcasthub.data.Store

data class Accent(val name: String, val start: Color, val end: Color)

val Accents = listOf(
    Accent("Ocean", Color(0xFF7B5CF0), Color(0xFF3FA9F5)),
    Accent("Sunset", Color(0xFFFF6B9D), Color(0xFFFFA24C)),
    Accent("Forest", Color(0xFF11998E), Color(0xFF38C172)),
    Accent("Berry", Color(0xFFB721FF), Color(0xFF21A1FD)),
    Accent("Midnight", Color(0xFF3A4A6B), Color(0xFF1F2A44)),
    Accent("Rose", Color(0xFFE0446E), Color(0xFFFF8FA3)),
    Accent("Teal", Color(0xFF00897B), Color(0xFF26C6DA)),
    Accent("Amber", Color(0xFFE08600), Color(0xFFFFC107)),
    Accent("Crimson", Color(0xFFD32F2F), Color(0xFFFF7043)),
    Accent("Graphite", Color(0xFF546E7A), Color(0xFF90A4AE))
)

private val currentAccent: Accent
    get() = Accents[Store.accent.coerceIn(0, Accents.lastIndex)]

val Violet: Color get() = currentAccent.start
val Sky: Color get() = currentAccent.end
val Pink = Color(0xFFFF6B9D)
val Orange = Color(0xFFFFA24C)

val MainGradient: Brush get() = Brush.linearGradient(listOf(Violet, Sky))
val WarmGradient = Brush.linearGradient(listOf(Pink, Orange))

@Composable
private fun smooth(color: Color): Color =
    animateColorAsState(color, tween(400), label = "themeColor").value

@Composable
fun PodcastHubTheme(content: @Composable () -> Unit) {
    val mode = Store.themeMode
    val dark = when (mode) {
        1, 4 -> false
        2, 3 -> true
        else -> isSystemInDarkTheme()
    }

    val target = when {
        mode == 3 -> darkColorScheme( // Dim blue
            primary = lerp(Violet, Color.White, 0.35f),
            background = Color(0xFF121826),
            surface = Color(0xFF1B2335),
            surfaceVariant = Color(0xFF2A344A),
            surfaceContainer = Color(0xFF1B2335),
            surfaceContainerHigh = Color(0xFF222B40)
        )
        mode == 4 -> lightColorScheme( // Sepia
            primary = Violet,
            background = Color(0xFFF6EEDD),
            surface = Color(0xFFFFF8EA),
            surfaceVariant = Color(0xFFEADFC6),
            surfaceContainer = Color(0xFFFFF8EA),
            surfaceContainerHigh = Color(0xFFF3E9D3),
            onBackground = Color(0xFF3E3226),
            onSurface = Color(0xFF3E3226)
        )
        dark -> darkColorScheme(
            primary = lerp(Violet, Color.White, 0.35f),
            background = Color(0xFF000000),
            surface = Color(0xFF1C1C1E),
            surfaceVariant = Color(0xFF2A2A2D)
        )
        else -> lightColorScheme(
            primary = Violet,
            background = Color(0xFFF2F3F8),
            surface = Color.White,
            surfaceVariant = Color(0xFFE9EAF2)
        )
    }

    // Cross-fade the main colors when the theme or accent changes
    val colors = target.copy(
        primary = smooth(target.primary),
        background = smooth(target.background),
        surface = smooth(target.surface),
        surfaceVariant = smooth(target.surfaceVariant),
        onBackground = smooth(target.onBackground),
        onSurface = smooth(target.onSurface),
        primaryContainer = lerp(target.primary, target.background, 0.75f),
        onPrimaryContainer = target.onSurface,
        secondaryContainer = lerp(target.primary, target.background, 0.75f),
        onSecondaryContainer = target.onSurface,
        onPrimary = if (dark) Color.Black else Color.White
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                // the window behind Compose now matches the app theme: no white flashes
                window.setBackgroundDrawable(ColorDrawable(colors.background.toArgb()))
                val c = WindowCompat.getInsetsController(window, view)
                c.isAppearanceLightStatusBars = !dark
                c.isAppearanceLightNavigationBars = !dark
            }
        }
    }

    MaterialTheme(colorScheme = colors) {
        // Without a Surface, Compose text and icons default to black.
        CompositionLocalProvider(LocalContentColor provides colors.onBackground, content = content)
    }
}