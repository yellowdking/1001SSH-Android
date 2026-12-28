package com.ssh1001.app.features.settings

import com.ssh1001.app.FakeCoreBridgeClient
import com.ssh1001.app.core.AppSettings
import com.ssh1001.app.core.CoreJson
import com.ssh1001.app.core.InMemoryKeyValueStore
import com.ssh1001.app.core.LocalPrefs
import com.ssh1001.app.core.ProxyConfig
import com.ssh1001.app.core.ProxyTestResult
import com.ssh1001.app.core.RpcResult
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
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

    @Test
    fun appSettingsProxyFieldsSerializationAndConnectivityTest() = runTest(UnconfinedTestDispatcher()) {
        val rawJson = """
            {
              "autocompleteEnabled":true,
              "terminalFontSize":14,
              "appProxyEnabled":true,
              "appProxyType":"socks5",
              "appProxyHost":"127.0.0.1",
              "appProxyPort":10808,
              "appProxyUsername":"ops",
              "appProxyPassword":"secret"
            }
        """.trimIndent()
        val decoded = CoreJson.json.decodeFromString<AppSettings>(rawJson)
        assertTrue(decoded.appProxyEnabled)
        assertEquals("socks5", decoded.appProxyType)
        assertEquals("127.0.0.1", decoded.appProxyHost)
        assertEquals(10808, decoded.appProxyPort)
        assertEquals("ops", decoded.appProxyUsername)
        assertEquals("secret", decoded.appProxyPassword)

        val core = FakeCoreBridgeClient()
        core.respond("getSettings", rawJson)
        core.respondWith("saveSettings") { payload ->
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(payload))
        }
        core.respondWith("testAppProxy") { payload ->
            val cfg = CoreJson.json.decodeFromString<ProxyConfig>(payload)
            assertEquals("socks5", cfg.type)
            assertEquals("127.0.0.1", cfg.host)
            assertEquals(10808, cfg.port)
            RpcResult(
                ok = true,
                data = CoreJson.json.parseToJsonElement(
                    CoreJson.json.encodeToString(ProxyTestResult(ok = true, latencyMs = 142, message = "已连通"))
                )
            )
        }

        val store = SettingsStore(core, backgroundScope, Toaster(), LocalPrefs(InMemoryKeyValueStore()))
        store.onVaultUnlocked()
        advanceUntilIdle()
        assertTrue(store.appSettings.value.appProxyEnabled)
        assertEquals(10808, store.appSettings.value.appProxyPort)

        store.testAppProxy()
        advanceUntilIdle()
        val status = store.proxyTestStatus.value
        assertNotNull(status)
        assertTrue(status!!.ok)
        assertEquals(142L, status.latencyMs)

        store.update { it.copy(appProxyType = "http", appProxyPort = 7890) }
        advanceUntilIdle()
        val savedPayload = core.callsOf("saveSettings").single().payload
        assertEquals("http", savedPayload["appProxyType"]?.jsonPrimitive?.content)
        assertEquals(7890, savedPayload["appProxyPort"]?.jsonPrimitive?.int)
    }
}
