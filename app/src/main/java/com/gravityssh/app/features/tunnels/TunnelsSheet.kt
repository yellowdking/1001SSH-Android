package com.gravityssh.app.features.tunnels

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.core.TunnelMode
import com.gravityssh.app.core.TunnelRule
import com.gravityssh.app.core.TunnelStatusValue
import com.gravityssh.app.core.TunnelView
import com.gravityssh.app.shared.components.AgBadge
import com.gravityssh.app.shared.components.AgConfirmDialog
import com.gravityssh.app.shared.components.AgEmptyState
import com.gravityssh.app.shared.components.AgFilterChip
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.components.agLiquidGlassLens
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgBorder
import com.gravityssh.app.shared.theme.AgCyan
import com.gravityssh.app.shared.theme.AgDanger
import com.gravityssh.app.shared.theme.AgElevated
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgPanel
import com.gravityssh.app.shared.theme.AgSuccess
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.AgThemeState
import com.gravityssh.app.shared.theme.AgViolet
import com.gravityssh.app.shared.theme.MonoFontFamily

internal fun formatTunnelStatusLabel(status: String): String = when (status) {
    TunnelStatusValue.RUNNING -> "运行中"
    TunnelStatusValue.ERROR -> "异常"
    else -> "已停止"
}

internal fun formatTunnelRouteLine(tunnel: TunnelView): String {
    val listen = resolveTunnelListenAddr(tunnel)
    if (tunnel.mode == TunnelMode.DYNAMIC) return listen
    val target = tunnel.targetAddr.ifBlank { "${tunnel.targetHost}:${tunnel.targetPort}" }
    return "$listen → $target"
}

internal fun resolveTunnelListenAddr(tunnel: TunnelView): String {
    if (tunnel.listenAddr.isNotBlank()) return tunnel.listenAddr
    val portLabel = if (tunnel.listenPort == 0) "随机" else tunnel.listenPort.toString()
    return "${tunnel.bindHost.ifBlank { "127.0.0.1" }}:$portLabel"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TunnelsSheet(
    tunnels: TunnelsStore,
    servers: List<ServerView>,
    defaultServerId: String = "",
    onDismiss: () -> Unit
) {
    val state by tunnels.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    var filterCurrentHost by remember(defaultServerId) { mutableStateOf(defaultServerId.isNotBlank()) }
    var editingRule by remember { mutableStateOf<TunnelRule?>(null) }
    var deletingTunnel by remember { mutableStateOf<TunnelView?>(null) }

    val displayedTunnels = remember(state.tunnels, filterCurrentHost, defaultServerId) {
        if (filterCurrentHost && defaultServerId.isNotBlank()) {
            state.tunnels.filter { it.serverId == defaultServerId }
        } else {
            state.tunnels
        }
    }

    LaunchedEffect(tunnels) { tunnels.refresh() }

    val isGlass = AgThemeState.currentSkin.isGlass
    val sheetBg = if (isGlass) AgElevated.copy(alpha = 0.90f) else AgPanel

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = sheetBg
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.76f)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("隧道", style = MaterialTheme.typography.titleMedium, color = AgText)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { tunnels.refresh() }) {
                        Icon(Icons.Rounded.Refresh, "刷新", tint = AgMuted)
                    }
                    TextButton(
                        onClick = {
                            editingRule = TunnelRule(serverId = defaultServerId)
                        }
                    ) {
                        Icon(Icons.Rounded.Add, null, tint = AgAccent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("新建", color = AgAccent)
                    }
                }
            }
            if (defaultServerId.isNotBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AgFilterChip(
                        selected = filterCurrentHost,
                        onClick = { filterCurrentHost = true },
                        label = "当前主机",
                        selectedColor = AgCyan
                    )
                    AgFilterChip(
                        selected = !filterCurrentHost,
                        onClick = { filterCurrentHost = false },
                        label = "全部",
                        selectedColor = AgAccent
                    )
                }
            }
            HorizontalDivider(color = AgBorder)
            TunnelsListBody(
                tunnels = displayedTunnels,
                loading = state.loading,
                busyIds = state.busyIds,
                onCreateNew = { editingRule = TunnelRule(serverId = defaultServerId) },
                onToggle = { t -> tunnels.toggleTunnel(t) },
                onCopyAddr = { addr ->
                    clipboard.setText(AnnotatedString(addr))
                    tunnels.showToast("已复制 $addr")
                },
                onEdit = { t -> editingRule = t.toRule() },
                onDelete = { t -> deletingTunnel = t }
            )
        }
    }

    editingRule?.let { rule ->
        TunnelEditorDialog(
            initial = rule,
            servers = servers,
            onSave = { updated ->
                tunnels.saveTunnel(updated) { ok ->
                    if (ok) editingRule = null
                }
            },
            onDismiss = { editingRule = null }
        )
    }

    deletingTunnel?.let { t ->
        val label = t.name.ifBlank { formatTunnelRouteLine(t) }
        AgConfirmDialog(
            title = "删除隧道",
            message = "确定删除「$label」？",
            confirmLabel = "删除",
            dangerous = true,
            onConfirm = {
                tunnels.deleteTunnel(t.id)
                deletingTunnel = null
            },
            onDismiss = { deletingTunnel = null }
        )
    }
}

@Composable
internal fun TunnelsListBody(
    tunnels: List<TunnelView>,
    loading: Boolean,
    busyIds: Set<String>,
    onCreateNew: () -> Unit,
    onToggle: (TunnelView) -> Unit,
    onCopyAddr: (String) -> Unit = {},
    onEdit: (TunnelView) -> Unit,
    onDelete: (TunnelView) -> Unit
) {
    when {
        loading && tunnels.isEmpty() -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = AgAccent)
            }
        }
        tunnels.isEmpty() -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AgEmptyState(
                    icon = AgIcons.SwapHoriz,
                    title = "暂无隧道",
                    actionLabel = "新建",
                    onAction = onCreateNew
                )
            }
        }
        else -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(tunnels, key = { it.id }) { item ->
                    TunnelCardItem(
                        tunnel = item,
                        busy = item.id in busyIds,
                        onToggle = { onToggle(item) },
                        onCopyAddr = {
                            val addr = item.listenAddr.ifBlank {
                                if (item.listenPort > 0) "${item.bindHost.ifBlank { "127.0.0.1" }}:${item.listenPort}" else ""
                            }
                            if (addr.isNotBlank()) onCopyAddr(addr)
                        },
                        onEdit = { onEdit(item) },
                        onDelete = { onDelete(item) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TunnelCardItem(
    tunnel: TunnelView,
    busy: Boolean,
    onToggle: () -> Unit,
    onCopyAddr: () -> Unit = {},
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val running = tunnel.status == TunnelStatusValue.RUNNING
    val statusColor = when (tunnel.status) {
        TunnelStatusValue.RUNNING -> AgSuccess
        TunnelStatusValue.ERROR -> AgDanger
        else -> AgMuted
    }
    val modeColor = when (tunnel.mode) {
        TunnelMode.REMOTE -> AgViolet
        TunnelMode.DYNAMIC -> AgCyan
        else -> AgAccent
    }
    val routeLine = remember(tunnel) { formatTunnelRouteLine(tunnel) }
    val isGlass = AgThemeState.currentSkin.isGlass
    val radius = if (isGlass) 16.dp else 14.dp
    val cardShape = RoundedCornerShape(radius)
    val rimColor = if (running) AgSuccess.copy(alpha = 0.55f) else AgBorder

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isGlass) Modifier.agLiquidGlassLens(cornerRadius = radius, shape = cardShape, elevatedShadow = true, tintRimColor = rimColor)
                else Modifier
            ),
        shape = cardShape,
        color = if (isGlass) AgPanel.copy(alpha = (AgPanel.alpha * 0.72f).coerceIn(0.32f, 0.78f)) else AgPanel,
        border = if (isGlass) null else BorderStroke(1.dp, if (running) AgSuccess.copy(alpha = 0.45f) else AgBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tunnel.name.ifBlank { routeLine },
                        style = MaterialTheme.typography.titleSmall,
                        color = AgText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = routeLine,
                        fontFamily = MonoFontFamily,
                        fontSize = 11.sp,
                        color = AgMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Switch(
                    checked = running,
                    enabled = !busy,
                    onCheckedChange = { onToggle() }
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AgBadge(formatTunnelModeLabel(tunnel.mode), modeColor)
                    AgBadge(formatTunnelStatusLabel(tunnel.status), statusColor)
                    if (tunnel.serverName.isNotBlank()) {
                        AgBadge(tunnel.serverName, AgCyan)
                    }
                    if (tunnel.autoStart) {
                        AgBadge("自动开启", AgAccent)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val canCopyAddr = tunnel.listenAddr.isNotBlank() || tunnel.listenPort > 0
                    if (canCopyAddr) {
                        IconButton(onClick = onCopyAddr, modifier = Modifier.size(32.dp)) {
                            Icon(AgIcons.ContentCopy, "复制地址", tint = AgCyan, modifier = Modifier.size(16.dp))
                        }
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Edit, "编辑", tint = AgMuted, modifier = Modifier.size(17.dp))
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Delete, "删除", tint = AgDanger.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
                    }
                }
            }
            if (tunnel.lastError.isNotBlank()) {
                Text(
                    text = tunnel.lastError,
                    style = MaterialTheme.typography.bodySmall,
                    color = AgDanger,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
