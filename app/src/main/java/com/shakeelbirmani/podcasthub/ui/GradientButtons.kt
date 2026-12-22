package com.shakeelbirmani.podcasthub.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.shakeelbirmani.podcasthub.ui.theme.MainGradient
import com.shakeelbirmani.podcasthub.ui.theme.Sky
import com.shakeelbirmani.podcasthub.ui.theme.Violet

enum class ButtonLook { Filled, Tinted, Outlined }

// Slightly lightened so dark accents (like Midnight) still show on a black background
val accentBorder: BorderStroke
    get() = BorderStroke(1.5.dp, Brush.linearGradient(listOf(lerp(Violet, Color.White, 0.25f), lerp(Sky, Color.White, 0.25f))))

fun tintGradient(): Brush = Brush.linearGradient(listOf(Violet.copy(alpha = 0.28f), Sky.copy(alpha = 0.28f)))

/** Pill button in the accent gradient: filled, lightly tinted or outline only */
@Composable
fun GradientButton(
    onClick: () -> Unit,
    look: ButtonLook,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val fill = when (look) {
        ButtonLook.Filled -> Modifier.background(MainGradient)
        ButtonLook.Tinted -> Modifier.background(tintGradient())
        ButtonLook.Outlined -> Modifier
    }
    val textColor = when (look) {
        ButtonLook.Filled -> Color.White
        ButtonLook.Tinted -> MaterialTheme.colorScheme.onSurface
        ButtonLook.Outlined -> MaterialTheme.colorScheme.primary
    }
    Row(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .then(fill)
            .border(accentBorder, CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 40.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalContentColor provides textColor) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) { content() }
        }
    }
}

/** Background for a round 40dp button: grey with a thin border, gradient when active */
@Composable
fun Modifier.circleLook(active: Boolean): Modifier =
    if (active) clip(CircleShape).background(MainGradient).border(accentBorder, CircleShape)
    else clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceVariant)
        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f), CircleShape)

@Composable
fun CircleAction(onClick: () -> Unit, active: Boolean = false, content: @Composable () -> Unit) {
    Box(
        Modifier
            .padding(4.dp)
            .size(40.dp)
            .circleLook(active)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        CompositionLocalProvider(
            LocalContentColor provides if (active) Color.White else MaterialTheme.colorScheme.onSurface
        ) { content() }
    }
}