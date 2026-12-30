package com.ssh1001.app.shared.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

enum class AgSkin(
    val id: String,
    val label: String,
    val isLight: Boolean,
    val isGlass: Boolean
) {
    OBSIDIAN("obsidian", "暗夜", isLight = false, isGlass = false),
    DAYLIGHT("daylight", "浅色", isLight = true, isGlass = false);

    companion object {
        fun fromId(id: String?): AgSkin = when (id?.trim()?.lowercase()) {
            "daylight", "light", "minimal_light" -> DAYLIGHT
            else -> OBSIDIAN
        }
    }
}

data class AgPalette(
    val bg: Color,
    val surface: Color,
    val panel: Color,
    val elevated: Color,
    val hover: Color,
    val border: Color,
    val borderLight: Color,
    val inputBg: Color,
    val accent: Color,
    val accentLight: Color,
    val violet: Color,
    val cyan: Color,
    val text: Color,
    val muted: Color,
    val subtle: Color,
    val success: Color,
    val warning: Color,
    val danger: Color
)

private val ObsidianPalette = AgPalette(
    bg = Color(0xFF0D1117),
    surface = Color(0xFF10151E),
    panel = Color(0xFF151B27),
    elevated = Color(0xFF1B2332),
    hover = Color(0xFF222C3E),
    border = Color(0xFF20293A),
    borderLight = Color(0xFF303D56),
    inputBg = Color(0xFF0C1018),
    accent = Color(0xFF5B7CFA),
    accentLight = Color(0xFF7C96FC),
    violet = Color(0xFFA78BFA),
    cyan = Color(0xFF38BDF8),
    text = Color(0xFFE8EEF8),
    muted = Color(0xFF8D9AB0),
    subtle = Color(0xFF5E6C84),
    success = Color(0xFF34D399),
    warning = Color(0xFFFBBF24),
    danger = Color(0xFFFB7185)
)

private val DaylightPalette = AgPalette(
    bg = Color(0xFFF8FAFC),
    surface = Color(0xFFF3F5F9),
    panel = Color(0xFFFFFFFF),
    elevated = Color(0xFFF1F5F9),
    hover = Color(0xFFE5EBF4),
    border = Color(0xFFDAE2ED),
    borderLight = Color(0xFFC0CCDC),
    inputBg = Color(0xFFFFFFFF),
    accent = Color(0xFF3B63F6),
    accentLight = Color(0xFF5B7CFA),
    violet = Color(0xFF7C3AED),
    cyan = Color(0xFF0284C7),
    text = Color(0xFF0F172A),
    muted = Color(0xFF475569),
    subtle = Color(0xFF76859A),
    success = Color(0xFF059669),
    warning = Color(0xFFD97706),
    danger = Color(0xFFE11D48)
)

fun AgSkin.palette(): AgPalette = when (this) {
    AgSkin.OBSIDIAN -> ObsidianPalette
    AgSkin.DAYLIGHT -> DaylightPalette
}

object AgThemeState {
    var currentSkin by mutableStateOf(AgSkin.OBSIDIAN)

    val palette: AgPalette
        get() = currentSkin.palette()

    fun applySkin(id: String?) {
        currentSkin = AgSkin.fromId(id)
    }
}

val AgBg: Color get() = AgThemeState.palette.bg
val AgSurface: Color get() = AgThemeState.palette.surface
val AgPanel: Color get() = AgThemeState.palette.panel
val AgElevated: Color get() = AgThemeState.palette.elevated
val AgHover: Color get() = AgThemeState.palette.hover
val AgBorder: Color get() = AgThemeState.palette.border
val AgBorderLight: Color get() = AgThemeState.palette.borderLight
val AgInputBg: Color get() = AgThemeState.palette.inputBg

val AgAccent: Color get() = AgThemeState.palette.accent
val AgAccentLight: Color get() = AgThemeState.palette.accentLight
val AgViolet: Color get() = AgThemeState.palette.violet
val AgCyan: Color get() = AgThemeState.palette.cyan

val AgText: Color get() = AgThemeState.palette.text
val AgMuted: Color get() = AgThemeState.palette.muted
val AgSubtle: Color get() = AgThemeState.palette.subtle

val AgSuccess: Color get() = AgThemeState.palette.success
val AgWarning: Color get() = AgThemeState.palette.warning
val AgDanger: Color get() = AgThemeState.palette.danger

val ServerColorOptions = listOf(
    "#5B7CFA", "#38BDF8", "#34D399", "#FBBF24",
    "#FB7185", "#A78BFA", "#22D3EE", "#4F46E5"
)

fun parseHexColor(hex: String?, fallback: Color = AgAccent): Color {
    if (hex.isNullOrBlank()) return fallback
    return runCatching {
        val cleaned = hex.trim().removePrefix("#")
        when (cleaned.length) {
            6 -> Color(("FF$cleaned").toLong(16))
            8 -> Color(cleaned.toLong(16))
            else -> fallback
        }
    }.getOrDefault(fallback)
}
