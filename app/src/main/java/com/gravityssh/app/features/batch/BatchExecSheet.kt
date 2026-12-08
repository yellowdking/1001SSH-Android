package com.gravityssh.app.features.batch

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.core.BatchExecResult
import com.gravityssh.app.core.BuiltinTemplate
import com.gravityssh.app.core.CommandShortcut
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.shared.components.AgBadge
import com.gravityssh.app.shared.components.AgFilterChip
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgBg
import com.gravityssh.app.shared.theme.AgBorder
import com.gravityssh.app.shared.theme.AgCyan
import com.gravityssh.app.shared.theme.AgDanger
import com.gravityssh.app.shared.theme.AgElevated
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgPanel
import com.gravityssh.app.shared.theme.AgSuccess
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.AgThemeState
import com.gravityssh.app.shared.theme.MonoFontFamily

internal fun formatBatchResultStatus(result: BatchExecResult): String =
    if (result.ok) "成功 ${result.durationMs}ms"
    else if (result.exitCode != 0) "失败 (${result.exitCode})"
    else "失败"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BatchExecSheet(
    batch: BatchStore,
    servers: List<ServerView>,
    shortcuts: List<CommandShortcut> = emptyList(),
    templates: List<BuiltinTemplate> = emptyList(),
    onDismiss: () -> Unit
) {
    val state by batch.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    var showQuickFill by remember { mutableStateOf(false) }
    val groups = remember(servers) {
        servers.map { it.group.ifBlank { "默认分组" } }.distinct().sorted()
    }
    val visibleServers = remember(servers, state.selectedGroup) {
        BatchStore.filterServersByGroup(servers, state.selectedGroup)
    }

    val isGlass = AgThemeState.currentSkin.isGlass
    val sheetBg = if (isGlass) AgElevated.copy(alpha = 0.90f) else AgPanel

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = sheetBg
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.82f),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item(key = "hdr") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("批量执行", style = MaterialTheme.typography.titleMedium, color = AgText)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = { batch.selectAll(servers) },
                            enabled = visibleServers.isNotEmpty() && !state.running
                        ) {
                            Text("全选", color = AgCyan)
                        }
                        if (state.selectedServerIds.isNotEmpty()) {
                            TextButton(
                                onClick = { batch.clearSelection() },
                                enabled = !state.running
                            ) {
                                Text("清空", color = AgMuted)
                            }
                        }
                    }
                }
            }

            if (groups.size > 1) {
                item(key = "groups") {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AgFilterChip(
                            selected = state.selectedGroup.isEmpty(),
                            onClick = { batch.setGroup("") },
                            label = "全部",
                            enabled = !state.running,
                            selectedColor = AgCyan
                        )
                        groups.forEach { g ->
                            AgFilterChip(
                                selected = state.selectedGroup == g,
                                onClick = { batch.setGroup(g) },
                                label = g,
                                enabled = !state.running,
                                selectedColor = AgCyan
                            )
                        }
                    }
                }
            }

            item(key = "servers") {
                if (visibleServers.isEmpty()) {
                    Text("暂无主机", style = MaterialTheme.typography.bodySmall, color = AgMuted)
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        visibleServers.forEach { srv ->
                            val selected = srv.id in state.selectedServerIds
                            AgFilterChip(
                                selected = selected,
                                onClick = { batch.toggleServer(srv.id) },
                                label = srv.name.ifBlank { srv.host },
                                enabled = !state.running,
                                selectedColor = AgAccent
                            )
                        }
                    }
                }
            }

            item(key = "cmd") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (shortcuts.isNotEmpty() || templates.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = { showQuickFill = !showQuickFill },
                                enabled = !state.running,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                            ) {
                                Text(if (showQuickFill) "收起快捷填充" else "快捷命令 / 模板", color = AgCyan, fontSize = 12.sp)
                            }
                            if (state.results.isNotEmpty()) {
                                TextButton(
                                    onClick = { batch.clearResults() },
                                    enabled = !state.running,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text("清空结果", color = AgMuted, fontSize = 12.sp)
                                }
                            }
                        }
                        if (showQuickFill) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                shortcuts.take(12).forEach { sc ->
                                    AgFilterChip(
                                        selected = state.command == sc.command,
                                        onClick = {
                                            batch.setCommand(sc.command)
                                            showQuickFill = false
                                        },
                                        label = sc.name.ifBlank { sc.command.take(16) },
                                        enabled = !state.running,
                                        selectedColor = AgAccent
                                    )
                                }
                                templates.take(10).forEach { tpl ->
                                    AgFilterChip(
                                        selected = state.command == tpl.command,
                                        onClick = {
                                            batch.setCommand(tpl.command)
                                            showQuickFill = false
                                        },
                                        label = tpl.name,
                                        enabled = !state.running,
                                        selectedColor = AgCyan
                                    )
                                }
                            }
                        }
                    }
                    AgTextField(
                        value = state.command,
                        onValueChange = { batch.setCommand(it) },
                        label = "命令",
                        placeholder = "uptime",
                        mono = true,
                        singleLine = false,
                        maxLines = 3,
                        enabled = !state.running
                    )
                    Button(
                        onClick = { batch.execute() },
                        enabled = !state.running && state.command.isNotBlank() && state.selectedServerIds.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = AgAccent),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (state.running) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            text = if (state.running) "执行中..." else "执行 (${state.selectedServerIds.size})",
                            color = Color.White
                        )
                    }
                }
            }

            if (state.results.isNotEmpty()) {
                item(key = "res_div") {
                    HorizontalDivider(color = AgBorder)
                }
                items(state.results, key = { it.serverId }) { res ->
                    BatchResultCard(
                        result = res,
                        onCopy = { text ->
                            clipboard.setText(AnnotatedString(text))
                            batch.showToast("已复制")
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun BatchResultCard(
    result: BatchExecResult,
    onCopy: (String) -> Unit = {}
) {
    var expanded by remember(result.serverId, result.output, result.error) {
        mutableStateOf(!result.ok || result.output.length <= 240)
    }
    val detailText = remember(result.output, result.error) {
        listOf(result.error.trim(), result.output.trimEnd())
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgElevated,
        border = BorderStroke(1.dp, if (result.ok) AgBorder else AgDanger.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = !expanded }
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = result.serverName.ifBlank { result.host },
                    style = MaterialTheme.typography.titleSmall,
                    color = AgText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (detailText.isNotEmpty()) {
                        TextButton(
                            onClick = { onCopy(detailText) },
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Text("复制", color = AgCyan, fontSize = 11.sp)
                        }
                    }
                    AgBadge(
                        text = formatBatchResultStatus(result),
                        color = if (result.ok) AgSuccess else AgDanger
                    )
                }
            }
            if (expanded && detailText.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(AgBg, RoundedCornerShape(8.dp))
                        .padding(8.dp)
                ) {
                    Text(
                        text = detailText.take(4000),
                        fontFamily = MonoFontFamily,
                        fontSize = 11.sp,
                        color = if (result.ok) AgText else AgDanger
                    )
                }
            } else if (!expanded && detailText.isNotEmpty()) {
                Text(
                    text = detailText.lineSequence().firstOrNull().orEmpty(),
                    fontFamily = MonoFontFamily,
                    fontSize = 11.sp,
                    color = AgMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
