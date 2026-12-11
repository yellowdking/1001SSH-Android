package com.gravityssh.app.shared.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

fun buildColorScheme(skin: AgSkin): ColorScheme {
    val p = skin.palette()
    return lightColorScheme(
        primary = p.accent,
        onPrimary = Color.White,
        primaryContainer = p.accent.copy(alpha = 0.14f),
        onPrimaryContainer = p.accent,
        secondary = p.cyan,
        onSecondary = Color.White,
        secondaryContainer = p.cyan.copy(alpha = 0.14f),
        onSecondaryContainer = p.cyan,
        tertiary = p.violet,
        onTertiary = Color.White,
        background = p.bg,
        onBackground = p.text,
        surface = p.surface,
        onSurface = p.text,
        surfaceVariant = p.panel,
        onSurfaceVariant = p.muted,
        surfaceContainerLowest = p.panel,
        surfaceContainerLow = p.elevated,
        surfaceContainer = p.surface,
        surfaceContainerHigh = p.hover,
        surfaceContainerHighest = p.hover,
        surfaceTint = p.accent,
        outline = p.border,
        outlineVariant = p.borderLight,
        error = p.danger,
        onError = Color.White,
        errorContainer = p.danger.copy(alpha = 0.12f),
        onErrorContainer = p.danger
    )
}

@Composable
fun GravitySshTheme(
    skin: AgSkin = AgThemeState.currentSkin,
    content: @Composable () -> Unit
) {
    val colorScheme = remember(skin) { buildColorScheme(skin) }
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context.findThemeActivity() ?: return@SideEffect
            val window = activity.window
            val palette = skin.palette()
            @Suppress("DEPRECATION")
            window.statusBarColor = palette.bg.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = palette.surface.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = true
            controller.isAppearanceLightNavigationBars = true
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = GravityTypography,
        content = content
    )
}

private tailrec fun Context.findThemeActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findThemeActivity()
    else -> null
}
