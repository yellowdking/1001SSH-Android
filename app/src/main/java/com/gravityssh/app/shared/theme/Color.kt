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
    APPLE_GLASS("apple_glass", "液态玻璃", isLight = true, isGlass = true),
    CELADON_JADE("celadon_jade", "青花翠绿", isLight = true, isGlass = false);

    companion object {
        fun fromId(id: String?): AgSkin {
            if (id.isNullOrBlank()) return DARK
            val normalized = id.trim().lowercase()
            if (normalized == "liquid_glass") return APPLE_GLASS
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
    bg = Color(0xFFCDD2DA),
    surface = Color(0xFFC2C8D2),
    panel = Color(0xFFD9DEE6),
    elevated = Color(0xFFE1E5EC),
    hover = Color(0xFFB7BEC9),
    border = Color(0xFFB2BAC7),
    borderLight = Color(0xFF9AA4B4),
    inputBg = Color(0xFFD1D6DF),
    accent = Color(0xFF1E242D),
    accentLight = Color(0xFF334155),
    violet = Color(0xFF6366F1),
    cyan = Color(0xFF0284C7),
    text = Color(0xFF141B24),
    muted = Color(0xFF434E5E),
    subtle = Color(0xFF6C7789),
    success = Color(0xFF15803D),
    warning = Color(0xFFB45309),
    danger = Color(0xFFDC2626)
)

private val AppleGlassPalette = AgPalette(
    bg = Color(0xFFA4AFBE),
    surface = Color(0x78C8D2DF),
    panel = Color(0x6ED4DCE7),
    elevated = Color(0x82DCE3ED),
    hover = Color(0x94B6C2D1),
    border = Color(0x88FFFFFF),
    borderLight = Color(0x380F172A),
    inputBg = Color(0x7AB2BECE),
    accent = Color(0xFF0B63CE),
    accentLight = Color(0xFF2578DB),
    violet = Color(0xFF4F46E5),
    cyan = Color(0xFF0E6994),
    text = Color(0xFF101A29),
    muted = Color(0xFF37465C),
    subtle = Color(0xFF5C6C82),
    success = Color(0xFF067638),
    warning = Color(0xFF9E5400),
    danger = Color(0xFFC4162A)
)

private val CeladonJadePalette = AgPalette(
    bg = Color(0xFFC3D1CB),
    surface = Color(0xFFB7C7C0),
    panel = Color(0xFFCFDCD6),
    elevated = Color(0xFFD7E3DE),
    hover = Color(0xFFACBEB6),
    border = Color(0xFF9DB3AA),
    borderLight = Color(0xFF839D93),
    inputBg = Color(0xFFC7D5CF),
    accent = Color(0xFF0F766E),
    accentLight = Color(0xFF115E59),
    violet = Color(0xFF0284C7),
    cyan = Color(0xFF1E40AF),
    text = Color(0xFF10241E),
    muted = Color(0xFF355249),
    subtle = Color(0xFF5D7C72),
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
