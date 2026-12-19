package com.ssh1001.app.features.settings

import com.ssh1001.app.FakeCoreBridgeClient
import com.ssh1001.app.core.InMemoryKeyValueStore
import com.ssh1001.app.core.LocalPrefs
import com.ssh1001.app.shared.Toaster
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
            com.ssh1001.app.core.RpcResult(ok = true, data = com.ssh1001.app.core.CoreJson.json.parseToJsonElement(raw))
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
        assertFalse(store.webdavView.value.configured)
    }

    @Test
    fun webdavRequestPreservesHiddenSavedFieldsAndClearsCleanly() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        core.respond(
            "getWebDAVConfig",
            """{"configured":true,"enabled":true,"hasUrl":true,"hasUsername":true,"hasPassword":true,"hasSyncPassword":true,"insecureSkipVerify":true}"""
        )
        core.respond(
            "clearWebDAVConfig",
            """{"configured":false,"enabled":false,"hasUrl":false,"hasUsername":false,"hasPassword":false,"hasSyncPassword":false,"insecureSkipVerify":false}"""
        )
        val prefs = LocalPrefs(InMemoryKeyValueStore())
        val store = SettingsStore(core, backgroundScope, Toaster(), prefs)

        store.loadWebdavConfig()
        advanceUntilIdle()
        val view = store.webdavView.value
        assertTrue(view.configured)
        assertTrue(view.hasUrl)
        assertTrue(view.hasUsername)

        val keepReq = buildWebdavRequest(
            view = view,
            enabled = false,
            urlInput = "",
            usernameInput = "",
            passwordInput = "",
            syncPasswordInput = "",
            insecureSkipVerify = true
        )
        assertTrue(keepReq.keepExistingUrl)
        assertTrue(keepReq.keepExistingUsername)
        assertTrue(keepReq.keepExistingPassword)
        assertTrue(keepReq.keepExistingSyncPassword)

        store.clearWebdavConfig()
        advanceUntilIdle()
        assertFalse(store.webdavView.value.configured)
        assertFalse(store.webdavView.value.hasUrl)
    }
}
