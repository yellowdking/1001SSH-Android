package com.ssh1001.app.shared.theme

import androidx.compose.ui.graphics.Color
import com.ssh1001.app.FakeCoreBridgeClient
import com.ssh1001.app.core.AppSettings
import com.ssh1001.app.core.CoreJson
import com.ssh1001.app.core.InMemoryKeyValueStore
import com.ssh1001.app.core.LocalPrefs
import com.ssh1001.app.core.RpcResult
import com.ssh1001.app.features.settings.SettingsStore
import com.ssh1001.app.features.terminal.AnsiParser
import com.ssh1001.app.features.terminal.TerminalBuffer
import com.ssh1001.app.features.terminal.TerminalColors
import com.ssh1001.app.shared.Toaster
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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

@OptIn(ExperimentalCoroutinesApi::class)
class SkinThemeTest {

    @After
    fun resetSkinToObsidian() {
        AgThemeState.currentSkin = AgSkin.OBSIDIAN
    }

    @Test
    fun dualObsidianAndDaylightSkinNormalizationAndPalettesMatchSpec() {
        assertEquals(listOf(AgSkin.OBSIDIAN, AgSkin.DAYLIGHT), AgSkin.entries)
        for (raw in listOf(
            null, "", "   ", "obsidian", "  OBSIDIAN ", "dark", "DARK",
            "jade_ice", "apple_glass", "liquid_glass", "unknown_theme"
        )) {
            assertEquals(AgSkin.OBSIDIAN, AgSkin.fromId(raw))
        }
        for (raw in listOf("daylight", " DAYLIGHT ", "light", "minimal_light")) {
            assertEquals(AgSkin.DAYLIGHT, AgSkin.fromId(raw))
        }

        assertEquals("obsidian", AgSkin.OBSIDIAN.id)
        assertEquals("暗夜", AgSkin.OBSIDIAN.label)
        assertFalse(AgSkin.OBSIDIAN.isLight)
        assertEquals("daylight", AgSkin.DAYLIGHT.id)
        assertEquals("浅色", AgSkin.DAYLIGHT.label)
        assertTrue(AgSkin.DAYLIGHT.isLight)

        AgThemeState.currentSkin = AgSkin.OBSIDIAN
        assertEquals(Color(0xFF0D1117), AgBg)
        assertEquals(Color(0xFF10151E), AgSurface)
        assertEquals(Color(0xFF151B27), AgPanel)
        assertEquals(Color(0xFF5B7CFA), AgAccent)
        assertEquals(Color(0xFFE8EEF8), AgText)

        AgThemeState.currentSkin = AgSkin.DAYLIGHT
        assertEquals(Color(0xFFF8FAFC), AgBg)
        assertEquals(Color(0xFFFFFFFF), AgPanel)
        assertEquals(Color(0xFF3B63F6), AgAccent)
        assertEquals(Color(0xFF0F172A), AgText)

        for (skin in AgSkin.entries) {
            val scheme = buildColorScheme(skin)
            val p = skin.palette()
            assertEquals(p.accent, scheme.primary)
            assertEquals(p.bg, scheme.background)
            assertEquals(p.text, scheme.onBackground)
            assertEquals(p.surface, scheme.surface)
            assertEquals(p.panel, scheme.surfaceVariant)
        }
    }

    @Test
    fun appSettingsThemeSerializationLegacyFallbackAndSettingsStoreLiveSync() = runTest(UnconfinedTestDispatcher()) {
        val defaults = AppSettings()
        assertEquals("obsidian", defaults.theme)

        val legacyJson = """{"autocompleteEnabled":true,"terminalFontSize":15}"""
        val decodedLegacy = CoreJson.json.decodeFromString<AppSettings>(legacyJson)
        assertEquals("obsidian", decodedLegacy.theme)
        assertEquals(15, decodedLegacy.terminalFontSize)

        val encoded = CoreJson.json.encodeToString(AppSettings(theme = "daylight", terminalFontSize = 16))
        assertTrue(encoded.contains("\"theme\":\"daylight\""))
        assertEquals("daylight", CoreJson.json.decodeFromString<AppSettings>(encoded).theme)

        val core = FakeCoreBridgeClient()
        core.respond("getSettings", """{"theme":"jade_ice","checkUpdatesOnStartup":false}""")
        core.respondWith("saveSettings") { raw ->
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(raw))
        }

        val kv = InMemoryKeyValueStore()
        val prefs = LocalPrefs(kv)
        val store = SettingsStore(core, backgroundScope, Toaster(), prefs)

        store.onVaultUnlocked()
        advanceUntilIdle()
        assertEquals(AgSkin.OBSIDIAN, AgThemeState.currentSkin)
        assertEquals("obsidian", store.appSettings.value.theme)
        assertEquals("obsidian", prefs.settings.value.theme)

        store.selectSkin(AgSkin.DAYLIGHT)
        advanceUntilIdle()
        assertEquals(AgSkin.DAYLIGHT, AgThemeState.currentSkin)
        assertEquals("daylight", store.appSettings.value.theme)
        val savedPayload = core.callsOf("saveSettings").last().payload
        assertEquals("daylight", savedPayload["theme"]?.jsonPrimitive?.content)

        core.respond("getSettings", """{"theme":"dark","checkUpdatesOnStartup":false}""")
        store.refresh()
        advanceUntilIdle()
        assertEquals(AgSkin.OBSIDIAN, AgThemeState.currentSkin)
        assertEquals("obsidian", store.appSettings.value.theme)
    }

    @Test
    fun terminalDualPalettesAndWcagContrast() {
        for (skin in AgSkin.entries) {
            val tp = TerminalColors.paletteFor(skin)
            val fgContrast = contrastRatio(tp.defaultFg, tp.defaultBg)
            assertTrue("${skin.id} default FG/BG contrast ($fgContrast) must be >= 9.0", fgContrast >= 9.0)
            for (ansiIdx in 1..6) {
                val c = TerminalColors.ansi256(ansiIdx, skin)
                val ratio = contrastRatio(c, tp.defaultBg)
                assertTrue("${skin.id} ANSI $ansiIdx contrast ($ratio) must be >= 3.5", ratio >= 3.5)
            }
            for (kwIdx in listOf(203, 221, 114, 117)) {
                val kwColor = TerminalColors.ansi256(kwIdx, skin)
                val kwRatio = contrastRatio(kwColor, tp.defaultBg)
                assertTrue("${skin.id} keyword 256-color $kwIdx contrast ($kwRatio) must be >= 3.5", kwRatio >= 3.5)
            }
        }

        AgThemeState.currentSkin = AgSkin.OBSIDIAN
        val buf = TerminalBuffer(20, 4)
        val parser = AnsiParser(buf)
        parser.feed("Plain \u001B[32mGreen\u001B[0m")
        val snap = buf.snapshot()
        assertEquals(0xFFE6EDF7.toInt(), TerminalColors.resolveCellFg(snap.lines[0][0].fg, AgSkin.OBSIDIAN))
        assertEquals(0xFF34D399.toInt(), TerminalColors.resolveCellFg(snap.lines[0][6].fg, AgSkin.OBSIDIAN))
    }

    @Test
    fun settingsScreenStaysMinimalist() {
        val settingsFile = sequenceOf(
            File("src/main/java/com/ssh1001/app/features/settings/SettingsScreen.kt"),
            File("app/src/main/java/com/ssh1001/app/features/settings/SettingsScreen.kt")
        ).firstOrNull { it.isFile }
            ?: error("Could not locate SettingsScreen.kt")
        val src = settingsFile.readText()
        assertTrue(src.contains("selectSkin"))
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
