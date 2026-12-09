package com.gravityssh.app

import com.gravityssh.app.core.AppSettings
import com.gravityssh.app.core.CoreEvent
import com.gravityssh.app.core.CoreJson
import com.gravityssh.app.core.LocalSettings
import com.gravityssh.app.core.ProxyDownloadProgressEvent
import com.gravityssh.app.core.ProxyDownloadRequest
import com.gravityssh.app.core.ProxyDownloadResult
import com.gravityssh.app.core.RemoteProxyStatus
import com.gravityssh.app.core.RpcResult
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.core.SessionInfo
import com.gravityssh.app.core.SessionStatus
import com.gravityssh.app.core.SetipInspectResult
import com.gravityssh.app.core.SetipListCacheStatus
import com.gravityssh.app.core.SetipRunMode
import com.gravityssh.app.core.SetipServerConfig
import com.gravityssh.app.core.SetipSyncPromptEvent
import com.gravityssh.app.core.parseEventBatch
import com.gravityssh.app.core.sessionProxyDownload
import com.gravityssh.app.core.sessionProxyGetStatus
import com.gravityssh.app.core.sessionProxySetEnabled
import com.gravityssh.app.core.sessionProxySystemUpdate
import com.gravityssh.app.features.ops.DEFAULT_SETIP_PROVINCES
import com.gravityssh.app.features.ops.OpsStore
import com.gravityssh.app.features.ops.formatRemoteProxyPortRouteSummary
import com.gravityssh.app.features.ops.formatRemoteProxyRouteLabel
import com.gravityssh.app.features.ops.formatSetipVersionBadges
import com.gravityssh.app.features.terminal.TerminalStore
import com.gravityssh.app.features.terminal.formatSetipSyncPromptText
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
class V250ProxyAndSetipTest {

    private val directExecutor = Executor { it.run() }

    @Test
    fun v250ModelsJsonSerializationAndCoreEventEnvelopeParsing() {
        // 1. RemoteProxyStatus wire JSON round-trip
        val proxyJson = """
            {
              "sessionId":"sess-1",
              "enabled":true,
              "listenPort":38123,
              "httpProxyUrl":"http://127.0.0.1:38123",
              "socksProxyUrl":"socks5h://127.0.0.1:38123",
              "viaAppProxy":true,
              "transport":"ssh-reverse",
              "activeConns":3,
              "bytesTransferred":1048576
            }
        """.trimIndent()
        val decodedProxy = CoreJson.json.decodeFromString<RemoteProxyStatus>(proxyJson)
        assertEquals("sess-1", decodedProxy.sessionId)
        assertTrue(decodedProxy.enabled)
        assertEquals(38123, decodedProxy.listenPort)
        assertEquals("http://127.0.0.1:38123", decodedProxy.httpProxyUrl)
        assertEquals("socks5h://127.0.0.1:38123", decodedProxy.socksProxyUrl)
        assertTrue(decodedProxy.viaAppProxy)
        assertEquals("ssh-reverse", decodedProxy.transport)
        assertEquals(3, decodedProxy.activeConns)
        assertEquals(1048576L, decodedProxy.bytesTransferred)
        assertEquals("全局代理", formatRemoteProxyRouteLabel(true))
        assertEquals("本机直连", formatRemoteProxyRouteLabel(false))
        assertEquals("127.0.0.1:38123 · 全局代理", formatRemoteProxyPortRouteSummary(decodedProxy))

        // 2. ProxyDownloadRequest & ProxyDownloadResult round-trip
        val req = ProxyDownloadRequest(
            sessionId = "sess-1",
            url = "https://raw.githubusercontent.com/org/repo/main/install.sh",
            destPath = "/tmp/install.sh",
            executeInTerminal = true,
            scriptArgs = "--fast"
        )
        val reqDecoded = CoreJson.json.decodeFromString<ProxyDownloadRequest>(CoreJson.json.encodeToString(req))
        assertEquals(req, reqDecoded)

        val resJson = """
            {
              "sessionId":"sess-1",
              "url":"https://raw.githubusercontent.com/org/repo/main/install.sh",
              "savedPath":"/tmp/install.sh",
              "bytesWritten":4096,
              "executed":true
            }
        """.trimIndent()
        val resDecoded = CoreJson.json.decodeFromString<ProxyDownloadResult>(resJson)
        assertEquals("/tmp/install.sh", resDecoded.savedPath)
        assertEquals(4096L, resDecoded.bytesWritten)
        assertTrue(resDecoded.executed)

        // 3. Setip v2.5.0 script version & upgrade fields
        val cfg = CoreJson.json.decodeFromString<SetipServerConfig>(
            """{"serverId":"srv-1","mode":"local","rules":[],"lastPushedListAt":"2026-12-08T01:00:00Z","lastPushedScriptVersion":"2.1.0"}"""
        )
        assertEquals("2.1.0", cfg.lastPushedScriptVersion)

        val cache = CoreJson.json.decodeFromString<SetipListCacheStatus>(
            """{"ready":true,"scriptVersion":"2.1.0","scriptSha256":"deadbeef","fileCount":38,"comboCount":0,"totalBytes":1234,"combos":[],"provinces":[]}"""
        )
        assertEquals("2.1.0", cache.scriptVersion)
        assertEquals("deadbeef", cache.scriptSha256)

        val insp = CoreJson.json.decodeFromString<SetipInspectResult>(
            """{"serverId":"srv-1","installed":true,"version":"2.0.4","localScriptVersion":"3.0.1","needsScriptUpgrade":true,"legacyDetected":true,"arch":"amd64","unconfirmed":false,"mode":"local","rules":[]}"""
        )
        assertEquals("2.0.4", insp.version)
        assertEquals("3.0.1", insp.localScriptVersion)
        assertTrue(insp.needsScriptUpgrade)
        assertTrue(insp.legacyDetected)
        assertEquals("amd64", insp.arch)
        assertFalse(insp.unconfirmed)
        assertEquals("v2.0.4" to "可更新 v3.0.1", formatSetipVersionBadges(insp))
        assertEquals("v3.0.1" to null, formatSetipVersionBadges(insp.copy(version = "v3.0.1", needsScriptUpgrade = false, legacyDetected = false)))

        // 4. CoreEventEnvelope parsing for proxy:session-status, proxy:download-progress & setip:sync-prompt
        val batchRaw = """
            [
              {
                "type":"proxy:session-status",
                "sessionId":"sess-1",
                "remoteProxy":{
                  "sessionId":"sess-1",
                  "enabled":true,
                  "listenPort":41002,
                  "httpProxyUrl":"http://127.0.0.1:41002",
                  "socksProxyUrl":"socks5h://127.0.0.1:41002",
                  "viaAppProxy":false,
                  "transport":"stdio-bridge",
                  "activeConns":1,
                  "bytesTransferred":2048
                }
              },
              {
                "type":"proxy:download-progress",
                "sessionId":"sess-1",
                "path":"/tmp/install.sh",
                "proxyDownload":{
                  "sessionId":"sess-1",
                  "url":"https://example.com/install.sh",
                  "destPath":"/tmp/install.sh",
                  "bytesRead":512,
                  "totalBytes":1024,
                  "percent":50,
                  "message":"正在传输至服务器...",
                  "done":false
                }
              },
              {
                "type":"setip:sync-prompt",
                "sessionId":"sess-1",
                "setipPrompt":{
                  "sessionId":"sess-1",
                  "serverId":"srv-1",
                  "serverName":"HK-1",
                  "serverScriptVersion":"2.0.4",
                  "localScriptVersion":"2.1.0",
                  "needsScriptUpgrade":true,
                  "needsListRefresh":true
                }
              }
            ]
        """.trimIndent()

        val events = parseEventBatch(batchRaw)
        assertEquals(3, events.size)

        val ev0 = events[0] as CoreEvent.ProxySessionStatus
        assertTrue(ev0.status.enabled)
        assertEquals(41002, ev0.status.listenPort)
        assertEquals("stdio-bridge", ev0.status.transport)
        assertFalse(ev0.status.viaAppProxy)

        val ev1 = events[1] as CoreEvent.ProxyDownloadProgress
        assertEquals(50, ev1.progress.percent)
        assertEquals(512L, ev1.progress.bytesRead)
        assertEquals(1024L, ev1.progress.totalBytes)
        assertFalse(ev1.progress.done)

        val ev2 = events[2] as CoreEvent.SetipSyncPrompt
        assertEquals("2.0.4", ev2.prompt.serverScriptVersion)
        assertEquals("2.1.0", ev2.prompt.localScriptVersion)
        assertTrue(ev2.prompt.needsScriptUpgrade)
        assertEquals("区域限制可更新 v2.1.0", formatSetipSyncPromptText(ev2.prompt))
        assertEquals(
            "区域列表可更新",
            formatSetipSyncPromptText(ev2.prompt.copy(needsScriptUpgrade = false))
        )
    }

    @Test
    fun coreClientRpcMethodsAndTerminalSessionProxyAndSetipUpgradeFlow() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        var seq = 0
        core.respondWith("connectServer") {
            seq++
            val info = SessionInfo(
                sessionId = "sess-$seq",
                serverId = "srv-$seq",
                serverName = "Node-$seq",
                status = SessionStatus.CONNECTED,
                homeDir = "/root"
            )
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(info)))
        }
        val statusBySession = mutableMapOf(
            "sess-1" to RemoteProxyStatus(sessionId = "sess-1", enabled = false),
            "sess-2" to RemoteProxyStatus(sessionId = "sess-2", enabled = true, listenPort = 39999, viaAppProxy = true)
        )
        core.respondWith("sessionProxyGetStatus") { payload ->
            val sid = CoreJson.json.parseToJsonElement(payload).let {
                (it as kotlinx.serialization.json.JsonObject)["sessionId"]!!.jsonPrimitive.content
            }
            val st = statusBySession[sid] ?: RemoteProxyStatus(sessionId = sid, enabled = false)
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(st)))
        }
        core.respondWith("sessionProxySetEnabled") { payload ->
            val obj = CoreJson.json.parseToJsonElement(payload) as kotlinx.serialization.json.JsonObject
            val sid = obj["sessionId"]!!.jsonPrimitive.content
            val en = obj["enabled"]!!.jsonPrimitive.boolean
            val updated = RemoteProxyStatus(
                sessionId = sid,
                enabled = en,
                listenPort = if (en) 35555 else 0,
                httpProxyUrl = if (en) "http://127.0.0.1:35555" else "",
                socksProxyUrl = if (en) "socks5h://127.0.0.1:35555" else "",
                viaAppProxy = true,
                transport = if (en) "ssh-reverse" else ""
            )
            statusBySession[sid] = updated
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(updated)))
        }
        core.respond(
            "setipPushLists",
            """{"serverId":"srv-1","mode":"local","rules":[],"lastPushedListAt":"2026-12-08T02:00:00Z","lastPushedScriptVersion":"2.1.0"}"""
        )

        // Direct CoreBridgeClient extension checks
        assertFalse(core.sessionProxyGetStatus("sess-1").getOrThrow().enabled)

        val terminal = TerminalStore(
            core = core,
            scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
            toaster = Toaster(),
            appSettings = MutableStateFlow(AppSettings()),
            localSettings = MutableStateFlow(LocalSettings()),
            writeExecutor = directExecutor
        )

        terminal.openSession(ServerView(id = "srv-1", name = "Node-1"))
        advanceUntilIdle()
        assertEquals(false, terminal.state.value.activeRemoteProxy("sess-1")?.enabled)

        // Toggle session proxy on sess-1 -> calls sessionProxySetEnabled(injectEnv=true)
        terminal.toggleSessionProxy("sess-1")
        advanceUntilIdle()
        val enableCall = core.callsOf("sessionProxySetEnabled").single().payload
        assertEquals("sess-1", enableCall["sessionId"]?.jsonPrimitive?.content)
        assertTrue(enableCall["enabled"]!!.jsonPrimitive.boolean)
        assertTrue(enableCall["injectEnv"]!!.jsonPrimitive.boolean)
        assertEquals(true, terminal.state.value.activeRemoteProxy("sess-1")?.enabled)
        assertEquals(35555, terminal.state.value.activeRemoteProxy("sess-1")?.listenPort)

        // Open sess-2 -> refreshes proxy status for sess-2 (port 39999)
        terminal.openSession(ServerView(id = "srv-2", name = "Node-2"))
        advanceUntilIdle()
        assertEquals(39999, terminal.state.value.activeRemoteProxy("sess-2")?.listenPort)

        // Switch active session back to sess-1 -> refreshes status
        terminal.setActiveSessionId("sess-1")
        advanceUntilIdle()
        assertEquals(35555, terminal.state.value.activeRemoteProxy("sess-1")?.listenPort)

        // Live proxy:session-status event updates TerminalStore state immediately
        core.emit(
            CoreEvent.ProxySessionStatus(
                RemoteProxyStatus(sessionId = "sess-1", enabled = false, listenPort = 0)
            )
        )
        runCurrent()
        assertEquals(false, terminal.state.value.activeRemoteProxy("sess-1")?.enabled)

        // Setip script upgrade prompt detection & push
        core.emit(
            CoreEvent.SetipSyncPrompt(
                SetipSyncPromptEvent(
                    sessionId = "sess-1",
                    serverId = "srv-1",
                    serverName = "Node-1",
                    serverScriptVersion = "2.0.4",
                    localScriptVersion = "2.1.0",
                    needsScriptUpgrade = true,
                    needsListRefresh = false
                )
            )
        )
        runCurrent()
        val prompt = terminal.state.value.activeSetipPrompt("sess-1")
        assertNotNull(prompt)
        assertTrue(prompt!!.needsScriptUpgrade)
        assertEquals("区域限制可更新 v2.1.0", formatSetipSyncPromptText(prompt))

        terminal.pushSetipListsFromPrompt("sess-1")
        advanceUntilIdle()
        assertEquals(1, core.callsOf("setipPushLists").size)
        assertNull(terminal.state.value.activeSetipPrompt("sess-1"))
    }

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
