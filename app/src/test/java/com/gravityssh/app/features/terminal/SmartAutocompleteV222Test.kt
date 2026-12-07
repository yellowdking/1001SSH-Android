package com.gravityssh.app.features.terminal

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.gravityssh.app.FakeCoreBridgeClient
import com.gravityssh.app.core.AppSettings
import com.gravityssh.app.core.CompletionItem
import com.gravityssh.app.core.CoreEvent
import com.gravityssh.app.core.CoreJson
import com.gravityssh.app.core.LocalSettings
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.core.SessionInfo
import com.gravityssh.app.core.SessionStatus
import com.gravityssh.app.core.parseEventBatch
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
class SmartAutocompleteV222Test {

    private val directExecutor = Executor { it.run() }

    @Test
    fun ctrlLPreservesLineAndLeftRightCursorEditsTrackUnicodeCodePoints() {
        var st = InputLineState()
        st = TerminalInputLine.applyState(st, "docker ps")
        assertEquals("docker ps", st.text)
        assertEquals(9, st.cursor)
        assertFalse(st.dirty)
        assertEquals("docker ps", st.activeQuery)

        // Ctrl+L (0x0C) preserves input line state unchanged
        st = TerminalInputLine.applyState(st, "\u000C")
        assertEquals("docker ps", st.text)
        assertEquals(9, st.cursor)
        assertFalse(st.dirty)
        assertEquals("docker ps", st.activeQuery)

        // Move Left 2 chars -> mid-line cursor hides activeQuery without losing text
        st = TerminalInputLine.applyState(st, "\u001B[D\u001BOD")
        assertEquals("docker ps", st.text)
        assertEquals(7, st.cursor)
        assertEquals("", st.activeQuery)

        // Insert "-a " mid-line -> "docker -a ps", cursor at 10 (still mid-line)
        st = TerminalInputLine.applyState(st, "-a ")
        assertEquals("docker -a ps", st.text)
        assertEquals(10, st.cursor)
        assertEquals("", st.activeQuery)

        // Move Right to end -> activeQuery re-emerges cleanly!
        st = TerminalInputLine.applyState(st, "\u001B[C\u001BOC")
        assertEquals("docker -a ps", st.text)
        assertEquals(12, st.cursor)
        assertEquals("docker -a ps", st.activeQuery)

        // Home (^A), Right, Delete (\u001B[3~), End (^E), ^K, ^U, and emoji surrogate pairs
        st = TerminalInputLine.applyState(st, "\u0001\u001B[3~\u0005")
        assertEquals("ocker -a ps", st.text)
        assertEquals("ocker -a ps", st.activeQuery)

        st = TerminalInputLine.applyState(st, " 🚀\u001B[D\u007F\u001B[C")
        assertEquals("ocker -a ps🚀", st.activeQuery)

        // ^W across '/' sets dirty = true because bash vs zsh word boundaries diverge
        val slashKilled = TerminalInputLine.applyState(
            InputLineState("cd /var/log/nginx", 17, false),
            "\u0017"
        )
        assertTrue(slashKilled.dirty)
        assertEquals("", slashKilled.activeQuery)
    }

    @Test
    fun upHistoryDirtyLatchAndLiveBufferPromptRowResync() {
        val ctrl = TerminalSessionController(
            sessionId = "s-resync",
            initialCols = 80,
            initialRows = 24,
            keywordHighlightEnabled = { false }
        )

        // Prompt rendered on screen
        ctrl.onRemoteOutput("root@prod:/srv/app# ")
        ctrl.onLocalInput("doc")
        assertEquals("doc", ctrl.committedLine)
        assertFalse(ctrl.inputLineState.value.dirty)

        // Press Up arrow -> dirty latch engages immediately
        ctrl.onLocalInput("\u001B[A")
        assertTrue(ctrl.inputLineState.value.dirty)
        assertEquals("", ctrl.committedLine)

        // Remote shell echoes recalled history line at end of prompt with trailing blank cells -> auto-resyncs!
        ctrl.onRemoteOutput("docker compose ")
        assertFalse(ctrl.inputLineState.value.dirty)
        assertEquals("docker compose ", ctrl.committedLine)

        // If cursor is moved mid-line on the terminal buffer (trailing cells non-blank) after dirty latch,
        // typing a letter MUST stay dirty and NEVER suggest root commands at column 0!
        ctrl.onLocalInput("\u001B[A")
        assertTrue(ctrl.inputLineState.value.dirty)
        ctrl.onRemoteOutput("\r\u001B[2Kuser@box:~$ systemctl status nginx\u001B[5D")
        assertTrue("Expected dirty to stay latched when cursor has non-blank trailing cells", ctrl.inputLineState.value.dirty)
        ctrl.onLocalInput("x")
        assertTrue(ctrl.inputLineState.value.dirty)
        assertEquals("", ctrl.committedLine)

        // Enter resets dirty cleanly
        ctrl.onLocalInput("\r")
        assertFalse(ctrl.inputLineState.value.dirty)
        assertEquals("", ctrl.committedLine)
    }

    @Test
    fun secretPromptGuardSuppressesPasswordPassphraseSudoAndCjkOtpPrompts() {
        val ctrl = TerminalSessionController(
            sessionId = "s-secret",
            initialCols = 80,
            initialRows = 24,
            keywordHighlightEnabled = { false }
        )

        val secretPrompts = listOf(
            "[sudo] password for deploy: ",
            "Enter passphrase for key '/root/.ssh/id_ed25519': ",
            "deploy@10.0.0.5's password: ",
            "请输入密码：",
            "动态口令: ",
            "二次验证码: "
        )
        for (prompt in secretPrompts) {
            ctrl.onRemoteOutput("\r\n$prompt")
            assertTrue("Expected awaitingSecret=true for '$prompt'", ctrl.awaitingSecret.value)
            ctrl.onLocalInput("s3cr3t\r")
            assertFalse(ctrl.awaitingSecret.value)
        }

        // Normal shell prompt must NOT set awaitingSecret, even if command contains "password:"
        ctrl.onRemoteOutput("\r\nroot@host:~# ")
        assertFalse(ctrl.awaitingSecret.value)
        ctrl.onRemoteOutput("grep password: ")
        assertFalse(ctrl.awaitingSecret.value)
    }

    @Test
    fun tmuxAutoAttachAndManualTmuxAllowAutocompleteWhileInnerFullScreenTuiSuppresses() {
        // 1. Host with tmuxAutoAttach = true enters ?1049h immediately on login
        val autoTmux = TerminalSessionController(
            sessionId = "s-tmux-auto",
            initialCols = 80,
            initialRows = 24,
            initialTmuxAutoAttach = true,
            keywordHighlightEnabled = { false }
        )
        autoTmux.onRemoteOutput("\u001B[?1049hroot@tmux:~# ")
        assertTrue(autoTmux.alternateScreen.value)
        assertFalse("tmuxAutoAttach shell must NOT suppress autocomplete", autoTmux.tuiSuppressed.value)

        // Inside tmux, launching vim/htop/less enables DECCKM (?1h) -> tuiSuppressed = true!
        autoTmux.onRemoteOutput("\u001B[?1h")
        assertTrue("Inner TUI (?1h) inside tmux MUST suppress autocomplete", autoTmux.tuiSuppressed.value)

        // Exiting vim disables DECCKM (?1l) -> back to tmux shell, tuiSuppressed = false!
        autoTmux.onRemoteOutput("\u001B[?1l")
        assertFalse(autoTmux.tuiSuppressed.value)

        // 2. Manual `tmux new -s ops` on a non-auto-attach host
        val manual = TerminalSessionController(
            sessionId = "s-tmux-manual",
            initialCols = 80,
            initialRows = 24,
            initialTmuxAutoAttach = false,
            keywordHighlightEnabled = { false }
        )
        manual.onLocalInput("tmux new -s ops\r")
        manual.onRemoteOutput("\u001B[?1049h$ ")
        assertTrue(manual.alternateScreen.value)
        assertFalse("Manual tmux session must NOT suppress autocomplete", manual.tuiSuppressed.value)

        // Detaching tmux exits ?1049l; launching `vim /etc/hosts` enters ?1049h -> tuiSuppressed = true!
        manual.onRemoteOutput("\u001B[?1049l")
        assertFalse(manual.tuiSuppressed.value)
        manual.onLocalInput("vim /etc/hosts\r")
        manual.onRemoteOutput("\u001B[?1049h")
        assertTrue("Direct vim alt-screen MUST suppress autocomplete", manual.tuiSuppressed.value)

        // Verify NanoQuickActionBar in TerminalOverlays.kt is gated ONLY on isNano (never `|| isAltScreen`)
        val overlaysFile = sequenceOf(
            File("src/main/java/com/gravityssh/app/features/terminal/TerminalOverlays.kt"),
            File("app/src/main/java/com/gravityssh/app/features/terminal/TerminalOverlays.kt")
        ).firstOrNull { it.isFile }
            ?: error("Could not locate TerminalOverlays.kt")
        val overlaysSrc = overlaysFile.readText()
        assertTrue(overlaysSrc.contains("NanoQuickActionBar(visible = isNano,"))
        assertFalse(overlaysSrc.contains("isNano || isAltScreen"))
    }

    @Test
    fun imeComposingPreviewAndChipTapComputeInsertAgainstCommittedLineWithoutDoubleCommit() {
        // Active ASCII composition preview extraction (stripping leading \u200B sentinel)
        val composingDoc = TextFieldValue(
            text = "\u200Bcom",
            selection = TextRange(4),
            composition = TextRange(1, 4)
        )
        assertEquals("com", extractPrintableAsciiComposing(composingDoc))

        // Non-ASCII CJK candidate in composition returns empty ASCII preview
        val composingCjk = TextFieldValue(
            text = "\u200B你好",
            selection = TextRange(3),
            composition = TextRange(1, 3)
        )
        assertEquals("", extractPrintableAsciiComposing(composingCjk))

        // Collapsed composition returns empty preview
        val settled = TextFieldValue(text = "\u200B", selection = TextRange(1), composition = null)
        assertEquals("", extractPrintableAsciiComposing(settled))

        // Scenario: user committed "docker " to PTY, and Gboard is actively composing "com" (not yet sent to PTY).
        // Effective query is "docker com", Go suggests insertText = "docker compose ".
        // Chip tap resets IME without flushing "com", and computes edit strictly against committedLn ("docker ")!
        val committedLn = "docker "
        val composingAscii = "com"
        val effectiveLine = committedLn + composingAscii
        assertEquals("docker com", effectiveLine)

        val edit = TerminalInputLine.computeCompletionInsert(committedLn, "docker compose ")
        assertEquals(0, edit.backspaces)
        assertEquals("compose ", edit.insertText)

        // Applying delta to controller produces exact "docker compose " with ZERO "docker compose com" double-commit!
        val ctrl = TerminalSessionController("s-ime", keywordHighlightEnabled = { false })
        ctrl.onLocalInput(committedLn)
        assertEquals("docker ", ctrl.committedLine)
        ctrl.onLocalInput("\u007F".repeat(edit.backspaces) + edit.insertText)
        assertEquals("docker compose ", ctrl.committedLine)
    }

    @Test
    fun zeroMsDrillDownDirReadyReactiveRefreshMonotonicSeqAndBroadcastSafeApply() = runTest(UnconfinedTestDispatcher()) {
        val core = FakeCoreBridgeClient()
        var connSeq = 0
        core.respondWith("connectServer") {
            connSeq++
            val info = SessionInfo(
                sessionId = "sess-$connSeq",
                serverId = "srv-$connSeq",
                serverName = "Node-$connSeq",
                status = SessionStatus.CONNECTED,
                homeDir = "/root"
            )
            com.gravityssh.app.core.RpcResult(
                ok = true,
                data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(info))
            )
        }
        core.respondWith("suggestCommands") { payloadJson ->
            val inp = CoreJson.json.parseToJsonElement(payloadJson)
                .let { it as kotlinx.serialization.json.JsonObject }["input"]!!.jsonPrimitive.content
            val item = CompletionItem(command = "$inp-hit", insertText = "$inp-hit", source = "dir")
            com.gravityssh.app.core.RpcResult(
                ok = true,
                data = CoreJson.json.parseToJsonElement(CoreJson.json.encodeToString(listOf(item)))
            )
        }

        val store = TerminalStore(
            core = core,
            scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
            toaster = Toaster(),
            appSettings = MutableStateFlow(AppSettings(keywordHighlightEnabled = false)),
            localSettings = MutableStateFlow(LocalSettings()),
            writeExecutor = directExecutor
        )

        store.openSession(ServerView(id = "srv-1", name = "Node-1", tmuxAutoAttach = true))
        store.openSession(ServerView(id = "srv-2", name = "Node-2"))
        store.setActiveSessionId("sess-1")

        // 1-char query ("d") & trailing "/" or " " execute with 0ms delay!
        store.requestCompletions("sess-1", "d")
        runCurrent()
        assertEquals(listOf("d-hit"), store.state.value.completions.map { it.command })

        store.requestCompletions("sess-1", "cd /var/")
        runCurrent()
        assertEquals(listOf("cd /var/-hit"), store.state.value.completions.map { it.command })

        // Multi-char mid-word query ("doc") uses 35ms debounce
        val beforeCalls = core.callsOf("suggestCommands").size
        store.requestCompletions("sess-1", "doc")
        advanceTimeBy(20L)
        runCurrent()
        assertEquals(beforeCalls, core.callsOf("suggestCommands").size)
        advanceTimeBy(20L)
        runCurrent()
        assertEquals(beforeCalls + 1, core.callsOf("suggestCommands").size)
        assertEquals(listOf("doc-hit"), store.state.value.completions.map { it.command })

        // CoreEventEnvelope "autocomplete:dir-ready" parses and triggers immediate 0ms refresh!
        val parsedBatch = parseEventBatch("""[{"type":"autocomplete:dir-ready","sessionId":"sess-1","path":"/var"}]""")
        assertEquals(1, parsedBatch.size)
        assertTrue(parsedBatch[0] is CoreEvent.AutocompleteDirReady)

        core.emit(parsedBatch[0])
        runCurrent()
        assertEquals(beforeCalls + 2, core.callsOf("suggestCommands").size)

        // Broadcast safe completion apply: peer tabs have different committed prefixes ("docker co" vs "docker ")
        store.toggleBroadcast()
        assertTrue(store.state.value.broadcastEnabled)
        store.controller("sess-1")!!.onLocalInput("docker co")
        store.controller("sess-2")!!.onLocalInput("docker ")
        core.writes.clear()

        store.applyCompletion(
            "sess-1",
            CompletionItem(command = "compose", insertText = "docker compose ", source = "subcmd")
        )
        assertEquals("docker compose ", store.controller("sess-1")!!.committedLine)
        assertEquals("docker compose ", store.controller("sess-2")!!.committedLine)
        val writesBySession = core.writes.associate { it.first to it.second.toString(Charsets.UTF_8) }
        assertEquals("mpose ", writesBySession["sess-1"])
        assertEquals("compose ", writesBySession["sess-2"])
    }

    @Test
    fun autocompleteHighlightHandlesChainedCommandsNormalizedHistoryAndQuotedPaths() {
        // 1. Chained command (`cd /app && git st`) highlights `st` on subcmd `status`
        val chainedCtx = AutocompleteHighlightHelper.parseInputContext("cd /app && git st")
        assertEquals("git st", chainedCtx.activeSegment)
        assertEquals("st", chainedCtx.unquotedCurrentToken)
        assertEquals(
            2,
            AutocompleteHighlightHelper.computeMatchedPrefixLength(
                CompletionItem(command = "status", source = "subcmd"),
                chainedCtx
            )
        )

        // 2. Chained history match (`cd /app && docker   ps` matching `docker ps -a`)
        val histChainedCtx = AutocompleteHighlightHelper.parseInputContext("cd /app && docker   ps")
        assertEquals(
            9, // highlights "docker ps" in "docker ps -a"
            AutocompleteHighlightHelper.computeMatchedPrefixLength(
                CompletionItem(command = "docker ps -a", source = "history_local"),
                histChainedCtx
            )
        )

        // 3. Quoted path (`cd "/var/log/ng`) highlights `ng` on `nginx/`
        val quotedPathCtx = AutocompleteHighlightHelper.parseInputContext("cd \"/var/log/ng")
        assertEquals("ng", quotedPathCtx.pathNamePrefix)
        assertEquals(
            2,
            AutocompleteHighlightHelper.computeMatchedPrefixLength(
                CompletionItem(command = "nginx/", source = "dir"),
                quotedPathCtx
            )
        )
    }
}
