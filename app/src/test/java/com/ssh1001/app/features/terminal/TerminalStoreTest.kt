package com.ssh1001.app.features.terminal

import com.ssh1001.app.FakeCoreBridgeClient
import com.ssh1001.app.core.AppSettings
import com.ssh1001.app.core.CompletionItem
import com.ssh1001.app.core.ComposeImageUpdateItem
import com.ssh1001.app.core.ComposeUpdatePrompt
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.CoreJson
import com.ssh1001.app.core.HostMetrics
import com.ssh1001.app.core.LocalSettings
import com.ssh1001.app.core.RemoteProxyStatus
import com.ssh1001.app.core.RpcResult
import com.ssh1001.app.core.ServerView
import com.ssh1001.app.core.SessionInfo
import com.ssh1001.app.core.SessionStatus
import com.ssh1001.app.core.SetipSyncPromptEvent
import com.ssh1001.app.core.parseEventBatch
import com.ssh1001.app.core.sessionProxyGetStatus
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
class TerminalStoreTest {

    private val directExecutor = Executor { it.run() }

    private fun sampleServer(id: String = "srv-1", defaultPath: String = ""): ServerView = ServerView(
        id = id,
        name = "Prod-1",
        host = "10.0.0.1",
        port = 22,
        username = "root",
        defaultRemotePath = defaultPath
    )

    @Test
    fun openSessionCallsConnectServerAndRegistersController() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        val info = SessionInfo(
            sessionId = "sess-1",
            serverId = "srv-1",
            serverName = "Prod-1",
            host = "10.0.0.1",
            port = 22,
            username = "root",
            status = SessionStatus.CONNECTED,
            sftpReady = true,
            homeDir = "/root"
        )
        core.respond("connectServer", CoreJson.json.encodeToString(info))
        val keepAliveCounts = mutableListOf<Int>()
        val store = TerminalStore(
            core = core,
            scope = backgroundScope,
            toaster = Toaster(),
            appSettings = MutableStateFlow(AppSettings(keywordHighlightEnabled = false)),
            localSettings = MutableStateFlow(LocalSettings()),
            keepAlive = { keepAliveCounts += it },
            writeExecutor = directExecutor
        )

        val sid = store.openSession(sampleServer(), cols = 100, rows = 30)
        assertEquals("sess-1", sid)

        val connectCalls = core.callsOf("connectServer")
        assertEquals(1, connectCalls.size)
        assertEquals("srv-1", connectCalls[0].payload["serverId"]?.jsonPrimitive?.content)
        assertEquals(100, connectCalls[0].payload["cols"]?.jsonPrimitive?.int)
        assertEquals(30, connectCalls[0].payload["rows"]?.jsonPrimitive?.int)

        assertEquals("sess-1", store.state.value.activeSessionId)
        assertEquals(listOf("sess-1"), store.sessionIdsFlow().value)
        assertEquals(1, store.activeSessionCount.value)
        assertEquals("/root", store.session("sess-1")?.currentDir)
        assertNotNull(store.controller("sess-1"))
        assertEquals(listOf(1), keepAliveCounts)
    }

    @Test
    fun terminalDataEventFeedsSessionBufferIncludingSplitUtf8() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        val info = SessionInfo(
            sessionId = "sess-utf",
            serverId = "srv-1",
            serverName = "Prod-1",
            status = SessionStatus.CONNECTED,
            homeDir = "/home/op"
        )
        core.respond("connectServer", CoreJson.json.encodeToString(info))
        val store = TerminalStore(
            core = core,
            scope = backgroundScope,
            toaster = Toaster(),
            appSettings = MutableStateFlow(AppSettings(keywordHighlightEnabled = false)),
            localSettings = MutableStateFlow(LocalSettings()),
            writeExecutor = directExecutor
        )
        runCurrent()

        store.openSession(sampleServer())
        // Emit ASCII + a 3-byte UTF-8 CJK character ('中' = E4 B8 AD) split across two events.
        val full = "hello 中文\r\nok".toByteArray(Charsets.UTF_8)
        val splitAt = 7 // inside '中'
        core.emit(CoreEvent.TerminalData("sess-utf", full.copyOfRange(0, splitAt)))
        core.emit(CoreEvent.TerminalData("sess-utf", full.copyOfRange(splitAt, full.size)))
        runCurrent()

        val text = store.controller("sess-utf")?.extractPlainText().orEmpty()
        assertTrue(text.contains("hello 中文"))
        assertTrue(text.contains("ok"))
    }

    @Test
    fun sendInputSuggestMetricsCwdAndVaultLockClearsEverything() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        val info = SessionInfo(
            sessionId = "sess-2",
            serverId = "srv-2",
            serverName = "Staging",
            status = SessionStatus.CONNECTED,
            homeDir = "/root"
        )
        core.respond("connectServer", CoreJson.json.encodeToString(info))
        core.respond("setSessionCWD")
        core.respond(
            "suggestCommands",
            CoreJson.json.encodeToString(
                listOf(CompletionItem(command = "docker ps", insertText = "docker ps", source = "subcmd"))
            )
        )
        core.respond(
            "getSessionMetrics",
            CoreJson.json.encodeToString(HostMetrics(sessionId = "sess-2", supported = true, latencyMs = 12, cpuPercent = 25.0))
        )
        val keepAliveCounts = mutableListOf<Int>()
        val store = TerminalStore(
            core = core,
            scope = backgroundScope,
            toaster = Toaster(),
            appSettings = MutableStateFlow(AppSettings(keywordHighlightEnabled = false)),
            localSettings = MutableStateFlow(LocalSettings()),
            keepAlive = { keepAliveCounts += it },
            writeExecutor = directExecutor
        )
        runCurrent()

        store.openSession(sampleServer(id = "srv-2"))

        // Ordered input writes & local input tracking
        store.sendInput("sess-2", "doc")
        assertEquals(1, core.writes.size)
        assertEquals("sess-2", core.writes[0].first)
        assertEquals("doc", core.writes[0].second.toString(Charsets.UTF_8))
        assertEquals("doc", store.controller("sess-2")?.currentInputLine?.value)

        // Go-backed autocomplete (debounced 70ms)
        store.requestCompletions("sess-2", "doc")
        advanceTimeBy(80L)
        runCurrent()
        assertEquals(1, core.callsOf("suggestCommands").size)
        assertEquals(listOf("docker ps"), store.state.value.completions.map { it.command })

        // OSC 7 CWD syncs to state and notifies Go via setSessionCWD
        core.emit(CoreEvent.TerminalData("sess-2", "\u001B]7;file://host/var/log\u0007".toByteArray(Charsets.UTF_8)))
        runCurrent()
        assertEquals("/var/log", store.session("sess-2")?.currentDir)
        assertEquals("/var/log", core.callsOf("setSessionCWD").single().payload["remotePath"]?.jsonPrimitive?.content)

        // Metrics poll
        store.refreshMetrics("sess-2")
        assertEquals(12L, store.session("sess-2")?.metrics?.latencyMs)

        // Vault lock drops sessions, controllers, completions, sessionIds and resets keepAlive to 0
        store.onVaultLocked()
        assertTrue(store.state.value.sessions.isEmpty())
        assertNull(store.state.value.activeSessionId)
        assertTrue(store.state.value.completions.isEmpty())
        assertTrue(store.sessionIdsFlow().value.isEmpty())
        assertEquals(0, store.activeSessionCount.value)
        assertNull(store.controller("sess-2"))
        assertEquals(listOf(1, 0), keepAliveCounts)

        // Late TerminalData for a locked/closed session must not resurrect a controller
        core.emit(CoreEvent.TerminalData("sess-2", "late".toByteArray(Charsets.UTF_8)))
        runCurrent()
        assertNull(store.controller("sess-2"))
    }

    @Test
    fun connectFailureShowsToastAndCleansPlaceholder() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        core.fail("connectServer", "认证失败", "auth")
        val toaster = Toaster()
        val toasts = mutableListOf<String>()
        val collectJob = backgroundScope.launch { toaster.events.collect { toasts += it } }
        runCurrent()

        val store = TerminalStore(
            core = core,
            scope = backgroundScope,
            toaster = toaster,
            appSettings = MutableStateFlow(AppSettings()),
            localSettings = MutableStateFlow(LocalSettings()),
            writeExecutor = directExecutor
        )

        val sid = store.openSession(sampleServer())
        runCurrent()
        assertNull(sid)
        assertTrue(store.state.value.sessions.isEmpty())
        assertNull(store.state.value.activeSessionId)
        assertEquals(listOf("认证失败"), toasts)
        collectJob.cancel()
    }

    @Test
    fun broadcastTerminalInputRoutesToConnectedTabsAndAutoDisablesBelowTwo() = runTest(UnconfinedTestDispatcher()) {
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
            com.ssh1001.app.core.RpcResult(
                ok = true,
                data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(info))
            )
        }
        core.respond("broadcastTerminalInput", "2")
        core.respond("disconnectSession")

        val store = TerminalStore(
            core = core,
            scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
            toaster = Toaster(),
            appSettings = MutableStateFlow(AppSettings(keywordHighlightEnabled = false)),
            localSettings = MutableStateFlow(LocalSettings()),
            writeExecutor = directExecutor
        )

        store.openSession(sampleServer(id = "srv-1"))
        // With only 1 session, enabling broadcast stays false
        store.toggleBroadcast()
        assertFalse(store.state.value.broadcastEnabled)

        store.openSession(sampleServer(id = "srv-2"))
        store.toggleBroadcast()
        assertTrue(store.state.value.broadcastEnabled)

        store.sendInput("sess-1", "ls -la")
        advanceUntilIdle()
        assertTrue(core.writes.isEmpty())
        val bcast = core.callsOf("broadcastTerminalInput").single().payload
        assertEquals(listOf("sess-1", "sess-2"), bcast["sessionIds"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("ls -la", bcast["data"]!!.jsonPrimitive.content)
        assertEquals("ls -la", store.controller("sess-1")?.currentInputLine?.value)
        assertEquals("ls -la", store.controller("sess-2")?.currentInputLine?.value)

        // Automatic DSR/DA replies MUST write only to originating session and NEVER broadcast or pollute inputLine
        core.emit(CoreEvent.TerminalData("sess-1", "\u001B[5n".toByteArray(Charsets.UTF_8)))
        advanceUntilIdle()
        assertEquals(1, core.callsOf("broadcastTerminalInput").size)
        assertEquals(1, core.writes.size)
        assertEquals("sess-1", core.writes[0].first)
        assertEquals("\u001B[0n", core.writes[0].second.toString(Charsets.UTF_8))
        assertEquals("ls -la", store.controller("sess-1")?.currentInputLine?.value)
        assertEquals("ls -la", store.controller("sess-2")?.currentInputLine?.value)

        // Closing one session drops below 2 tabs and auto-disables broadcast
        store.closeSession("sess-2")
        advanceUntilIdle()
        assertFalse(store.state.value.broadcastEnabled)
    }

    @Test
    fun reconnectResetsStaleCwdAndRunShortcutRespectsBroadcast() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        var seq = 0
        core.respondWith("connectServer") {
            seq++
            val info = SessionInfo(
                sessionId = "sess-$seq",
                serverId = "srv-$seq",
                serverName = "Node-$seq",
                status = SessionStatus.CONNECTED,
                homeDir = "/home/user$seq"
            )
            com.ssh1001.app.core.RpcResult(
                ok = true,
                data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(info))
            )
        }
        core.respond("disconnectSession")
        core.respond("runShortcut", "true")
        core.respond("broadcastTerminalInput", "2")
        core.respond("setSessionCWD")

        val store = TerminalStore(
            core = core,
            scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
            toaster = Toaster(),
            appSettings = MutableStateFlow(AppSettings(keywordHighlightEnabled = false, sftpFollowTerminal = false)),
            localSettings = MutableStateFlow(LocalSettings()),
            writeExecutor = directExecutor
        )

        store.openSession(sampleServer(id = "srv-1"))
        core.emit(CoreEvent.SessionCwd("sess-1", "/var/www/stale"))
        advanceUntilIdle()
        assertEquals("/var/www/stale", store.session("sess-1")?.currentDir)

        // Reconnect sess-1 -> becomes sess-2 with fresh homeDir "/home/user2" instead of stale "/var/www/stale"
        store.reconnectSession("sess-1")
        advanceUntilIdle()
        assertNull(store.session("sess-1"))
        assertEquals("sess-2", store.state.value.activeSessionId)
        assertEquals("/home/user2", store.session("sess-2")?.currentDir)

        // Open a second tab and enable broadcast -> runShortcut executes on all connected broadcast targets
        store.openSession(sampleServer(id = "srv-3"))
        store.toggleBroadcast()
        assertTrue(store.state.value.broadcastEnabled)
        assertEquals(listOf("sess-2", "sess-3"), store.state.value.broadcastTargetIds)

        var refreshed = 0
        assertTrue(store.runShortcut("sess-2", "sc-1", execute = true, onSuccess = { refreshed++ }))
        advanceUntilIdle()
        val scCalls = core.callsOf("runShortcut")
        assertEquals(2, scCalls.size)
        assertEquals(listOf("sess-2", "sess-3"), scCalls.map { it.payload["sessionId"]!!.jsonPrimitive.content })
        assertEquals(1, refreshed)

        // Heredoc multi-line script splitting preserves blank/# lines inside heredoc body
        val heredocLines = TerminalScriptFormat.splitScriptExecLines(
            "# comment\ncat <<'EOF' > /tmp/a\n\n# keep\nhello\nEOF\necho done\n"
        )
        assertEquals(listOf("cat <<'EOF' > /tmp/a", "", "# keep", "hello", "EOF", "echo done"), heredocLines)
    }

    @Test
    fun composeUpdatePromptBarSlotDirectProxyDismissAndCwdTransitionHide() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        core.respondWith("connectServer") {
            val info = SessionInfo(
                sessionId = "sess-1",
                serverId = "srv-1",
                serverName = "Docker-1",
                status = SessionStatus.CONNECTED,
                homeDir = "/opt/app"
            )
            RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(info)))
        }
        core.respond("composeRunUpdate", "true")
        core.respond("setipPushLists", """{"serverId":"srv-1","mode":"local","rules":[],"lastPushedListAt":"2026-12-08T00:00:00Z"}""")

        val store = TerminalStore(
            core = core,
            scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
            toaster = Toaster(),
            appSettings = MutableStateFlow(AppSettings()),
            localSettings = MutableStateFlow(LocalSettings()),
            writeExecutor = directExecutor
        )

        store.openSession(ServerView(id = "srv-1", name = "Docker-1", defaultRemotePath = "/opt/app"))

        // 1. Parse & emit compose:update-available
        val rawAvailable = """
            [{
              "type":"compose:update-available",
              "sessionId":"sess-1",
              "dir":"/opt/app",
              "composePrompt":{
                "sessionId":"sess-1",
                "serverId":"srv-1",
                "dir":"/opt/app",
                "composeFile":"docker-compose.yml",
                "images":[{"service":"web","image":"nginx:alpine","hasUpdate":true}],
                "checkedAt":"2026-12-08T00:00:00Z"
              }
            }]
        """.trimIndent()
        val parsedAvail = parseEventBatch(rawAvailable)
        assertEquals(1, parsedAvail.size)
        assertTrue(parsedAvail[0] is CoreEvent.ComposeUpdateAvailable)

        core.emit(parsedAvail[0])
        runCurrent()

        val activePrompt = store.state.value.activeComposePrompt("sess-1", "/opt/app")
        assertNotNull(activePrompt)
        assertEquals("nginx:alpine", activePrompt!!.images.first().image)

        // 2. Progress event occupies slot while !done and clears when done
        val rawProgress = """
            [{
              "type":"compose:update-progress",
              "sessionId":"sess-1",
              "dir":"/opt/app",
              "composeProgress":{"sessionId":"sess-1","dir":"/opt/app","mode":"proxy","stage":"pull","percent":48,"message":"拉取镜像 48%","done":false}
            }]
        """.trimIndent()
        core.emit(parseEventBatch(rawProgress).single())
        runCurrent()
        assertEquals("拉取镜像 48%", store.state.value.activeComposeProgress("sess-1")?.message)

        // 3. Proxy update action dispatches composeRunUpdate with mode="proxy"
        store.runComposeUpdate("sess-1", "proxy")
        advanceUntilIdle()
        val runCall = core.callsOf("composeRunUpdate").single().payload
        assertEquals("sess-1", runCall["sessionId"]?.jsonPrimitive?.content)
        assertEquals("/opt/app", runCall["dir"]?.jsonPrimitive?.content)
        assertEquals("proxy", runCall["mode"]?.jsonPrimitive?.content)
        assertEquals("nginx:alpine", runCall["images"]?.jsonArray?.single()?.jsonPrimitive?.content)
        assertNull(store.state.value.activeComposePrompt("sess-1", "/opt/app"))

        // 4. Re-emit prompt and test Direct update mode="direct"
        core.emit(parsedAvail[0])
        runCurrent()
        assertNotNull(store.state.value.activeComposePrompt("sess-1", "/opt/app"))
        store.runComposeUpdate("sess-1", "direct")
        advanceUntilIdle()
        assertEquals("direct", core.callsOf("composeRunUpdate").last().payload["mode"]?.jsonPrimitive?.content)

        // 5. Re-emit prompt and test Dismiss ('✕') records "$sessionId|$dir" in dismissedComposeDirs
        core.emit(parsedAvail[0])
        runCurrent()
        assertNotNull(store.state.value.activeComposePrompt("sess-1", "/opt/app"))
        store.dismissComposePrompt("sess-1", "/opt/app")
        assertTrue("sess-1|/opt/app" in store.state.value.dismissedComposeDirs)
        assertNull(store.state.value.activeComposePrompt("sess-1", "/opt/app"))

        // 6. Move to /srv/api, emit prompt there, then transition CWD to /var/log -> auto-hides & clears!
        core.emit(CoreEvent.SessionCwd("sess-1", "/srv/api"))
        runCurrent()
        core.emit(
            CoreEvent.ComposeUpdateAvailable(
                ComposeUpdatePrompt(
                    sessionId = "sess-1",
                    serverId = "srv-1",
                    dir = "/srv/api",
                    composeFile = "compose.yml",
                    images = listOf(ComposeImageUpdateItem(service = "api", image = "ghcr.io/org/api:latest", hasUpdate = true))
                )
            )
        )
        runCurrent()
        assertNotNull(store.state.value.activeComposePrompt("sess-1"))

        core.emit(CoreEvent.SessionCwd("sess-1", "/var/log"))
        runCurrent()
        assertNull(store.state.value.activeComposePrompt("sess-1"))
        assertFalse("sess-1" in store.state.value.composePromptsBySession)

        // 7. compose:update-cleared event clears active prompt
        core.emit(CoreEvent.SessionCwd("sess-1", "/srv/db"))
        core.emit(
            CoreEvent.ComposeUpdateAvailable(
                ComposeUpdatePrompt(
                    sessionId = "sess-1",
                    serverId = "srv-1",
                    dir = "/srv/db",
                    composeFile = "docker-compose.yml",
                    images = listOf(ComposeImageUpdateItem(service = "db", image = "postgres:16", hasUpdate = true))
                )
            )
        )
        runCurrent()
        assertNotNull(store.state.value.activeComposePrompt("sess-1"))

        val clearedBatch = parseEventBatch("""[{"type":"compose:update-cleared","sessionId":"sess-1","dir":"/srv/db"}]""")
        core.emit(clearedBatch.single())
        runCurrent()
        assertNull(store.state.value.activeComposePrompt("sess-1"))

        // 8. setip:sync-prompt event parsing, push action & dismiss
        val setipBatch = parseEventBatch(
            """[{"type":"setip:sync-prompt","sessionId":"sess-1","setipPrompt":{"sessionId":"sess-1","serverId":"srv-1","serverName":"Docker-1","needsListRefresh":true}}]"""
        )
        core.emit(setipBatch.single())
        runCurrent()
        assertNotNull(store.state.value.activeSetipPrompt("sess-1"))
        store.pushSetipListsFromPrompt("sess-1")
        advanceUntilIdle()
        assertEquals(1, core.callsOf("setipPushLists").size)
        assertNull(store.state.value.activeSetipPrompt("sess-1"))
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
}
