package com.ssh1001.app.features.sftp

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.input.KeyboardType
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
import com.ssh1001.app.core.SFTPFileEntry
import com.ssh1001.app.core.ServerView
import com.ssh1001.app.shared.components.AgFilterChip
import com.ssh1001.app.shared.components.AgTextField
import com.ssh1001.app.shared.theme.AgAccent
import com.ssh1001.app.shared.theme.AgCyan
import com.ssh1001.app.shared.theme.AgDanger
import com.ssh1001.app.shared.theme.AgMuted
import com.ssh1001.app.shared.theme.AgPanel
import com.ssh1001.app.shared.theme.AgText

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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SftpChmodDialog(
    entry: SFTPFileEntry,
    onConfirm: (modeOctal: String, onDone: (Result<Unit>) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    val initialOctal = remember(entry.mode, entry.isDir) {
        parseModeStringToOctal(entry.mode, entry.isDir)
    }
    var modeText by remember(initialOctal) { mutableStateOf(initialOctal) }
    var busy by remember { mutableStateOf(false) }
    var submitError by remember { mutableStateOf<String?>(null) }

    val trimmed = modeText.trim()
    val validOctal = trimmed.length in 3..4 && trimmed.all { it in '0'..'7' }
    val canSubmit = validOctal && !busy
    val presets = if (entry.isDir) listOf("755", "700", "775") else listOf("644", "600", "755")

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = AgPanel,
        title = { Text("修改权限 · ${entry.name}", color = AgText, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    presets.forEach { p ->
                        AgFilterChip(
                            selected = trimmed == p,
                            onClick = { if (!busy) { modeText = p; submitError = null } },
                            label = p,
                            selectedColor = AgCyan
                        )
                    }
                }
                AgTextField(
                    value = modeText,
                    onValueChange = { raw ->
                        modeText = raw.filter { it in '0'..'7' }.take(4)
                        submitError = null
                    },
                    label = "权限 (八进制)",
                    placeholder = if (entry.isDir) "755" else "644",
                    mono = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    enabled = !busy
                )
                val err = if (trimmed.isNotEmpty() && !validOctal) "请输入八进制权限（如 755 或 644）" else submitError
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
                Text(if (busy) "处理中..." else "保存", color = Color.White)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消", color = AgMuted) } }
    )
}

@Composable
fun SftpEntryActionDialog(
    entry: SFTPFileEntry,
    loadingEdit: Boolean = false,
    onEdit: () -> Unit,
    onDownload: () -> Unit,
    onCopyEntry: () -> Unit = {},
    onCutEntry: () -> Unit = {},
    onCopyPath: () -> Unit,
    onPeerTransfer: () -> Unit,
    onRename: () -> Unit,
    onChmod: () -> Unit,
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
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            ) {
                if (!entry.isDir) {
                    ActionItem(
                        label = if (loadingEdit) "读取中..." else "编辑",
                        color = AgCyan,
                        enabled = !loadingEdit,
                        busy = loadingEdit,
                        onClick = onEdit
                    )
                }
                ActionItem("下载", AgText, !loadingEdit, false, onDownload)
                ActionItem("复制", AgCyan, !loadingEdit, false, onCopyEntry)
                ActionItem("剪切", AgCyan, !loadingEdit, false, onCutEntry)
                ActionItem("复制路径", AgText, !loadingEdit, false, onCopyPath)
                ActionItem("跨机传输", AgCyan, !loadingEdit, false, onPeerTransfer)
                ActionItem("重命名", AgText, !loadingEdit, false, onRename)
                ActionItem("修改权限", AgText, !loadingEdit, false, onChmod)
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
    activeSessionCwds: Map<String, String> = emptyMap(),
    onConfirm: (dstServerId: String, dstDir: String) -> Unit,
    onDismiss: () -> Unit
) {
    val firstServer = servers.firstOrNull()
    var selectedServerId by remember(servers) {
        mutableStateOf(firstServer?.id.orEmpty())
    }
    var dstDir by remember(servers) {
        mutableStateOf(resolvePeerDefaultDstDir(firstServer, activeSessionCwds))
    }
    var dstDirEdited by remember { mutableStateOf(false) }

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
                                onClick = {
                                    selectedServerId = srv.id
                                    if (!dstDirEdited) {
                                        dstDir = resolvePeerDefaultDstDir(srv, activeSessionCwds)
                                    }
                                },
                                label = srv.name.ifBlank { srv.host },
                                selectedColor = AgCyan
                            )
                        }
                    }
                }
                AgTextField(
                    value = dstDir,
                    onValueChange = {
                        dstDir = it
                        dstDirEdited = true
                    },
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
