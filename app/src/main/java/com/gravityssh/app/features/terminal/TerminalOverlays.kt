package com.gravityssh.app.features.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.core.CommandShortcut
import com.gravityssh.app.core.ComposeUpdateProgressEvent
import com.gravityssh.app.core.ComposeUpdatePrompt
import com.gravityssh.app.core.SetipSyncPromptEvent
import com.gravityssh.app.features.hosts.HostsStore
import com.gravityssh.app.features.ops.OpsSheet
import com.gravityssh.app.features.ops.OpsStore
import com.gravityssh.app.features.sftp.SftpSheet
import com.gravityssh.app.features.sftp.SftpStore
import com.gravityssh.app.features.tools.ToolsStore
import com.gravityssh.app.features.tunnels.TunnelsSheet
import com.gravityssh.app.features.tunnels.TunnelsStore
import com.gravityssh.app.shared.components.AgEmptyState
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.theme.AgBg
import com.gravityssh.app.shared.theme.AgBorder
import com.gravityssh.app.shared.theme.AgPanel
import com.gravityssh.app.shared.theme.AgThemeState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
internal fun EmptyTerminalPlaceholder(onJumpToServers: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(if (AgThemeState.currentSkin.isGlass) Color.Transparent else AgBg),
        contentAlignment = Alignment.Center
    ) {
        AgEmptyState(AgIcons.Terminal, "暂无终端会话", "", "选择主机", onJumpToServers)
    }
}

@Composable
internal fun TerminalSearchStrip(query: String, onQueryChange: (String) -> Unit) {
    Box(Modifier.fillMaxWidth().background(AgPanel).padding(horizontal = 8.dp, vertical = 4.dp)) {
        AgTextField(query, onQueryChange, "搜索屏幕内容", mono = true)
    }
}

@Composable
internal fun TerminalBottomAccessory(
    isAltScreen: Boolean,
    isNano: Boolean,
    autocomplete: FloatingAutocompleteState = FloatingAutocompleteState(
        visible = false,
        suggestions = emptyList(),
        onPick = {},
        onDismiss = {}
    ),
    composeProgress: ComposeUpdateProgressEvent? = null,
    composePrompt: ComposeUpdatePrompt? = null,
    setipPrompt: SetipSyncPromptEvent? = null,
    setipUpdating: Boolean = false,
    onComposeDirectUpdate: () -> Unit = {},
    onComposeProxyUpdate: () -> Unit = {},
    onDismissComposePrompt: () -> Unit = {},
    onSetipPushLists: () -> Unit = {},
    onDismissSetipPrompt: () -> Unit = {},
    onSendArrow: (CursorDir) -> Unit,
    onSendControl: (Char) -> Unit,
    onSendSequence: (String) -> Unit
) {
    NanoQuickActionBar(visible = isNano, onSendControl = onSendControl, onSendRaw = onSendSequence)
    AutocompleteBar(
        state = autocomplete,
        composeProgress = composeProgress,
        composePrompt = composePrompt,
        setipPrompt = setipPrompt,
        setipUpdating = setipUpdating,
        onComposeDirectUpdate = onComposeDirectUpdate,
        onComposeProxyUpdate = onComposeProxyUpdate,
        onDismissComposePrompt = onDismissComposePrompt,
        onSetipPushLists = onSetipPushLists,
        onDismissSetipPrompt = onDismissSetipPrompt
    )
    HorizontalDivider(color = AgBorder)
    ExtraKeysBar(onSendArrow = onSendArrow, onSendSequence = onSendSequence)
}

@Composable
internal fun TerminalOverlays(
    terminal: TerminalStore,
    sftp: SftpStore,
    tools: ToolsStore,
    hosts: HostsStore,
    tunnels: TunnelsStore,
    ops: OpsStore,
    sftpFollowTerminal: Boolean = true,
    activeSessionId: String,
    bracketedPaste: Boolean,
    showSftp: Boolean,
    showTunnels: Boolean,
    showOps: Boolean,
    quickDrawerTab: Int?,
    pendingPaste: Pair<String, PasteInspection>?,
    onDismissSftp: () -> Unit,
    onDismissTunnels: () -> Unit,
    onDismissOps: () -> Unit,
    onRunScript: (String, Boolean) -> Unit,
    onRunShortcut: (CommandShortcut) -> Unit,
    onDismissDrawer: () -> Unit,
    onConfirmPaste: (String) -> Unit,
    onDismissPaste: () -> Unit
) {
    val activeTab by remember(terminal, activeSessionId) {
        terminal.state
            .map { st -> st.sessions.find { it.sessionId == activeSessionId }?.copy(metrics = null) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = terminal.session(activeSessionId)?.copy(metrics = null)
    )

    if (showSftp) {
        val hostsState by hosts.state.collectAsStateWithLifecycle()
        val termState by terminal.state.collectAsStateWithLifecycle()
        activeTab?.let { tab ->
            val peerTargets = remember(hostsState.servers, tab.serverId) {
                hostsState.servers.filter { it.id != tab.serverId }
            }
            val activeSessionCwds = remember(termState.sessions) {
                termState.sessions
                    .filter { it.isConnected && !it.isPending && it.currentDir.isNotBlank() }
                    .associate { it.serverId to it.currentDir }
            }
            val activeSessionIdsByServer = remember(termState.sessions) {
                termState.sessions
                    .filter { it.isConnected && !it.isPending }
                    .associate { it.serverId to it.sessionId }
            }
            SftpSheet(
                sftp = sftp,
                sessionId = tab.sessionId,
                serverName = tab.serverName,
                homeDir = tab.homeDir,
                currentDir = tab.currentDir,
                followTerminal = sftpFollowTerminal,
                peerTargets = peerTargets,
                activeSessionCwds = activeSessionCwds,
                activeSessionIdsByServer = activeSessionIdsByServer,
                onDismiss = onDismissSftp
            )
        }
    }
    if (showTunnels) {
        val hostsState by hosts.state.collectAsStateWithLifecycle()
        TunnelsSheet(
            tunnels = tunnels,
            servers = hostsState.servers,
            defaultServerId = activeTab?.serverId.orEmpty(),
            onDismiss = onDismissTunnels
        )
    }
    if (showOps) {
        OpsSheet(
            ops = ops,
            sessionId = activeSessionId,
            serverId = activeTab?.serverId.orEmpty(),
            serverName = activeTab?.serverName.orEmpty(),
            onDismiss = onDismissOps
        )
    }
    quickDrawerTab?.let { startTab ->
        val toolsState by tools.state.collectAsStateWithLifecycle()
        LaunchedEffect(tools) { tools.refreshHistory() }
        TerminalQuickDrawer(
            initialTab = startTab,
            shortcuts = toolsState.shortcuts,
            templates = toolsState.templates,
            history = toolsState.history,
            onRunCommand = onRunScript,
            onDismiss = onDismissDrawer,
            onRunShortcut = onRunShortcut
        )
    }
    pendingPaste?.let { (raw, insp) ->
        PasteGuardDialog(
            rawText = raw,
            inspection = insp,
            bracketedPaste = bracketedPaste,
            onConfirmPaste = onConfirmPaste,
            onDismiss = onDismissPaste
        )
    }
}
