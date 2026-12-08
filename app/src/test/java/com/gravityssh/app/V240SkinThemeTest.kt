package com.gravityssh.app

import androidx.compose.ui.graphics.Color
import com.gravityssh.app.core.AppSettings
import com.gravityssh.app.core.CoreJson
import com.gravityssh.app.core.InMemoryKeyValueStore
import com.gravityssh.app.core.LocalPrefs
import com.gravityssh.app.core.RpcResult
import com.gravityssh.app.features.settings.SettingsStore
import com.gravityssh.app.features.terminal.AnsiParser
import com.gravityssh.app.features.terminal.TerminalBuffer
import com.gravityssh.app.features.terminal.TerminalColors
import com.gravityssh.app.shared.Toaster
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgBg
import com.gravityssh.app.shared.theme.AgBorder
import com.gravityssh.app.shared.theme.AgCyan
import com.gravityssh.app.shared.theme.AgPanel
import com.gravityssh.app.shared.theme.AgSkin
import com.gravityssh.app.shared.theme.AgSurface
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.AgThemeState
import com.gravityssh.app.shared.theme.buildColorScheme
import com.gravityssh.app.shared.theme.palette
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

@OptIn(ExperimentalCoroutinesApi::class)
class V240SkinThemeTest {

    @After
    fun resetSkinToDark() {
        AgThemeState.currentSkin = AgSkin.DARK
    }

    @Test
    fun agSkinNormalizationAndAllFourReactivePalettesMatchSpec() {
        assertEquals(AgSkin.DARK, AgSkin.fromId(null))
        assertEquals(AgSkin.DARK, AgSkin.fromId(""))
        assertEquals(AgSkin.DARK, AgSkin.fromId("   "))
        assertEquals(AgSkin.DARK, AgSkin.fromId("unknown_theme"))
        assertEquals(AgSkin.DARK, AgSkin.fromId("DARK"))
        assertEquals(AgSkin.MINIMAL_LIGHT, AgSkin.fromId("minimal_light"))
        assertEquals(AgSkin.MINIMAL_LIGHT, AgSkin.fromId("  MINIMAL_LIGHT "))
        assertEquals(AgSkin.APPLE_GLASS, AgSkin.fromId("apple_glass"))
        assertEquals(AgSkin.APPLE_GLASS, AgSkin.fromId("liquid_glass"))
        assertEquals(AgSkin.APPLE_GLASS, AgSkin.fromId("  LIQUID_GLASS "))
        assertEquals(AgSkin.CELADON_JADE, AgSkin.fromId("celadon_jade"))

        // Exact minimalist Chinese labels
        assertEquals("深空暗夜", AgSkin.DARK.label)
        assertEquals("白灰极简", AgSkin.MINIMAL_LIGHT.label)
        assertEquals("液态玻璃", AgSkin.APPLE_GLASS.label)
        assertEquals("apple_glass", AgSkin.APPLE_GLASS.id)
        assertEquals("青花翠绿", AgSkin.CELADON_JADE.label)

        // Flags
        assertFalse(AgSkin.DARK.isLight)
        assertFalse(AgSkin.DARK.isGlass)
        assertTrue(AgSkin.MINIMAL_LIGHT.isLight)
        assertFalse(AgSkin.MINIMAL_LIGHT.isGlass)
        assertTrue(AgSkin.APPLE_GLASS.isLight)
        assertTrue(AgSkin.APPLE_GLASS.isGlass)
        assertTrue(AgSkin.CELADON_JADE.isLight)
        assertFalse(AgSkin.CELADON_JADE.isGlass)

        // Reactive computed properties follow AgThemeState.currentSkin immediately
        AgThemeState.currentSkin = AgSkin.DARK
        assertEquals(Color(0xFF0B0D12), AgBg)
        assertEquals(Color(0xFF6366F1), AgAccent)
        assertEquals(Color(0xFFE6EAF5), AgText)

        AgThemeState.currentSkin = AgSkin.MINIMAL_LIGHT
        assertEquals(Color(0xFFF5F6F8), AgBg)
        assertEquals(Color(0xFFECEEF2), AgSurface)
        assertEquals(Color(0xFFFFFFFF), AgPanel)
        assertEquals(Color(0xFFDCDFE6), AgBorder)
        assertEquals(Color(0xFF18181B), AgAccent)
        assertEquals(Color(0xFF0284C7), AgCyan)
        assertEquals(Color(0xFF111827), AgText)

        AgThemeState.currentSkin = AgSkin.APPLE_GLASS
        assertEquals(Color(0xFFE6F1FC), AgBg)
        assertEquals(Color(0x94F5FAFF), AgSurface)
        assertEquals(Color(0x85FFFFFF), AgPanel)
        assertEquals(Color(0xCCFFFFFF), AgBorder)
        assertEquals(Color(0xFF007AFF), AgAccent)
        assertEquals(Color(0xFF0071A4), AgCyan)
        assertEquals(Color(0xFF0B192E), AgText)
        assertTrue("Apple Liquid Glass surface must be translucent", AgSurface.alpha < 0.8f)
        assertTrue("Apple Liquid Glass panel must be translucent", AgPanel.alpha < 0.8f)

        AgThemeState.currentSkin = AgSkin.CELADON_JADE
        assertEquals(Color(0xFFEDF5F1), AgBg)
        assertEquals(Color(0xFFE2EFEA), AgSurface)
        assertEquals(Color(0xFFFAFDFB), AgPanel)
        assertEquals(Color(0xFFBBD7CC), AgBorder)
        assertEquals(Color(0xFF0D9488), AgAccent)
        assertEquals(Color(0xFF1E40AF), AgCyan)
        assertEquals(Color(0xFF0F2922), AgText)

        // Material3 ColorScheme parity for all 4 skins
        for (skin in AgSkin.entries) {
            val scheme = buildColorScheme(skin)
            val p = skin.palette()
            assertEquals(p.accent, scheme.primary)
            assertEquals(p.bg, scheme.background)
            assertEquals(p.text, scheme.onBackground)
            assertEquals(p.surface, scheme.surface)
            assertEquals(p.text, scheme.onSurface)
            assertEquals(p.panel, scheme.surfaceVariant)
        }
        val glassScheme = buildColorScheme(AgSkin.APPLE_GLASS)
        assertTrue("Liquid Glass surfaceVariant must stay translucent", glassScheme.surfaceVariant.alpha < 0.8f)
        assertTrue("Liquid Glass surfaceContainer must stay translucent", glassScheme.surfaceContainer.alpha < 0.8f)
        assertEquals(Color.Transparent, glassScheme.surfaceTint)
    }

    @Test
    fun appSettingsThemeSerializationLegacyFallbackAndSettingsStoreLiveSync() = runTest(UnconfinedTestDispatcher()) {
        // Default AppSettings has theme = "dark"
        val defaults = AppSettings()
        assertEquals("dark", defaults.theme)

        // Legacy vault JSON without "theme" key deserializes cleanly to "dark"
        val legacyJson = """{"autocompleteEnabled":true,"terminalFontSize":15}"""
        val decodedLegacy = CoreJson.json.decodeFromString<AppSettings>(legacyJson)
        assertEquals("dark", decodedLegacy.theme)
        assertEquals(15, decodedLegacy.terminalFontSize)

        // Round-trip serialization preserves celadon_jade
        val celadonSettings = AppSettings(theme = "celadon_jade", terminalFontSize = 16)
        val encoded = CoreJson.json.encodeToString(celadonSettings)
        assertTrue(encoded.contains("\"theme\":\"celadon_jade\""))
        val roundTripped = CoreJson.json.decodeFromString<AppSettings>(encoded)
        assertEquals("celadon_jade", roundTripped.theme)

        // SettingsStore loads skin on unlock, updates AgThemeState in 0ms on selectSkin, and persists to core & LocalPrefs
        val core = FakeCoreBridgeClient()
        core.respond("getSettings", """{"theme":"apple_glass","checkUpdatesOnStartup":false}""")
        core.respondWith("saveSettings") { raw ->
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(raw))
        }

        val kv = InMemoryKeyValueStore()
        val prefs = LocalPrefs(kv)
        val store = SettingsStore(core, backgroundScope, Toaster(), prefs)

        store.onVaultUnlocked()
        advanceUntilIdle()
        assertEquals(AgSkin.APPLE_GLASS, AgThemeState.currentSkin)
        assertEquals("apple_glass", store.appSettings.value.theme)
        assertEquals("apple_glass", prefs.settings.value.theme)

        // Switching skin updates AgThemeState synchronously and saves via core
        store.selectSkin(AgSkin.CELADON_JADE)
        assertEquals(AgSkin.CELADON_JADE, AgThemeState.currentSkin)
        assertEquals("celadon_jade", prefs.settings.value.theme)
        advanceUntilIdle()
        assertEquals("celadon_jade", store.appSettings.value.theme)
        val savedPayload = core.callsOf("saveSettings").last().payload
        assertEquals("celadon_jade", savedPayload["theme"]?.jsonPrimitive?.content)

        // Unknown theme from remote vault normalizes safely to "dark"
        core.respond("getSettings", """{"theme":"non_existent_skin","checkUpdatesOnStartup":false}""")
        store.refresh()
        advanceUntilIdle()
        assertEquals(AgSkin.DARK, AgThemeState.currentSkin)
        assertEquals("dark", store.appSettings.value.theme)

        // "liquid_glass" alias from remote vault normalizes cleanly to APPLE_GLASS ("apple_glass")
        core.respond("getSettings", """{"theme":"liquid_glass","checkUpdatesOnStartup":false}""")
        store.refresh()
        advanceUntilIdle()
        assertEquals(AgSkin.APPLE_GLASS, AgThemeState.currentSkin)
        assertEquals("apple_glass", store.appSettings.value.theme)
    }

    @Test
    fun terminalPerSkinPalettesAndLightVsDarkAnsiContrast() {
        // Verify per-skin BG/FG exact specs
        val darkTerm = TerminalColors.paletteFor(AgSkin.DARK)
        assertEquals(0xFF0B0D12.toInt(), darkTerm.defaultBg)
        assertEquals(0xFFE6EAF5.toInt(), darkTerm.defaultFg)

        val lightTerm = TerminalColors.paletteFor(AgSkin.MINIMAL_LIGHT)
        assertEquals(0xFFFAFAFC.toInt(), lightTerm.defaultBg)
        assertEquals(0xFF1E293B.toInt(), lightTerm.defaultFg)
        assertEquals(0xFFDC2626.toInt(), lightTerm.ansiColor(1))
        assertEquals(0xFF15803D.toInt(), lightTerm.ansiColor(2))
        assertEquals(0xFFB45309.toInt(), lightTerm.ansiColor(3))
        assertEquals(0xFF1D4ED8.toInt(), lightTerm.ansiColor(4))
        assertEquals(0xFF7E22CE.toInt(), lightTerm.ansiColor(5))
        assertEquals(0xFF0E7490.toInt(), lightTerm.ansiColor(6))

        val glassTerm = TerminalColors.paletteFor(AgSkin.APPLE_GLASS)
        assertEquals(0xFFEDF6FF.toInt(), glassTerm.defaultBg)
        assertEquals(0xFF0C1B33.toInt(), glassTerm.defaultFg)
        assertEquals(0xE6007AFF.toInt(), glassTerm.cursorArgb)
        assertEquals(0x33007AFF, glassTerm.selectionFillArgb)
        assertEquals(0xFF007AFF.toInt(), glassTerm.selectionHandleArgb)
        assertEquals(Color(0x94F4FAFF), glassTerm.canvasBackground)
        assertEquals(0xFFD70015.toInt(), glassTerm.ansiColor(1))
        assertEquals(0xFF007D35.toInt(), glassTerm.ansiColor(2))
        assertEquals(0xFFA05A00.toInt(), glassTerm.ansiColor(3))
        assertEquals(0xFF0062CC.toInt(), glassTerm.ansiColor(4))
        assertEquals(0xFF8929AD.toInt(), glassTerm.ansiColor(5))
        assertEquals(0xFF0071A4.toInt(), glassTerm.ansiColor(6))

        val jadeTerm = TerminalColors.paletteFor(AgSkin.CELADON_JADE)
        assertEquals(0xFFF2F8F5.toInt(), jadeTerm.defaultBg)
        assertEquals(0xFF102A23.toInt(), jadeTerm.defaultFg)
        assertEquals(0xE60D9488.toInt(), jadeTerm.cursorArgb)
        assertEquals(0xFFC81E1E.toInt(), jadeTerm.ansiColor(1))
        assertEquals(0xFF047857.toInt(), jadeTerm.ansiColor(2))
        assertEquals(0xFFB45309.toInt(), jadeTerm.ansiColor(3))
        assertEquals(0xFF1E40AF.toInt(), jadeTerm.ansiColor(4))
        assertEquals(0xFF0E7490.toInt(), jadeTerm.ansiColor(6))

        // WCAG contrast ratio checks across all 4 skins: FG vs BG >= 10:1, ANSI 1..6 vs BG >= 3.5:1
        for (skin in AgSkin.entries) {
            val tp = TerminalColors.paletteFor(skin)
            val fgContrast = contrastRatio(tp.defaultFg, tp.defaultBg)
            assertTrue("${skin.id} default FG/BG contrast ($fgContrast) must be >= 10.0", fgContrast >= 10.0)
            for (ansiIdx in 1..6) {
                val c = TerminalColors.ansi256(ansiIdx, skin)
                val ratio = contrastRatio(c, tp.defaultBg)
                assertTrue("${skin.id} ANSI $ansiIdx contrast ($ratio) must be >= 3.5", ratio >= 3.5)
            }
            // KeywordHighlighter indices (203, 221, 114, 117) must also maintain contrast on light & dark skins
            for (kwIdx in listOf(203, 221, 114, 117)) {
                val kwColor = TerminalColors.ansi256(kwIdx, skin)
                val kwRatio = contrastRatio(kwColor, tp.defaultBg)
                assertTrue("${skin.id} keyword 256-color $kwIdx contrast ($kwRatio) must be >= 3.5", kwRatio >= 3.5)
            }
        }

        // Existing terminal cells parsed under DARK dynamically adapt when skin switches to MINIMAL_LIGHT or CELADON_JADE
        AgThemeState.currentSkin = AgSkin.DARK
        val buf = TerminalBuffer(20, 4)
        val parser = AnsiParser(buf)
        parser.feed("Plain \u001B[32mGreen\u001B[0m")
        val snap = buf.snapshot()
        val plainCell = snap.lines[0][0]
        val greenCell = snap.lines[0][6]

        assertEquals(darkTerm.defaultFg, TerminalColors.resolveCellFg(plainCell.fg, AgSkin.DARK))
        assertEquals(lightTerm.defaultFg, TerminalColors.resolveCellFg(plainCell.fg, AgSkin.MINIMAL_LIGHT))
        assertEquals(glassTerm.defaultFg, TerminalColors.resolveCellFg(plainCell.fg, AgSkin.APPLE_GLASS))
        assertEquals(jadeTerm.defaultFg, TerminalColors.resolveCellFg(plainCell.fg, AgSkin.CELADON_JADE))

        val resolvedDarkGreen = TerminalColors.resolveCellFg(greenCell.fg, AgSkin.DARK)
        val resolvedLightGreen = TerminalColors.resolveCellFg(greenCell.fg, AgSkin.MINIMAL_LIGHT)
        val resolvedGlassGreen = TerminalColors.resolveCellFg(greenCell.fg, AgSkin.APPLE_GLASS)
        val resolvedJadeGreen = TerminalColors.resolveCellFg(greenCell.fg, AgSkin.CELADON_JADE)
        assertNotEquals(resolvedDarkGreen, resolvedLightGreen)
        assertEquals(0xFF15803D.toInt(), resolvedLightGreen)
        assertEquals(0xFF007D35.toInt(), resolvedGlassGreen)
        assertEquals(0xFF047857.toInt(), resolvedJadeGreen)
    }

    @Test
    fun settingsSkinSelectorMinimalistCopyPolicy() {
        val settingsFile = sequenceOf(
            File("src/main/java/com/gravityssh/app/features/settings/SettingsScreen.kt"),
            File("app/src/main/java/com/gravityssh/app/features/settings/SettingsScreen.kt")
        ).firstOrNull { it.isFile }
            ?: error("Could not locate SettingsScreen.kt")
        val src = settingsFile.readText()
        assertTrue(src.contains("\"外观皮肤\""))
        assertTrue(src.contains("SettingsSkinSelectorCard"))
        for (forbidden in listOf("宋代", "影青", "毛玻璃", "极简主义", "护眼", "沉浸")) {
            assertFalse("SettingsScreen.kt must remain minimalist without '$forbidden'", src.contains(forbidden))
        }
    }

    private fun contrastRatio(argb1: Int, argb2: Int): Double {
        val l1 = relativeLuminance(argb1)
        val l2 = relativeLuminance(argb2)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(argb: Int): Double {
        fun channel(v: Int): Double {
            val s = (v and 0xFF) / 255.0
            return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val r = channel(argb ushr 16)
        val g = channel(argb ushr 8)
        val b = channel(argb)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }
}
