package com.gravityssh.app.shared.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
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
    return if (skin.isLight) {
        val isGlass = skin.isGlass
        lightColorScheme(
            primary = p.accent,
            onPrimary = Color.White,
            primaryContainer = if (isGlass) Color(0x2E007AFF) else p.accent.copy(alpha = 0.14f),
            onPrimaryContainer = p.accent,
            secondary = p.cyan,
            onSecondary = Color.White,
            secondaryContainer = if (isGlass) Color(0x2832ADE6) else p.cyan.copy(alpha = 0.14f),
            onSecondaryContainer = p.cyan,
            tertiary = p.violet,
            onTertiary = Color.White,
            background = p.bg,
            onBackground = p.text,
            surface = p.surface,
            onSurface = p.text,
            surfaceVariant = p.panel,
            onSurfaceVariant = p.muted,
            surfaceContainerLowest = if (isGlass) p.panel else p.panel,
            surfaceContainerLow = if (isGlass) p.surface else p.elevated,
            surfaceContainer = if (isGlass) p.panel else p.surface,
            surfaceContainerHigh = if (isGlass) p.elevated else p.hover,
            surfaceContainerHighest = p.hover,
            surfaceTint = if (isGlass) Color.Transparent else p.accent,
            outline = p.border,
            outlineVariant = p.borderLight,
            error = p.danger,
            onError = Color.White,
            errorContainer = p.danger.copy(alpha = 0.12f),
            onErrorContainer = p.danger
        )
    } else {
        darkColorScheme(
            primary = p.accent,
            onPrimary = Color.White,
            primaryContainer = Color(0xFF25285A),
            onPrimaryContainer = p.accentLight,
            secondary = p.cyan,
            onSecondary = p.bg,
            secondaryContainer = Color(0xFF132C3D),
            onSecondaryContainer = p.cyan,
            tertiary = p.violet,
            onTertiary = Color.White,
            background = p.bg,
            onBackground = p.text,
            surface = p.surface,
            onSurface = p.text,
            surfaceVariant = p.panel,
            onSurfaceVariant = p.muted,
            surfaceContainerLowest = p.bg,
            surfaceContainerLow = p.surface,
            surfaceContainer = p.panel,
            surfaceContainerHigh = p.elevated,
            surfaceContainerHighest = p.hover,
            outline = p.border,
            outlineVariant = p.borderLight,
            error = p.danger,
            onError = Color.White,
            errorContainer = Color(0xFF3A161A),
            onErrorContainer = Color(0xFFFCA5A5)
        )
    }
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
            window.statusBarColor = if (skin.isGlass) Color.Transparent.toArgb() else palette.bg.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = if (skin.isGlass) Color.Transparent.toArgb() else palette.surface.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = skin.isLight
            controller.isAppearanceLightNavigationBars = skin.isLight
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
