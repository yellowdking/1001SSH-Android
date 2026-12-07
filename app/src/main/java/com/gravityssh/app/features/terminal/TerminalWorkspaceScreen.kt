package com.gravityssh.app.features.terminal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle as collectState
import androidx.lifecycle.repeatOnLifecycle
import com.gravityssh.app.core.SessionStatus
import com.gravityssh.app.features.hosts.HostsStore
import com.gravityssh.app.features.ops.OpsStore
import com.gravityssh.app.features.settings.SettingsStore
import com.gravityssh.app.features.sftp.SftpStore
import com.gravityssh.app.features.tools.ToolsStore
import com.gravityssh.app.features.tunnels.TunnelsStore
import com.gravityssh.app.shared.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private const val METRICS_POLL_MS = 3000L

private data class ActiveTabMeta(
    val sessionId: String,
    val serverId: String,
    val serverName: String,
    val homeDir: String,
    val currentDir: String,
    val viaSummary: String,
    val status: String
)

private fun TerminalSession?.toMeta(): ActiveTabMeta? = this?.let {
    ActiveTabMeta(
        sessionId = it.sessionId,
        serverId = it.serverId,
        serverName = it.serverName,
        homeDir = it.homeDir,
        currentDir = it.currentDir,
        viaSummary = it.viaSummary,
        status = it.status
    )
}

@Composable
fun TerminalWorkspaceScreen(
    terminal: TerminalStore,
    sftp: SftpStore,
    tools: ToolsStore,
    hosts: HostsStore,
    tunnels: TunnelsStore,
    ops: OpsStore,
    settings: SettingsStore,
    onJumpToServers: () -> Unit,
    onOverlayOpenChange: (Boolean) -> Unit
) {
    val cfg by settings.appSettings.collectState()
    val local by settings.localSettings.collectState()
    val tab by remember(terminal) {
        terminal.state.map { it.activeSession.toMeta() }.distinctUntilChanged()
    }.collectState(initialValue = terminal.state.value.activeSession.toMeta())
    val completions by remember(terminal) {
        terminal.state.map { it.completions }.distinctUntilChanged()
    }.collectState(initialValue = terminal.state.value.completions)
    val sessionCount by remember(terminal) {
        terminal.state.map { it.sessions.size }.distinctUntilChanged()
    }.collectState(initialValue = terminal.state.value.sessions.size)
    val broadcastEnabled by remember(terminal) {
        terminal.state.map { it.broadcastEnabled }.distinctUntilChanged()
    }.collectState(initialValue = terminal.state.value.broadcastEnabled)
    val broadcastTargetCount by remember(terminal) {
        terminal.state.map { it.broadcastTargetIds.size }.distinctUntilChanged()
    }.collectState(initialValue = terminal.state.value.broadcastTargetIds.size)
    val runningTunnelCount by tunnels.runningCount.collectState()

    val clip = LocalClipboardManager.current
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val imeVisible by remember(density, imeInsets) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val imeFocusRequester = remember { FocusRequester() }

    val sid = tab?.sessionId
    var fSp by remember(cfg.terminalFontSize) { mutableFloatStateOf(cfg.terminalFontSize.toFloat()) }
    var cOn by remember(sid) { mutableStateOf(false) }
    var aOn by remember(sid) { mutableStateOf(false) }
    var mk by remember(sid) { mutableStateOf(false) }
    var sr by remember(sid) { mutableStateOf(false) }
    var sq by remember(sid) { mutableStateOf("") }
    var sf by remember(sid) { mutableStateOf(false) }
    var tn by remember(sid) { mutableStateOf(false) }
    var op by remember(sid) { mutableStateOf(false) }
    var dt by remember(sid) { mutableStateOf<Int?>(null) }
    var ps by remember(sid) { mutableStateOf<Pair<String, PasteInspection>?>(null) }
    var sel by remember(sid) { mutableStateOf<TextSelection?>(null) }
    var off by remember(sid) { mutableIntStateOf(0) }
    var dis by remember(sid) { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            onOverlayOpenChange(false)
        }
    }

    val onSelectSession: (String) -> Unit = remember(terminal) { { id -> terminal.setActiveSessionId(id) } }
    val onCloseSession: (String) -> Unit = remember(terminal) { { id -> terminal.closeSession(id) } }

    val activeTab = tab
    val ctrl = activeTab?.let { terminal.controller(it.sessionId) }
    if (activeTab == null) {
        SideEffect {
            onOverlayOpenChange(false)
        }
        EmptyTerminalPlaceholder(onJumpToServers)
        return
    }
    if (ctrl == null) {
        SideEffect {
            onOverlayOpenChange(false)
        }
        Column(Modifier.fillMaxSize().background(AgBg)) {
            SessionTabsStripObserver(terminal, activeTab.sessionId, onSelectSession, onCloseSession)
        }
        return
    }
    SideEffect {
        onOverlayOpenChange(sf)
    }
    val activeSid = activeTab.sessionId
    LaunchedEffect(activeSid, ctrl) {
        off = 0; dis = null; sel = null
    }

    val ln by ctrl.currentInputLine.collectState()
    val bk by ctrl.bracketedPaste.collectState()
    val alt by ctrl.alternateScreen.collectState()
    val nn by ctrl.nanoDetected.collectState()
    LaunchedEffect(alt) { sel = null }

    val connected = activeTab.status == SessionStatus.CONNECTED
    val tm = remember(local.touchCursorMode) { TouchCursorMode.fromId(local.touchCursorMode) }
    val ts = remember(local.touchCursorSensitivity) { TouchSensitivity.fromId(local.touchCursorSensitivity) }

    LaunchedEffect(activeSid, ln, alt, connected, cfg.autocompleteEnabled) {
        if (alt || !connected || !cfg.autocompleteEnabled || ln.isBlank()) {
            terminal.clearCompletions()
        } else {
            terminal.requestCompletions(activeSid, ln)
        }
    }
    val sg = if (alt) emptyList() else completions

    val send: (String) -> Unit = { t ->
        if (sel != null) sel = null
        terminal.sendInput(activeSid, t)
    }

    val sendWithModifiers: (String) -> Unit = { raw ->
        val out = applyTerminalModifiers(raw, cOn, aOn)
        cOn = false
        aOn = false
        off = 0
        send(out)
    }

    val sendArrowWithModifiers: (CursorDir, Boolean, Boolean) -> Unit = { dir, hwCtrl, hwAlt ->
        val useCtrl = hwCtrl || cOn
        val useAlt = hwAlt || aOn
        cOn = false
        aOn = false
        off = 0
        sel = null
        if (useCtrl || useAlt) {
            send(applyArrowModifiers(dir, useCtrl, useAlt))
        } else {
            ctrl.sendArrow(dir, 1)
        }
    }

    val toggleKeyboard: () -> Unit = {
        if (imeVisible) {
            keyboard?.hide()
        } else {
            runCatching { imeFocusRequester.requestFocus() }
            keyboard?.show()
        }
    }

    val deliverPaste: (String) -> Unit = { t ->
        cOn = false
        aOn = false
        off = 0
        send(formatPastePayload(t, bk))
    }
    val onPickSuggestion = remember(activeSid, ln, terminal) {
        { item: com.gravityssh.app.core.CompletionItem ->
            val e = TerminalInputLine.computeCompletionInsert(ln, item.insertText)
            dis = if (item.insertText.endsWith("/") || item.insertText.endsWith(" ")) null else item.insertText
            if (sel != null) sel = null
            terminal.sendInput(activeSid, "\u007F".repeat(e.backspaces) + e.insertText)
        }
    }
    val onDismissSuggestion = remember(ln) { { dis = ln } }
    val ac = remember(alt, dis, ln, sg, onPickSuggestion, onDismissSuggestion) {
        FloatingAutocompleteState(
            visible = !alt && dis != ln,
            suggestions = sg,
            onPick = onPickSuggestion,
            onDismiss = onDismissSuggestion,
            inputLine = ln
        )
    }

    val acPopupOpen = ac.visible && ac.suggestions.isNotEmpty() && off == 0 && sel == null
    BackHandler(enabled = sel != null || sr || mk || acPopupOpen) {
        when {
            sel != null -> sel = null
            sr -> { sr = false; sq = "" }
            mk -> mk = false
            acPopupOpen -> dis = ln
        }
    }

    val onCycleTouchMode: () -> Unit = remember(settings) { { settings.cycleTouchCursorMode() } }
    val onCycleTouchSensitivity: () -> Unit = remember(settings) { { settings.cycleTouchCursorSensitivity() } }
    val onShowToast: (String) -> Unit = remember(terminal) { { msg -> terminal.toast(msg) } }

    Column(Modifier.fillMaxSize().background(AgBg).imePadding()) {
        SessionTabsStripObserver(terminal, activeSid, onSelectSession, onCloseSession)
        TerminalToolbarRow(
            viaSummary = activeTab.viaSummary,
            showSearch = sr,
            touchMode = tm,
            touchSensitivity = ts,
            isAltScreen = alt,
            imeVisible = imeVisible,
            onToggleKeyboard = toggleKeyboard,
            onCycleTouchMode = onCycleTouchMode,
            onCycleTouchSensitivity = onCycleTouchSensitivity,
            onOpenSftp = {
                keyboard?.hide()
                sf = true
                onOverlayOpenChange(true)
            },
            onOpenTunnels = {
                keyboard?.hide()
                tn = true
            },
            runningTunnelCount = runningTunnelCount,
            onOpenOps = {
                if (!connected) {
                    terminal.toast("会话尚未连接")
                } else {
                    keyboard?.hide()
                    op = true
                }
            },
            onOpenShortcuts = { dt = 0 },
            onOpenHistory = { dt = 2 },
            onPaste = { requestClipboardPaste(clip.getText()?.text.orEmpty(), cfg.pasteGuardEnabled, bk, onShowToast, deliverPaste) { r, i -> ps = r to i } },
            onToggleSearch = { sr = !sr; if (!sr) sq = "" },
            onReconnect = { terminal.reconnectSession(activeSid) },
            canBroadcast = sessionCount >= 2,
            broadcastEnabled = broadcastEnabled,
            onToggleBroadcast = { terminal.toggleBroadcast() },
            showMoreKeys = mk,
            ctrlActive = cOn,
            altActive = aOn,
            onToggleMoreKeys = { mk = !mk },
            onToggleCtrl = { cOn = !cOn },
            onToggleAlt = { aOn = !aOn },
            onSendSequence = sendWithModifiers
        )
        if (sr) TerminalSearchStrip(sq) { sq = it }
        MonitorBarObserver(
            terminal = terminal,
            sessionId = activeSid,
            enabled = cfg.monitorBarEnabled,
            onClick = {
                if (connected) {
                    keyboard?.hide()
                    op = true
                }
            }
        )
        if (broadcastTargetCount >= 2) {
            TerminalBroadcastBanner(
                targetCount = broadcastTargetCount,
                onDisable = { terminal.setBroadcastEnabled(false) }
            )
        }
        HorizontalDivider(color = AgBorder)
        TerminalCanvas(
            controller = ctrl,
            touchMode = tm,
            touchSensitivity = ts,
            touchFlingEnabled = local.touchCursorFling,
            fontSizeSp = fSp,
            searchQuery = sq,
            scrollOffset = off,
            autocomplete = ac,
            selection = sel,
            onScrollOffsetChange = { off = it },
            onFontSizeChange = { fSp = it },
            onFontSizeCommit = { sz ->
                if (sz != cfg.terminalFontSize) settings.updateAppSettings { it.copy(terminalFontSize = sz) }
            },
            onResize = { c, r -> terminal.resizeSession(activeSid, c, r) },
            onImeInput = sendWithModifiers,
            onImePaste = { pasted ->
                requestClipboardPaste(pasted, cfg.pasteGuardEnabled, bk, onShowToast, deliverPaste) { r, i ->
                    ps = r to i
                }
            },
            isConnected = connected,
            onHardwareArrow = sendArrowWithModifiers,
            imeFocusRequester = imeFocusRequester,
            onSelectionChange = { sel = it },
            onCopySelection = { t -> if (t.isNotEmpty()) { clip.setText(AnnotatedString(t)); terminal.toast("已复制") } else terminal.toast("选中内容为空") },
            modifier = Modifier.weight(1f)
        )
        TerminalBottomAccessory(
            isAltScreen = alt,
            isNano = nn,
            onSendArrow = { d -> sendArrowWithModifiers(d, false, false) },
            onSendControl = { ch -> cOn = false; aOn = false; off = 0; send((ch.uppercaseChar().code - 64).toChar().toString()) },
            onSendSequence = sendWithModifiers
        )
    }

    TerminalOverlays(
        terminal = terminal,
        sftp = sftp,
        tools = tools,
        hosts = hosts,
        tunnels = tunnels,
        ops = ops,
        sftpFollowTerminal = cfg.sftpFollowTerminal,
        activeSessionId = activeSid,
        bracketedPaste = bk,
        showSftp = sf,
        showTunnels = tn,
        showOps = op,
        quickDrawerTab = dt,
        pendingPaste = ps,
        onDismissSftp = {
            sf = false
            onOverlayOpenChange(false)
        },
        onDismissTunnels = { tn = false },
        onDismissOps = { op = false },
        onRunScript = { cmd, ex -> terminal.runScript(activeSid, cmd, ex); dt = null },
        onRunShortcut = { sc ->
            terminal.runShortcut(activeSid, sc.id, sc.autoExecute, onSuccess = { tools.refreshShortcuts() })
            dt = null
        },
        onDismissDrawer = { dt = null },
        onConfirmPaste = { deliverPaste(it); ps = null },
        onDismissPaste = { ps = null }
    )
}

@Composable
private fun SessionTabsStripObserver(
    terminal: TerminalStore,
    activeId: String,
    onSelect: (String) -> Unit,
    onClose: (String) -> Unit
) {
    val initialHeaders = remember(terminal) {
        terminal.state.value.sessions.map { SessionTabHeader(it.sessionId, it.serverName, it.status) }
    }
    val tabs by remember(terminal) {
        terminal.state.map { st ->
            st.sessions.map { SessionTabHeader(it.sessionId, it.serverName, it.status) }
        }.distinctUntilChanged()
    }.collectState(initialValue = initialHeaders)
    SessionTabsStrip(tabs, activeId, onSelect, onClose)
}

@Composable
private fun MonitorBarObserver(
    terminal: TerminalStore,
    sessionId: String,
    enabled: Boolean,
    onClick: (() -> Unit)? = null
) {
    if (!enabled) return
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(terminal, sessionId, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                terminal.refreshMetrics(sessionId)
                delay(METRICS_POLL_MS)
            }
        }
    }
    val metrics by remember(terminal, sessionId) {
        terminal.state.map { st ->
            st.sessions.find { it.sessionId == sessionId }?.metrics
        }.distinctUntilChanged()
    }.collectState(initialValue = terminal.session(sessionId)?.metrics)
    metrics?.let { MonitorBar(metrics = it, onClick = onClick) }
}
