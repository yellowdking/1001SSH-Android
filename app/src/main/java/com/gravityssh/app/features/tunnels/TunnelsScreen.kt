package com.gravityssh.app.features.tunnels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.core.TunnelRule
import com.gravityssh.app.core.TunnelView
import com.gravityssh.app.features.hosts.HostsStore
import com.gravityssh.app.shared.components.AgConfirmDialog
import com.gravityssh.app.shared.components.agLiquidGlassBar
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgBg
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgSurface
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.AgThemeState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TunnelsScreen(
    tunnels: TunnelsStore,
    hosts: HostsStore,
    onBack: () -> Unit
) {
    val state by tunnels.state.collectAsStateWithLifecycle()
    val hostsState by hosts.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    var editingRule by remember { mutableStateOf<TunnelRule?>(null) }
    var deletingTunnel by remember { mutableStateOf<TunnelView?>(null) }

    LaunchedEffect(tunnels) { tunnels.refresh() }

    val isGlass = AgThemeState.currentSkin.isGlass

    Scaffold(
        containerColor = if (isGlass) Color.Transparent else AgBg,
        topBar = {
            TopAppBar(
                modifier = if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = false, bottomEdgeHighlight = true) else Modifier,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = AgText)
                    }
                },
                title = { Text("隧道", style = MaterialTheme.typography.titleLarge, color = AgText) },
                actions = {
                    IconButton(onClick = { tunnels.refresh() }) {
                        Icon(Icons.Rounded.Refresh, "刷新", tint = AgMuted)
                    }
                    IconButton(onClick = { editingRule = TunnelRule() }) {
                        Icon(Icons.Rounded.Add, "新建", tint = AgAccent)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (isGlass) Color.Transparent else AgSurface
                )
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
        ) {
            TunnelsListBody(
                tunnels = state.tunnels,
                loading = state.loading,
                busyIds = state.busyIds,
                onCreateNew = { editingRule = TunnelRule() },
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
            servers = hostsState.servers,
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
