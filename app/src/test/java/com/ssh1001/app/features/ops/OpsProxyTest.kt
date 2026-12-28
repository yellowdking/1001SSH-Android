package com.ssh1001.app.features.ops

import com.ssh1001.app.FakeCoreBridgeClient
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.CoreJson
import com.ssh1001.app.core.ProxyDownloadProgressEvent
import com.ssh1001.app.core.ProxyDownloadRequest
import com.ssh1001.app.core.ProxyDownloadResult
import com.ssh1001.app.core.RemoteProxyStatus
import com.ssh1001.app.core.RpcResult
import com.ssh1001.app.core.SetipInspectResult
import com.ssh1001.app.core.SetipListCacheStatus
import com.ssh1001.app.core.SetipRunMode
import com.ssh1001.app.core.SetipServerConfig
import com.ssh1001.app.core.sessionProxyDownload
import com.ssh1001.app.core.sessionProxySystemUpdate
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OpsProxyTest {

    @Test
    fun opsStoreSessionProxySystemUpdateDownloadProgressAndSetipScriptUpgrade() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        core.respond(
            "sessionProxyGetStatus",
            """{"sessionId":"sess-1","enabled":false,"listenPort":0,"viaAppProxy":true}"""
        )
        core.respondWith("sessionProxySetEnabled") { payload ->
            val obj = CoreJson.json.parseToJsonElement(payload) as kotlinx.serialization.json.JsonObject
            val en = obj["enabled"]!!.jsonPrimitive.boolean
            val st = RemoteProxyStatus(
                sessionId = "sess-1",
                enabled = en,
                listenPort = if (en) 42111 else 0,
                viaAppProxy = true,
                transport = "ssh-reverse"
            )
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(st)))
        }
        core.respondWith("sessionProxySystemUpdate") { payload ->
            val obj = CoreJson.json.parseToJsonElement(payload) as kotlinx.serialization.json.JsonObject
            val mode = obj["mode"]!!.jsonPrimitive.content
            assertTrue(mode == "upgrade" || mode == "refresh")
            val st = RemoteProxyStatus(
                sessionId = "sess-1",
                enabled = true,
                listenPort = 42111,
                viaAppProxy = true,
                transport = "ssh-reverse"
            )
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(st)))
        }
        core.respondWith("sessionProxyDownload") { payload ->
            val req = CoreJson.json.decodeFromString<ProxyDownloadRequest>(payload)
            val res = ProxyDownloadResult(
                sessionId = req.sessionId,
                url = req.url,
                savedPath = req.destPath.ifBlank { "/tmp/script.sh" },
                bytesWritten = 8192,
                executed = req.executeInTerminal
            )
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(res)))
        }
        core.respond(
            "setipGetCacheStatus",
            CoreJson.json.encodeToString(
                SetipListCacheStatus(
                    ready = true,
                    scriptVersion = "2.1.0",
                    fileCount = 38,
                    provinces = DEFAULT_SETIP_PROVINCES
                )
            )
        )
        core.respond(
            "setipInspect",
            CoreJson.json.encodeToString(
                SetipInspectResult(
                    serverId = "srv-1",
                    installed = true,
                    version = "2.0.3",
                    localScriptVersion = "2.1.0",
                    needsScriptUpgrade = true,
                    mode = SetipRunMode.LOCAL,
                    needsListPush = true
                )
            )
        )
        core.respond(
            "setipPushLists",
            CoreJson.json.encodeToString(
                SetipServerConfig(
                    serverId = "srv-1",
                    mode = SetipRunMode.LOCAL,
                    lastPushedListAt = "2026-12-08T03:00:00Z",
                    lastPushedScriptVersion = "2.1.0"
                )
            )
        )

        // Verify CoreBridgeClient extensions directly
        val sysUp = core.sessionProxySystemUpdate("sess-1", "refresh").getOrThrow()
        assertTrue(sysUp.enabled)
        val dlDirect = core.sessionProxyDownload(
            ProxyDownloadRequest(sessionId = "sess-1", url = "https://example.com/a.tar.gz", destPath = "/root/a.tar.gz")
        ).getOrThrow()
        assertEquals("/root/a.tar.gz", dlDirect.savedPath)
        assertFalse(dlDirect.executed)

        val ops = OpsStore(
            core = core,
            scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
            toaster = Toaster()
        )

        // 1. Load & toggle session proxy
        ops.loadSessionProxyStatus("sess-1")
        advanceUntilIdle()
        assertEquals(false, ops.state.value.remoteProxyBySession["sess-1"]?.enabled)

        ops.setSessionProxyEnabled("sess-1", true)
        advanceUntilIdle()
        assertEquals(true, ops.state.value.remoteProxyBySession["sess-1"]?.enabled)
        assertEquals(42111, ops.state.value.remoteProxyBySession["sess-1"]?.listenPort)

        // 2. System update ("upgrade" & "refresh")
        var upgradeDone = false
        ops.runSessionProxySystemUpdate("sess-1", "upgrade") { upgradeDone = it }
        advanceUntilIdle()
        assertTrue(upgradeDone)
        assertEquals("upgrade", core.callsOf("sessionProxySystemUpdate").last().payload["mode"]?.jsonPrimitive?.content)

        // 3. Live proxy:download-progress event tracking & download execution
        core.emit(
            CoreEvent.ProxyDownloadProgress(
                ProxyDownloadProgressEvent(
                    sessionId = "sess-1",
                    url = "https://example.com/setup.sh",
                    destPath = "/tmp/setup.sh",
                    bytesRead = 2048,
                    totalBytes = 4096,
                    percent = 50,
                    message = "正在传输至服务器...",
                    done = false
                )
            )
        )
        runCurrent()
        assertEquals(50, ops.state.value.proxyDownloadProgressBySession["sess-1"]?.percent)

        var dlResult: ProxyDownloadResult? = null
        ops.downloadViaSessionProxy(
            sessionId = "sess-1",
            url = "https://example.com/setup.sh",
            destPath = "",
            executeInTerminal = true,
            scriptArgs = "--yes"
        ) { dlResult = it }
        advanceUntilIdle()
        assertNotNull(dlResult)
        assertTrue(dlResult!!.executed)
        assertNull(ops.state.value.proxyDownloadProgressBySession["sess-1"])

        // 4. Setip version upgrade detection cleared after pushSetipLists
        ops.loadSetipState("sess-1", "srv-1")
        advanceUntilIdle()
        val beforePush = ops.state.value.setipInspectBySession["sess-1"]!!
        assertTrue(beforePush.needsScriptUpgrade)
        assertEquals("2.0.3", beforePush.version)

        ops.pushSetipLists("sess-1", "srv-1")
        advanceUntilIdle()
        val afterPush = ops.state.value.setipInspectBySession["sess-1"]!!
        assertFalse(afterPush.needsScriptUpgrade)
        assertEquals("2.1.0", afterPush.version)
    }
}
