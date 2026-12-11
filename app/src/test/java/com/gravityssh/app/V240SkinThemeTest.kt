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
    fun resetSkinToJadeIce() {
        AgThemeState.currentSkin = AgSkin.JADE_ICE
    }

    @Test
    fun unifiedJadeIceSkinNormalizationAndPaletteMatchSpec() {
        assertEquals(listOf(AgSkin.JADE_ICE), AgSkin.entries)
        for (raw in listOf(
            null,
            "",
            "   ",
            "jade_ice",
            "  JADE_ICE ",
            "dark",
            "DARK",
            "minimal_light",
            "apple_glass",
            "liquid_glass",
            "  LIQUID_GLASS ",
            "celadon_jade",
            "unknown_theme"
        )) {
            assertEquals(AgSkin.JADE_ICE, AgSkin.fromId(raw))
        }

        assertEquals("jade_ice", AgSkin.JADE_ICE.id)
        assertEquals("如玉似冰", AgSkin.JADE_ICE.label)
        assertTrue(AgSkin.JADE_ICE.isLight)
        assertFalse(AgSkin.JADE_ICE.isGlass)

        AgThemeState.currentSkin = AgSkin.JADE_ICE
        assertEquals(Color(0xFFC6D0D2), AgBg)
        assertEquals(Color(0xFFBAC5C8), AgSurface)
        assertEquals(Color(0xFFD2DBDD), AgPanel)
        assertEquals(Color(0xFFA0B0B4), AgBorder)
        assertEquals(Color(0xFF1A6E72), AgAccent)
        assertEquals(Color(0xFF1E5C8A), AgCyan)
        assertEquals(Color(0xFF132024), AgText)
        assertNotEquals(Color.White, AgPanel)

        val scheme = buildColorScheme(AgSkin.JADE_ICE)
        val p = AgSkin.JADE_ICE.palette()
        assertEquals(p.accent, scheme.primary)
        assertEquals(p.bg, scheme.background)
        assertEquals(p.text, scheme.onBackground)
        assertEquals(p.surface, scheme.surface)
        assertEquals(p.text, scheme.onSurface)
        assertEquals(p.panel, scheme.surfaceVariant)
    }

    @Test
    fun appSettingsThemeSerializationLegacyFallbackAndSettingsStoreLiveSync() = runTest(UnconfinedTestDispatcher()) {
        val defaults = AppSettings()
        assertEquals("jade_ice", defaults.theme)

        val legacyJson = """{"autocompleteEnabled":true,"terminalFontSize":15}"""
        val decodedLegacy = CoreJson.json.decodeFromString<AppSettings>(legacyJson)
        assertEquals("jade_ice", decodedLegacy.theme)
        assertEquals(15, decodedLegacy.terminalFontSize)

        val encoded = CoreJson.json.encodeToString(AppSettings(theme = "jade_ice", terminalFontSize = 16))
        assertTrue(encoded.contains("\"theme\":\"jade_ice\""))
        val roundTripped = CoreJson.json.decodeFromString<AppSettings>(encoded)
        assertEquals("jade_ice", roundTripped.theme)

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
        assertEquals(AgSkin.JADE_ICE, AgThemeState.currentSkin)
        assertEquals("jade_ice", store.appSettings.value.theme)
        assertEquals("jade_ice", prefs.settings.value.theme)

        store.selectSkin(AgSkin.JADE_ICE)
        advanceUntilIdle()
        assertEquals(AgSkin.JADE_ICE, AgThemeState.currentSkin)
        assertEquals("jade_ice", store.appSettings.value.theme)
        val savedPayload = core.callsOf("saveSettings").last().payload
        assertEquals("jade_ice", savedPayload["theme"]?.jsonPrimitive?.content)

        core.respond("getSettings", """{"theme":"dark","checkUpdatesOnStartup":false}""")
        store.refresh()
        advanceUntilIdle()
        assertEquals(AgSkin.JADE_ICE, AgThemeState.currentSkin)
        assertEquals("jade_ice", store.appSettings.value.theme)
    }

    @Test
    fun terminalJadeIcePaletteAndWcagContrast() {
        val tp = TerminalColors.paletteFor(AgSkin.JADE_ICE)
        assertEquals(0xFFCCD5D7.toInt(), tp.defaultBg)
        assertEquals(0xFF132024.toInt(), tp.defaultFg)
        assertEquals(0xE61A6E72.toInt(), tp.cursorArgb)
        assertEquals(0x381A6E72, tp.selectionFillArgb)
        assertEquals(0xFF1A6E72.toInt(), tp.selectionHandleArgb)
        assertEquals(Color(0xFFCCD5D7), tp.canvasBackground)
        assertEquals(0xFFA61B29.toInt(), tp.ansiColor(1))
        assertEquals(0xFF0F6349.toInt(), tp.ansiColor(2))
        assertEquals(0xFF7E4A08.toInt(), tp.ansiColor(3))
        assertEquals(0xFF1B4E8A.toInt(), tp.ansiColor(4))
        assertEquals(0xFF66298A.toInt(), tp.ansiColor(5))
        assertEquals(0xFF115B69.toInt(), tp.ansiColor(6))

        val fgContrast = contrastRatio(tp.defaultFg, tp.defaultBg)
        assertTrue("jade_ice default FG/BG contrast ($fgContrast) must be >= 9.0", fgContrast >= 9.0)
        for (ansiIdx in 1..6) {
            val c = TerminalColors.ansi256(ansiIdx, AgSkin.JADE_ICE)
            val ratio = contrastRatio(c, tp.defaultBg)
            assertTrue("jade_ice ANSI $ansiIdx contrast ($ratio) must be >= 3.5", ratio >= 3.5)
        }
        for (kwIdx in listOf(203, 221, 114, 117)) {
            val kwColor = TerminalColors.ansi256(kwIdx, AgSkin.JADE_ICE)
            val kwRatio = contrastRatio(kwColor, tp.defaultBg)
            assertTrue("jade_ice keyword 256-color $kwIdx contrast ($kwRatio) must be >= 3.5", kwRatio >= 3.5)
        }

        AgThemeState.currentSkin = AgSkin.JADE_ICE
        val buf = TerminalBuffer(20, 4)
        val parser = AnsiParser(buf)
        parser.feed("Plain \u001B[32mGreen\u001B[0m")
        val snap = buf.snapshot()
        assertEquals(tp.defaultFg, TerminalColors.resolveCellFg(snap.lines[0][0].fg, AgSkin.JADE_ICE))
        assertEquals(0xFF0F6349.toInt(), TerminalColors.resolveCellFg(snap.lines[0][6].fg, AgSkin.JADE_ICE))
    }

    @Test
    fun settingsScreenHasNoThemeSwitcherAndStaysMinimalist() {
        val settingsFile = sequenceOf(
            File("src/main/java/com/gravityssh/app/features/settings/SettingsScreen.kt"),
            File("app/src/main/java/com/gravityssh/app/features/settings/SettingsScreen.kt")
        ).firstOrNull { it.isFile }
            ?: error("Could not locate SettingsScreen.kt")
        val src = settingsFile.readText()
        assertFalse(src.contains("\"外观皮肤\""))
        assertFalse(src.contains("SettingsSkinSelectorCard"))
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
