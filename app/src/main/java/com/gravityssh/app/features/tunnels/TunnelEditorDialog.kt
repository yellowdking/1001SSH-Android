package com.gravityssh.app.features.tunnels

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.core.TunnelMode
import com.gravityssh.app.core.TunnelRule
import com.gravityssh.app.shared.components.AgFilterChip
import com.gravityssh.app.shared.components.AgSwitchRow
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgCyan
import com.gravityssh.app.shared.theme.AgDanger
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgPanel
import com.gravityssh.app.shared.theme.AgText

internal fun formatTunnelModeLabel(mode: String): String = when (mode) {
    TunnelMode.REMOTE -> "远程"
    TunnelMode.DYNAMIC -> "动态"
    else -> "本地"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TunnelEditorDialog(
    initial: TunnelRule,
    servers: List<ServerView>,
    onSave: (TunnelRule) -> Unit,
    onDismiss: () -> Unit
) {
    val defaultServerId = remember(initial.serverId, servers) {
        initial.serverId.ifBlank { servers.firstOrNull()?.id.orEmpty() }
    }
    var serverId by remember(initial) { mutableStateOf(defaultServerId) }
    var name by remember(initial) { mutableStateOf(initial.name) }
    var mode by remember(initial) { mutableStateOf(initial.mode.ifBlank { TunnelMode.LOCAL }) }
    var bindHost by remember(initial) { mutableStateOf(initial.bindHost.ifBlank { "127.0.0.1" }) }
    var listenPortText by remember(initial) {
        mutableStateOf(
            when {
                initial.listenPort > 0 -> initial.listenPort.toString()
                initial.id.isNotBlank() && initial.mode != TunnelMode.REMOTE -> "0"
                else -> ""
            }
        )
    }
    var targetHost by remember(initial) {
        mutableStateOf(initial.targetHost.ifBlank { "127.0.0.1" })
    }
    var targetPortText by remember(initial) {
        mutableStateOf(if (initial.targetPort > 0) initial.targetPort.toString() else "")
    }
    var autoStart by remember(initial) { mutableStateOf(initial.autoStart) }
    var errorMsg by remember(initial) { mutableStateOf<String?>(null) }

    val modes = listOf(
        TunnelMode.LOCAL to "本地",
        TunnelMode.REMOTE to "远程",
        TunnelMode.DYNAMIC to "动态"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AgPanel,
        title = {
            Text(
                text = if (initial.id.isBlank()) "新建隧道" else "编辑隧道",
                color = AgText
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("类型", style = MaterialTheme.typography.labelSmall, color = AgMuted)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    modes.forEach { (id, label) ->
                        AgFilterChip(
                            selected = mode == id,
                            onClick = { mode = id; errorMsg = null },
                            label = label,
                            selectedColor = AgAccent
                        )
                    }
                }

                Text("主机", style = MaterialTheme.typography.labelSmall, color = AgMuted)
                if (servers.isEmpty()) {
                    Text("暂无主机", style = MaterialTheme.typography.bodySmall, color = AgMuted)
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        servers.forEach { srv ->
                            AgFilterChip(
                                selected = serverId == srv.id,
                                onClick = { serverId = srv.id; errorMsg = null },
                                label = srv.name.ifBlank { srv.host },
                                selectedColor = AgCyan
                            )
                        }
                    }
                }

                AgTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = "名称",
                    placeholder = "可选"
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AgTextField(
                        value = bindHost,
                        onValueChange = { bindHost = it; errorMsg = null },
                        label = "监听地址",
                        placeholder = "127.0.0.1",
                        mono = true,
                        modifier = Modifier.weight(1.2f)
                    )
                    AgTextField(
                        value = listenPortText,
                        onValueChange = { raw ->
                            listenPortText = raw.filter(Char::isDigit).take(5)
                            errorMsg = null
                        },
                        label = "监听端口",
                        placeholder = if (mode != TunnelMode.REMOTE) "0=随机" else "8080",
                        mono = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    if (mode != TunnelMode.REMOTE) {
                        AgFilterChip(
                            selected = listenPortText.trim() == "0",
                            onClick = {
                                listenPortText = if (listenPortText.trim() == "0") "" else "0"
                                errorMsg = null
                            },
                            label = "随机",
                            selectedColor = AgCyan
                        )
                    }
                }

                if (mode != TunnelMode.DYNAMIC) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AgTextField(
                            value = targetHost,
                            onValueChange = { targetHost = it; errorMsg = null },
                            label = "目标地址",
                            placeholder = "127.0.0.1",
                            mono = true,
                            modifier = Modifier.weight(1.3f)
                        )
                        AgTextField(
                            value = targetPortText,
                            onValueChange = { raw ->
                                targetPortText = raw.filter(Char::isDigit).take(5)
                                errorMsg = null
                            },
                            label = "目标端口",
                            placeholder = "80",
                            mono = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                AgSwitchRow(
                    label = "自动开启",
                    checked = autoStart,
                    onCheckedChange = { autoStart = it }
                )

                errorMsg?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = AgDanger)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (serverId.isBlank()) {
                        errorMsg = "请选择主机"
                        return@Button
                    }
                    val allowRandom = mode != TunnelMode.REMOTE
                    val rawListen = listenPortText.trim()
                    val lPort = if (rawListen.isEmpty() && allowRandom) 0 else rawListen.toIntOrNull()
                    val minListen = if (allowRandom) 0 else 1
                    if (lPort == null || lPort !in minListen..65535) {
                        errorMsg = if (allowRandom) "请输入有效监听端口 (0-65535)" else "请输入有效监听端口 (1-65535)"
                        return@Button
                    }
                    val isDynamic = mode == TunnelMode.DYNAMIC
                    val tHost = if (isDynamic) "" else targetHost.trim().ifBlank { "127.0.0.1" }
                    val tPort = if (isDynamic) 0 else targetPortText.trim().toIntOrNull() ?: -1
                    if (!isDynamic && tPort !in 1..65535) {
                        errorMsg = "请输入有效目标端口 (1-65535)"
                        return@Button
                    }
                    onSave(
                        initial.copy(
                            serverId = serverId,
                            name = name.trim(),
                            mode = mode,
                            bindHost = bindHost.trim().ifBlank { "127.0.0.1" },
                            listenPort = lPort,
                            targetHost = tHost,
                            targetPort = if (isDynamic) 0 else tPort,
                            autoStart = autoStart
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
            ) {
                Text("保存", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = AgMuted) }
        }
    )
}
