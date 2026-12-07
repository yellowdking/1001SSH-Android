package com.gravityssh.app.features.sftp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import com.gravityssh.app.core.SFTPFileEntry
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.shared.components.AgFilterChip
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgCyan
import com.gravityssh.app.shared.theme.AgDanger
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgPanel
import com.gravityssh.app.shared.theme.AgText

@Composable
fun SftpNameInputDialog(
    title: String,
    label: String,
    initialValue: String = "",
    confirmLabel: String = "确定",
    onConfirm: (name: String, onDone: (Result<Unit>) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    var busy by remember { mutableStateOf(false) }
    var submitError by remember { mutableStateOf<String?>(null) }

    val trimmed = text.trim()
    val nameInvalid = trimmed.isNotEmpty() && ('/' in trimmed || trimmed == "." || trimmed == "..")
    val validationError = if (nameInvalid) "名称不能包含 /，也不能为 . 或 .." else null
    val canSubmit = trimmed.isNotEmpty() && !nameInvalid && !busy

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = AgPanel,
        title = { Text(title, color = AgText) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AgTextField(
                    value = text,
                    onValueChange = { text = it; submitError = null },
                    label = label,
                    mono = true,
                    enabled = !busy
                )
                val err = validationError ?: submitError
                if (err != null) {
                    Text(err, style = MaterialTheme.typography.bodySmall, color = AgDanger)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (!canSubmit) return@Button
                    busy = true
                    submitError = null
                    onConfirm(trimmed) { res ->
                        busy = false
                        res.onSuccess { onDismiss() }
                            .onFailure { submitError = it.message ?: "操作失败" }
                    }
                },
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (busy) "处理中..." else confirmLabel, color = Color.White)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消", color = AgMuted) } }
    )
}

@Composable
fun SftpDeleteConfirmDialog(
    entry: SFTPFileEntry,
    busy: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = AgPanel,
        title = { Text("确认删除", color = AgText) },
        text = {
            Text(
                text = if (entry.isDir) "将递归删除目录「${entry.name}」及全部子文件，操作不可恢复。"
                else "确定删除文件「${entry.name}」？",
                color = AgMuted,
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = AgDanger)
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (busy) "删除中..." else "确认删除", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消", color = AgMuted) }
        }
    )
}

@Composable
fun SftpEntryActionDialog(
    entry: SFTPFileEntry,
    loadingEdit: Boolean = false,
    onEdit: () -> Unit,
    onDownload: () -> Unit,
    onPeerTransfer: () -> Unit,
    onRename: () -> Unit,
    onCompress: () -> Unit,
    onExtract: () -> Unit,
    onAlignPerms: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val isArchive = !entry.isDir && SftpArchiveOps.isSupportedArchiveName(entry.name)
    AlertDialog(
        onDismissRequest = { if (!loadingEdit) onDismiss() },
        containerColor = AgPanel,
        title = { Text(entry.name, color = AgText, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.fillMaxWidth()) {
                if (!entry.isDir) {
                    ActionItem(
                        label = if (loadingEdit) "读取中..." else "编辑",
                        color = AgCyan,
                        enabled = !loadingEdit,
                        busy = loadingEdit,
                        onClick = onEdit
                    )
                    ActionItem("下载", AgText, !loadingEdit, false, onDownload)
                }
                ActionItem("跨机传输", AgCyan, !loadingEdit, false, onPeerTransfer)
                ActionItem("重命名", AgText, !loadingEdit, false, onRename)
                ActionItem("压缩", AgText, !loadingEdit, false, onCompress)
                if (isArchive) ActionItem("解压", AgCyan, !loadingEdit, false, onExtract)
                ActionItem("权限对齐", AgText, !loadingEdit, false, onAlignPerms)
                ActionItem("删除", AgDanger, !loadingEdit, false, onDelete)
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss, enabled = !loadingEdit) { Text("关闭", color = AgMuted) } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SftpPeerTransferDialog(
    entry: SFTPFileEntry,
    servers: List<ServerView>,
    onConfirm: (dstServerId: String, dstDir: String) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedServerId by remember(servers) {
        mutableStateOf(servers.firstOrNull()?.id.orEmpty())
    }
    var dstDir by remember { mutableStateOf("/tmp") }

    val canSubmit = selectedServerId.isNotBlank() && dstDir.trim().startsWith("/")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AgPanel,
        title = { Text("跨机传输 · ${entry.name}", color = AgText, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("目标主机", style = MaterialTheme.typography.labelSmall, color = AgMuted)
                if (servers.isEmpty()) {
                    Text("暂无其他主机", style = MaterialTheme.typography.bodySmall, color = AgMuted)
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        servers.forEach { srv ->
                            AgFilterChip(
                                selected = selectedServerId == srv.id,
                                onClick = { selectedServerId = srv.id },
                                label = srv.name.ifBlank { srv.host },
                                selectedColor = AgCyan
                            )
                        }
                    }
                }
                AgTextField(
                    value = dstDir,
                    onValueChange = { dstDir = it },
                    label = "目标目录",
                    placeholder = "/tmp",
                    mono = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(selectedServerId, dstDir.trim()) },
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
            ) {
                Text("传输", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = AgMuted) }
        }
    )
}

@Composable
private fun ActionItem(
    label: String,
    color: Color,
    enabled: Boolean = true,
    busy: Boolean = false,
    onClick: () -> Unit
) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = color)
                Spacer(Modifier.width(8.dp))
            }
            Text(label, color = if (enabled) color else AgMuted, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
