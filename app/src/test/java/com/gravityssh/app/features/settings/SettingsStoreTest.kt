package com.gravityssh.app.features.settings

import com.gravityssh.app.FakeCoreBridgeClient
import com.gravityssh.app.core.InMemoryKeyValueStore
import com.gravityssh.app.core.LocalPrefs
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsStoreTest {

    @Test
    fun unlockLoadsCoreSettingsTriggersStartupUpdateAndPersistsMutations() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        core.respond("getSettings", """{"terminalFontSize":15,"checkUpdatesOnStartup":true,"monitorBarEnabled":false}""")
        core.respond(
            "checkForUpdates",
            """{"currentVersion":"2.1.0","latestVersion":"2.2.0","hasUpdate":true,"releaseUrl":"https://x","downloadUrl":"https://x/a.apk","releaseNotes":"","publishedAt":""}"""
        )
        core.respondWith("saveSettings") { raw ->
            com.gravityssh.app.core.RpcResult(ok = true, data = com.gravityssh.app.core.CoreJson.json.parseToJsonElement(raw))
        }

        val prefs = LocalPrefs(InMemoryKeyValueStore())
        val store = SettingsStore(core, backgroundScope, Toaster(), prefs)

        store.onVaultUnlocked()
        advanceUntilIdle()
        assertEquals(15, store.appSettings.value.terminalFontSize)
        assertFalse(store.appSettings.value.monitorBarEnabled)
        assertNotNull(store.updateResult.value)
        assertTrue(store.updateResult.value!!.hasUpdate)
        assertEquals(1, core.callsOf("checkForUpdates").size)

        store.updateAppSettings { it.copy(terminalFontSize = 18, pasteGuardEnabled = false) }
        advanceUntilIdle()
        assertEquals(18, store.appSettings.value.terminalFontSize)
        val saved = core.callsOf("saveSettings").single().payload
        assertEquals(18, saved["terminalFontSize"]?.jsonPrimitive?.int)
        assertEquals(false, saved["pasteGuardEnabled"]?.jsonPrimitive?.boolean)

        store.cycleTouchCursorMode()
        assertTrue(store.localSettings.value.touchCursorMode != "auto")

        store.onVaultLocked()
        assertEquals(null, store.updateResult.value)
    }
}
