package com.gravityssh.app.features.terminal

import com.gravityssh.app.FakeCoreBridgeClient
import com.gravityssh.app.core.AppSettings
import com.gravityssh.app.core.CompletionItem
import com.gravityssh.app.core.CoreEvent
import com.gravityssh.app.core.CoreJson
import com.gravityssh.app.core.HostMetrics
import com.gravityssh.app.core.LocalSettings
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.core.SessionInfo
import com.gravityssh.app.core.SessionStatus
import com.gravityssh.app.shared.Toaster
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
            com.gravityssh.app.core.RpcResult(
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
            com.gravityssh.app.core.RpcResult(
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
}
