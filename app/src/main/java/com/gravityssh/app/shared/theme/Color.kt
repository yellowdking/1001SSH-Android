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
    DARK("dark", "深空暗夜", isLight = false, isGlass = false),
    MINIMAL_LIGHT("minimal_light", "白灰极简", isLight = true, isGlass = false),
    APPLE_GLASS("apple_glass", "苹果玻璃", isLight = false, isGlass = true),
    CELADON_JADE("celadon_jade", "青花翠绿", isLight = true, isGlass = false);

    companion object {
        fun fromId(id: String?): AgSkin {
            if (id.isNullOrBlank()) return DARK
            val normalized = id.trim().lowercase()
            return entries.firstOrNull { it.id == normalized } ?: DARK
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

private val DarkPalette = AgPalette(
    bg = Color(0xFF0B0D12),
    surface = Color(0xFF10131A),
    panel = Color(0xFF141822),
    elevated = Color(0xFF1A202E),
    hover = Color(0xFF21283A),
    border = Color(0xFF23293A),
    borderLight = Color(0xFF2E364D),
    inputBg = Color(0xFF0D1017),
    accent = Color(0xFF6366F1),
    accentLight = Color(0xFF818CF8),
    violet = Color(0xFF8B5CF6),
    cyan = Color(0xFF38BDF8),
    text = Color(0xFFE6EAF5),
    muted = Color(0xFF8C96B0),
    subtle = Color(0xFF5D6782),
    success = Color(0xFF22C55E),
    warning = Color(0xFFF59E0B),
    danger = Color(0xFFEF4444)
)

private val MinimalLightPalette = AgPalette(
    bg = Color(0xFFF5F6F8),
    surface = Color(0xFFECEEF2),
    panel = Color(0xFFFFFFFF),
    elevated = Color(0xFFF8FAFC),
    hover = Color(0xFFE4E7EC),
    border = Color(0xFFDCDFE6),
    borderLight = Color(0xFFCBD5E1),
    inputBg = Color(0xFFFFFFFF),
    accent = Color(0xFF18181B),
    accentLight = Color(0xFF334155),
    violet = Color(0xFF6366F1),
    cyan = Color(0xFF0284C7),
    text = Color(0xFF111827),
    muted = Color(0xFF4B5563),
    subtle = Color(0xFF9CA3AF),
    success = Color(0xFF15803D),
    warning = Color(0xFFB45309),
    danger = Color(0xFFDC2626)
)

private val AppleGlassPalette = AgPalette(
    bg = Color(0xFF0E1628),
    surface = Color(0xB816223B),
    panel = Color(0x9E1E2D4D),
    elevated = Color(0xB026385E),
    hover = Color(0xC42F4470),
    border = Color(0x38FFFFFF),
    borderLight = Color(0x52FFFFFF),
    inputBg = Color(0x8C101A30),
    accent = Color(0xFF0A84FF),
    accentLight = Color(0xFF5AC8FA),
    violet = Color(0xFFBF5AF2),
    cyan = Color(0xFF64D2FF),
    text = Color(0xFFF0F6FF),
    muted = Color(0xFFA8BBE0),
    subtle = Color(0xFF7B90BA),
    success = Color(0xFF30D158),
    warning = Color(0xFFFFD60A),
    danger = Color(0xFFFF453A)
)

private val CeladonJadePalette = AgPalette(
    bg = Color(0xFFEDF5F1),
    surface = Color(0xFFE2EFEA),
    panel = Color(0xFFFAFDFB),
    elevated = Color(0xFFF0F8F4),
    hover = Color(0xFFD5E8E0),
    border = Color(0xFFBBD7CC),
    borderLight = Color(0xFF99C4B5),
    inputBg = Color(0xFFFFFFFF),
    accent = Color(0xFF0D9488),
    accentLight = Color(0xFF059669),
    violet = Color(0xFF0284C7),
    cyan = Color(0xFF1E40AF),
    text = Color(0xFF0F2922),
    muted = Color(0xFF3B5E54),
    subtle = Color(0xFF6E9287),
    success = Color(0xFF047857),
    warning = Color(0xFFB45309),
    danger = Color(0xFFC81E1E)
)

fun AgSkin.palette(): AgPalette = when (this) {
    AgSkin.DARK -> DarkPalette
    AgSkin.MINIMAL_LIGHT -> MinimalLightPalette
    AgSkin.APPLE_GLASS -> AppleGlassPalette
    AgSkin.CELADON_JADE -> CeladonJadePalette
}

object AgThemeState {
    var currentSkin by mutableStateOf(AgSkin.DARK)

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
    "#6366F1", "#38BDF8", "#22C55E", "#F59E0B",
    "#EF4444", "#EC4899", "#A855F7", "#14B8A6"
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
