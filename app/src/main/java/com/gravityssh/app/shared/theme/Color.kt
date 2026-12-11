package com.gravityssh.app.shared.theme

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
    JADE_ICE("jade_ice", "如玉似冰", isLight = true, isGlass = false);

    companion object {
        fun fromId(@Suppress("UNUSED_PARAMETER") id: String?): AgSkin = JADE_ICE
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

private val JadeIcePalette = AgPalette(
    bg = Color(0xFFC6D0D2),
    surface = Color(0xFFBAC5C8),
    panel = Color(0xFFD2DBDD),
    elevated = Color(0xFFDBE3E5),
    hover = Color(0xFFB0BDC0),
    border = Color(0xFFA0B0B4),
    borderLight = Color(0xFF86999E),
    inputBg = Color(0xFFC9D3D5),
    accent = Color(0xFF1A6E72),
    accentLight = Color(0xFF267E86),
    violet = Color(0xFF4B5E94),
    cyan = Color(0xFF1E5C8A),
    text = Color(0xFF132024),
    muted = Color(0xFF3E5258),
    subtle = Color(0xFF5B7076),
    success = Color(0xFF166E54),
    warning = Color(0xFF9E5610),
    danger = Color(0xFFB82334)
)

fun AgSkin.palette(): AgPalette = JadeIcePalette

object AgThemeState {
    var currentSkin by mutableStateOf(AgSkin.JADE_ICE)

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
    "#1A6E72", "#1E5C8A", "#166E54", "#9E5610",
    "#B82334", "#9B3874", "#4B5E94", "#115B69"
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
