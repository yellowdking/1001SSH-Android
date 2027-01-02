package com.ssh1001.app.features.terminal

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle as collectState
import androidx.lifecycle.repeatOnLifecycle
import com.ssh1001.app.core.SessionStatus
import com.ssh1001.app.features.hosts.HostsStore
import com.ssh1001.app.features.ops.OPS_TAB_CONTAINERS
import com.ssh1001.app.features.ops.OPS_TAB_HEALTH
import com.ssh1001.app.features.ops.OPS_TAB_PORTS
import com.ssh1001.app.features.ops.OpsStore
import com.ssh1001.app.features.ops.formatHealthPill
import com.ssh1001.app.features.settings.SettingsStore
import com.ssh1001.app.features.sftp.SftpStore
import com.ssh1001.app.features.tools.ToolsStore
import com.ssh1001.app.features.tunnels.TunnelsStore
import com.ssh1001.app.shared.theme.*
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
    val composeProgress by remember(terminal, tab?.sessionId) {
        terminal.state.map { it.activeComposeProgress(tab?.sessionId) }.distinctUntilChanged()
    }.collectState(initialValue = terminal.state.value.activeComposeProgress(tab?.sessionId))
    val composePrompt by remember(terminal, tab?.sessionId, tab?.currentDir) {
        terminal.state.map { it.activeComposePrompt(tab?.sessionId, tab?.currentDir) }.distinctUntilChanged()
    }.collectState(initialValue = terminal.state.value.activeComposePrompt(tab?.sessionId, tab?.currentDir))
    val setipPrompt by remember(terminal, tab?.sessionId) {
        terminal.state.map { it.activeSetipPrompt(tab?.sessionId) }.distinctUntilChanged()
    }.collectState(initialValue = terminal.state.value.activeSetipPrompt(tab?.sessionId))
    val setipUpdating by remember(terminal, tab?.sessionId) {
        terminal.state.map { tab?.sessionId != null && tab?.sessionId in it.setipUpdatingSessions }.distinctUntilChanged()
    }.collectState(initialValue = tab?.sessionId != null && tab?.sessionId in terminal.state.value.setipUpdatingSessions)
    val remoteProxyStatus by remember(terminal, tab?.sessionId) {
        terminal.state.map { it.activeRemoteProxy(tab?.sessionId) }.distinctUntilChanged()
    }.collectState(initialValue = terminal.state.value.activeRemoteProxy(tab?.sessionId))
    val proxyToggling by remember(terminal, tab?.sessionId) {
        terminal.state.map { tab?.sessionId != null && tab?.sessionId in it.proxyTogglingSessions }.distinctUntilChanged()
    }.collectState(initialValue = tab?.sessionId != null && tab?.sessionId in terminal.state.value.proxyTogglingSessions)
    val dockerUpdate by remember(terminal, tab?.sessionId) {
        terminal.state.map { it.activeDockerUpdate(tab?.sessionId) }.distinctUntilChanged()
    }.collectState(initialValue = terminal.state.value.activeDockerUpdate(tab?.sessionId))
    val dockerUpdatingImage by remember(terminal, tab?.sessionId) {
        terminal.state.map { tab?.sessionId?.let { sid -> it.dockerUpdatingImageBySession[sid] }.orEmpty() }.distinctUntilChanged()
    }.collectState(initialValue = tab?.sessionId?.let { terminal.state.value.dockerUpdatingImageBySession[it] }.orEmpty())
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
    var opTab by remember(sid) { mutableIntStateOf(0) }
    var dt by remember(sid) { mutableStateOf<Int?>(null) }
    var ps by remember(sid) { mutableStateOf<Pair<String, PasteInspection>?>(null) }
    var sel by remember(sid) { mutableStateOf<TextSelection?>(null) }
    var off by remember(sid) { mutableIntStateOf(0) }
    var dis by remember(sid) { mutableStateOf<String?>(null) }
    var composingAscii by remember(sid) { mutableStateOf("") }
    var imeResetNonce by remember(sid) { mutableIntStateOf(0) }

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
        off = 0; dis = null; sel = null; composingAscii = ""
    }

    val lineState by ctrl.inputLineState.collectState()
    val committedLn = lineState.activeQuery
    val lnDirty = lineState.dirty || lineState.cursor < lineState.codePointLen
    val secretPrompt by ctrl.awaitingSecret.collectState()
    val bk by ctrl.bracketedPaste.collectState()
    val alt by ctrl.alternateScreen.collectState()
    val tuiSuppressed by ctrl.tuiSuppressed.collectState()
    val nn by ctrl.nanoDetected.collectState()
    LaunchedEffect(alt) { sel = null }

    val connected = activeTab.status == SessionStatus.CONNECTED
    LaunchedEffect(activeSid, connected) {
        if (connected) {
            terminal.refreshSessionProxyStatus(activeSid)
        }
    }
    val tm = remember(local.touchCursorMode) { TouchCursorMode.fromId(local.touchCursorMode) }
    val ts = remember(local.touchCursorSensitivity) { TouchSensitivity.fromId(local.touchCursorSensitivity) }

    val effectiveLine = if (lnDirty || secretPrompt) "" else (committedLn + composingAscii)

    LaunchedEffect(
        activeSid,
        effectiveLine,
        tuiSuppressed,
        secretPrompt,
        connected,
        cfg.autocompleteEnabled,
        cfg.autocompleteFromHistory
    ) {
        if (tuiSuppressed || secretPrompt || !connected || !cfg.autocompleteEnabled || effectiveLine.isBlank()) {
            terminal.clearCompletions(activeSid)
        } else {
            terminal.requestCompletions(activeSid, effectiveLine)
        }
    }
    val sg = if (tuiSuppressed || secretPrompt) emptyList() else completions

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
    val onPickSuggestion = remember(activeSid, committedLn, broadcastTargetCount, terminal) {
        { item: com.ssh1001.app.core.CompletionItem ->
            imeResetNonce++
            composingAscii = ""
            dis = if (item.insertText.endsWith("/") || item.insertText.endsWith(" ")) null else item.insertText
            if (sel != null) sel = null
            if (broadcastTargetCount >= 2) {
                terminal.applyCompletion(activeSid, item)
            } else {
                val e = TerminalInputLine.computeCompletionInsert(committedLn, item.insertText)
                terminal.sendInput(activeSid, "\u007F".repeat(e.backspaces) + e.insertText)
            }
        }
    }
    val onDismissSuggestion = remember(effectiveLine) { { dis = effectiveLine } }
    val ac = remember(tuiSuppressed, secretPrompt, dis, effectiveLine, sg, onPickSuggestion, onDismissSuggestion) {
        FloatingAutocompleteState(
            visible = !tuiSuppressed && !secretPrompt && effectiveLine.isNotBlank() && dis != effectiveLine,
            suggestions = sg,
            onPick = onPickSuggestion,
            onDismiss = onDismissSuggestion,
            inputLine = effectiveLine
        )
    }

    val acPopupOpen = ac.visible && ac.suggestions.isNotEmpty() && off == 0 && sel == null
    val sAcPopupOpen by rememberUpdatedState(acPopupOpen)
    val sSuggestions by rememberUpdatedState(ac.suggestions)
    val sOnPickSuggestion by rememberUpdatedState(onPickSuggestion)

    val tryAcceptFirstCompletionOnTab: () -> Boolean = {
        val top = sSuggestions.firstOrNull()
        if (sAcPopupOpen && top != null) {
            cOn = false
            aOn = false
            off = 0
            sOnPickSuggestion(top)
            true
        } else {
            false
        }
    }

    val sendWithModifiersAndTab: (String) -> Unit = { raw ->
        if (raw == "\t" && !cOn && !aOn && tryAcceptFirstCompletionOnTab()) {
            // Accepted top suggestion instead of sending raw shell Tab.
        } else {
            sendWithModifiers(raw)
        }
    }

    BackHandler(enabled = sel != null || sr || mk || acPopupOpen) {
        when {
            sel != null -> sel = null
            sr -> { sr = false; sq = "" }
            mk -> mk = false
            acPopupOpen -> dis = effectiveLine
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
                    opTab = OPS_TAB_HEALTH
                    op = true
                }
            },
            onOpenShortcuts = { dt = 0 },
            onOpenHistory = { dt = 2 },
            onPaste = { requestClipboardPaste(clip.getText()?.text.orEmpty(), cfg.pasteGuardEnabled, bk, onShowToast, deliverPaste) { r, i -> ps = r to i } },
            onToggleSearch = { sr = !sr; if (!sr) sq = "" },
            onReconnect = { terminal.reconnectSession(activeSid) },
            remoteProxyStatus = remoteProxyStatus,
            proxyToggling = proxyToggling,
            onToggleSessionProxy = { terminal.toggleSessionProxy(activeSid, injectEnv = true) },
            canBroadcast = sessionCount >= 2,
            broadcastEnabled = broadcastEnabled,
            onToggleBroadcast = { terminal.toggleBroadcast() },
            showMoreKeys = mk,
            ctrlActive = cOn,
            altActive = aOn,
            onToggleMoreKeys = { mk = !mk },
            onToggleCtrl = { cOn = !cOn },
            onToggleAlt = { aOn = !aOn },
            onSendSequence = sendWithModifiersAndTab
        )
        if (sr) TerminalSearchStrip(sq) { sq = it }
        MonitorBarObserver(
            terminal = terminal,
            ops = ops,
            sessionId = activeSid,
            enabled = cfg.monitorBarEnabled,
            onOpenHealth = {
                if (connected) {
                    keyboard?.hide()
                    opTab = OPS_TAB_HEALTH
                    op = true
                }
            },
            onClick = {
                if (connected) {
                    keyboard?.hide()
                    opTab = OPS_TAB_PORTS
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
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            TerminalCanvas(
                controller = ctrl,
                touchMode = tm,
                touchSensitivity = ts,
                touchFlingEnabled = local.touchCursorFling,
                fontSizeSp = fSp,
                searchQuery = sq,
                scrollOffset = off,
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
                onComposingPreviewChanged = { composingAscii = it },
                imeResetNonce = imeResetNonce,
                autoSwitchEnglishIme = cfg.autoSwitchEnglishIme,
                onInterceptTab = tryAcceptFirstCompletionOnTab,
                imeFocusRequester = imeFocusRequester,
                onSelectionChange = { sel = it },
                onCopySelection = { t -> if (t.isNotEmpty()) { clip.setText(AnnotatedString(t)); terminal.toast("已复制") } else terminal.toast("选中内容为空") },
                modifier = Modifier.fillMaxSize()
            )
            if (!tuiSuppressed && !secretPrompt) {
                DockerUpdateFloatingPopup(
                    summary = dockerUpdate,
                    updatingImage = dockerUpdatingImage,
                    onUpdateImage = { img, mode, dir -> terminal.updateDockerImage(activeSid, img, mode, dir) },
                    onOpenContainers = {
                        keyboard?.hide()
                        opTab = OPS_TAB_CONTAINERS
                        op = true
                    },
                    onDismiss = { terminal.dismissDockerUpdate(activeSid) },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 8.dp, end = 10.dp)
                )
            }
        }
        TerminalBottomAccessory(
            isAltScreen = alt,
            isNano = nn,
            autocomplete = ac,
            composeProgress = if (tuiSuppressed) null else composeProgress,
            composePrompt = if (tuiSuppressed || secretPrompt) null else composePrompt,
            setipPrompt = if (tuiSuppressed || secretPrompt) null else setipPrompt,
            setipUpdating = setipUpdating,
            onComposeDirectUpdate = { terminal.runComposeUpdate(activeSid, "direct") },
            onComposeProxyUpdate = { terminal.runComposeUpdate(activeSid, "proxy") },
            onDismissComposePrompt = { terminal.dismissComposePrompt(activeSid, activeTab.currentDir) },
            onSetipPushLists = { terminal.pushSetipListsFromPrompt(activeSid) },
            onDismissSetipPrompt = { terminal.dismissSetipPrompt(activeSid) },
            onSendArrow = { d -> sendArrowWithModifiers(d, false, false) },
            onSendControl = { ch -> cOn = false; aOn = false; off = 0; send((ch.uppercaseChar().code - 64).toChar().toString()) },
            onSendSequence = sendWithModifiersAndTab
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
        opsInitialTab = opTab,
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
    ops: OpsStore,
    sessionId: String,
    enabled: Boolean,
    onOpenHealth: (() -> Unit)? = null,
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
    val healthPill by remember(ops, sessionId) {
        ops.state.map { st ->
            formatHealthPill(st.healthReportsBySession[sessionId], st.healthBusyActionBySession[sessionId])
        }.distinctUntilChanged()
    }.collectState(
        initialValue = formatHealthPill(
            ops.state.value.healthReportsBySession[sessionId],
            ops.state.value.healthBusyActionBySession[sessionId]
        )
    )
    metrics?.let { MonitorBar(metrics = it, healthPill = healthPill, onOpenHealth = onOpenHealth, onClick = onClick) }
}
