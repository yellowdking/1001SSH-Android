package com.gravityssh.app.features.hosts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.features.batch.BatchExecSheet
import com.gravityssh.app.features.batch.BatchStore
import com.gravityssh.app.features.keys.KeysStore
import com.gravityssh.app.features.tools.ToolsStore
import com.gravityssh.app.features.tunnels.TunnelsSheet
import com.gravityssh.app.features.tunnels.TunnelsStore
import com.gravityssh.app.shared.components.AgConfirmDialog
import com.gravityssh.app.shared.components.AgEmptyState
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.components.agLiquidGelCapsule
import com.gravityssh.app.shared.components.agLiquidGlassBar
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgBg
import com.gravityssh.app.shared.theme.AgCyan
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgSurface
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.AgThemeState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServersScreen(
    hosts: HostsStore,
    keys: KeysStore,
    batch: BatchStore,
    tunnels: TunnelsStore,
    tools: ToolsStore,
    onConnectAndOpenTerminal: (ServerView) -> Unit,
    onOverlayOpenChange: (Boolean) -> Unit = {},
    onLock: (() -> Unit)? = null
) {
    val hostsState by hosts.state.collectAsStateWithLifecycle()
    val keysState by keys.state.collectAsStateWithLifecycle()
    val toolsState by tools.state.collectAsStateWithLifecycle()
    val servers = hostsState.servers
    val sshKeys = keysState.keys
    val listState = rememberLazyListState()
    var query by rememberSaveable { mutableStateOf("") }
    var editingServerOpen by rememberSaveable { mutableStateOf(false) }
    var editingServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingServer by remember { mutableStateOf<ServerView?>(null) }
    var tunnelServerId by remember { mutableStateOf<String?>(null) }
    var showBatchSheet by remember { mutableStateOf(false) }

    val editingServer = if (!editingServerOpen) {
        null
    } else {
        val id = editingServerId
        if (id.isNullOrBlank()) ServerView() else servers.find { it.id == id }
    }
    val editorVisible = editingServer != null

    SideEffect {
        onOverlayOpenChange(editorVisible)
    }
    DisposableEffect(Unit) {
        onDispose {
            onOverlayOpenChange(false)
        }
    }
    LaunchedEffect(editingServerOpen, editingServerId, servers) {
        if (editingServerOpen && !editingServerId.isNullOrBlank() && servers.none { it.id == editingServerId }) {
            editingServerOpen = false
            editingServerId = null
            onOverlayOpenChange(false)
        }
    }

    val openEditor: (String?) -> Unit = { id ->
        editingServerId = id
        editingServerOpen = true
        onOverlayOpenChange(true)
    }
    val closeEditor: () -> Unit = {
        editingServerOpen = false
        editingServerId = null
        onOverlayOpenChange(false)
    }

    val filtered = remember(servers, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) servers
        else servers.filter {
            it.name.lowercase().contains(q) || it.host.lowercase().contains(q) ||
                it.group.lowercase().contains(q) || it.username.lowercase().contains(q)
        }
    }
    val grouped = remember(filtered) { filtered.groupBy { it.group.ifBlank { "默认分组" } }.toSortedMap() }

    if (editingServer != null) {
        ServerEditorSheet(
            initial = editingServer,
            allServers = servers,
            allKeys = sshKeys,
            onSave = {
                hosts.saveServer(it)
                closeEditor()
            },
            onTest = { hosts.testConnection(it) },
            onClearHostCache = { h, p -> hosts.clearHostKey(h, p) },
            onDismiss = closeEditor
        )
        return
    }

    val isGlass = AgThemeState.currentSkin.isGlass

    Scaffold(
        containerColor = if (isGlass) Color.Transparent else AgBg,
        topBar = {
            TopAppBar(
                modifier = if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = false, bottomEdgeHighlight = true) else Modifier,
                title = {
                    Column {
                        Text("GravitySSH", style = MaterialTheme.typography.titleLarge, color = AgText)
                        Text("${servers.size} 台主机", style = MaterialTheme.typography.labelSmall, color = AgMuted)
                    }
                },
                actions = {
                    if (servers.isNotEmpty()) {
                        TextButton(
                            onClick = { hosts.probeLatency() },
                            enabled = !hostsState.probingLatency
                        ) {
                            if (hostsState.probingLatency) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = AgCyan
                                )
                            } else {
                                Text("测速", color = AgCyan)
                            }
                        }
                        TextButton(onClick = { showBatchSheet = true }) {
                            Text("批量", color = AgAccent)
                        }
                    }
                    if (onLock != null) {
                        IconButton(onClick = onLock) { Icon(Icons.Rounded.Lock, "锁定", tint = AgMuted) }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (isGlass) Color.Transparent else AgSurface
                )
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = { openEditor(null) },
                modifier = if (isGlass) Modifier.agLiquidGelCapsule(cornerRadius = 16.dp, gelColor = AgAccent) else Modifier,
                containerColor = AgAccent,
                contentColor = Color.White,
                shape = RoundedCornerShape(16.dp)
            ) { Icon(Icons.Rounded.Add, "新建主机") }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .padding(horizontal = 14.dp)
        ) {
            Spacer(Modifier.height(10.dp))
            AgTextField(
                query,
                { query = it },
                "搜索主机",
                placeholder = "名称 / IP / 分组 / 用户名",
                trailingIcon = { Icon(Icons.Rounded.Search, null, tint = AgMuted) }
            )
            Spacer(Modifier.height(10.dp))
            if (filtered.isEmpty()) {
                AgEmptyState(
                    icon = AgIcons.Dns,
                    title = if (servers.isEmpty()) "暂无主机" else "无匹配结果",
                    subtitle = "",
                    actionLabel = if (servers.isEmpty()) "新建主机" else null,
                    onAction = if (servers.isEmpty()) {
                        { openEditor(null) }
                    } else null
                )
            } else {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 84.dp)
                ) {
                    grouped.forEach { (groupName, list) ->
                        item(key = "hdr_$groupName") {
                            Text(
                                "$groupName (${list.size})",
                                style = MaterialTheme.typography.labelMedium,
                                color = AgMuted,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                            )
                        }
                        items(list, key = { it.id }) { server ->
                            ServerCardItem(
                                server = server,
                                onConnect = { onConnectAndOpenTerminal(server) },
                                onEdit = { openEditor(server.id) },
                                onDelete = { deletingServer = server },
                                onTunnels = { tunnelServerId = server.id },
                                latency = hostsState.latencies[server.id]
                            )
                        }
                    }
                }
            }
        }
    }

    if (showBatchSheet) {
        BatchExecSheet(
            batch = batch,
            servers = servers,
            shortcuts = toolsState.shortcuts,
            templates = toolsState.templates,
            onDismiss = { showBatchSheet = false }
        )
    }

    tunnelServerId?.let { srvId ->
        TunnelsSheet(
            tunnels = tunnels,
            servers = servers,
            defaultServerId = srvId,
            onDismiss = { tunnelServerId = null }
        )
    }

    deletingServer?.let { t ->
        AgConfirmDialog(
            "删除主机",
            "确定删除「${t.name} (${t.host}:${t.port})」？",
            "删除",
            dangerous = true,
            onConfirm = {
                hosts.deleteServer(t.id)
                deletingServer = null
            },
            onDismiss = { deletingServer = null }
        )
    }
}
