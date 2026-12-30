package com.ssh1001.app.features.sftp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import com.ssh1001.app.core.RemoteFileContent
import com.ssh1001.app.core.SFTPFileEntry
import com.ssh1001.app.core.ServerView
import kotlinx.coroutines.launch

@Composable
internal fun SftpOverlays(
    sftp: SftpStore,
    sessionId: String,
    serverId: String = "",
    serverName: String = "",
    currentPath: String,
    peerTargets: List<ServerView>,
    activeSessionCwds: Map<String, String> = emptyMap(),
    activeSessionIdsByServer: Map<String, String> = emptyMap(),
    showMkdir: Boolean,
    selectedEntry: SFTPFileEntry?,
    peerTransferEntry: SFTPFileEntry?,
    renamingEntry: SFTPFileEntry?,
    chmodEntry: SFTPFileEntry?,
    deletingEntry: SFTPFileEntry?,
    deletingBusy: Boolean,
    editingFile: RemoteFileContent?,
    onDismissMkdir: () -> Unit,
    onDismissSelected: () -> Unit,
    onStartPeerTransfer: (SFTPFileEntry) -> Unit,
    onDismissPeerTransfer: () -> Unit,
    onStartRename: (SFTPFileEntry) -> Unit,
    onDismissRename: () -> Unit,
    onStartChmod: (SFTPFileEntry) -> Unit,
    onDismissChmod: () -> Unit,
    onStartDelete: (SFTPFileEntry) -> Unit,
    onDismissDelete: () -> Unit,
    onSetDeleteBusy: (Boolean) -> Unit,
    onOpenEditor: (RemoteFileContent) -> Unit,
    onDismissEditor: () -> Unit,
    onStartDownload: (SFTPFileEntry) -> Unit
) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var loadingEdit by remember { mutableStateOf(false) }

    if (showMkdir) {
        SftpNameInputDialog(
            title = "新建文件夹",
            label = "文件夹名称",
            onConfirm = { name, onDone ->
                sftp.mkdir(sessionId, currentPath, name, onDone)
            },
            onDismiss = onDismissMkdir
        )
    }

    selectedEntry?.let { entry ->
        SftpEntryActionDialog(
            entry = entry,
            loadingEdit = loadingEdit,
            onEdit = {
                if (loadingEdit) return@SftpEntryActionDialog
                loadingEdit = true
                scope.launch {
                    try {
                        sftp.readTextFile(sessionId, entry.path)
                            .onSuccess { content ->
                                onDismissSelected()
                                onOpenEditor(content)
                            }
                            .onFailure { e -> sftp.showToast("打开失败: ${e.message}") }
                    } finally {
                        loadingEdit = false
                    }
                }
            },
            onDownload = { onStartDownload(entry) },
            onCopyEntry = {
                onDismissSelected()
                sftp.copyEntry(sessionId, serverId, serverName, entry)
            },
            onCutEntry = {
                onDismissSelected()
                sftp.cutEntry(sessionId, serverId, serverName, entry)
            },
            onCopyPath = {
                onDismissSelected()
                clipboard.setText(AnnotatedString(entry.path))
                sftp.showToast("已复制")
            },
            onPeerTransfer = { onStartPeerTransfer(entry) },
            onRename = { onStartRename(entry) },
            onChmod = { onStartChmod(entry) },
            onCompress = {
                onDismissSelected()
                sftp.compress(sessionId, currentPath, entry.name)
            },
            onExtract = {
                onDismissSelected()
                sftp.extract(sessionId, entry.path)
            },
            onAlignPerms = {
                onDismissSelected()
                sftp.alignPermissions(sessionId, entry.path)
            },
            onDelete = { onStartDelete(entry) },
            onDismiss = onDismissSelected
        )
    }

    peerTransferEntry?.let { entry ->
        SftpPeerTransferDialog(
            entry = entry,
            servers = peerTargets,
            activeSessionCwds = activeSessionCwds,
            onConfirm = { dstServerId, dstDir ->
                onDismissPeerTransfer()
                val dstSessId = activeSessionIdsByServer[dstServerId].orEmpty()
                sftp.transferToServer(sessionId, listOf(entry.path), dstServerId, dstDir, dstSessId)
            },
            onDismiss = onDismissPeerTransfer
        )
    }

    renamingEntry?.let { entry ->
        SftpNameInputDialog(
            title = "重命名",
            label = "新名称",
            initialValue = entry.name,
            confirmLabel = "重命名",
            onConfirm = { newName, onDone ->
                sftp.rename(sessionId, entry.path, newName, onDone)
            },
            onDismiss = onDismissRename
        )
    }

    chmodEntry?.let { entry ->
        SftpChmodDialog(
            entry = entry,
            onConfirm = { modeOctal, onDone ->
                sftp.chmod(sessionId, entry.path, modeOctal, onDone)
            },
            onDismiss = onDismissChmod
        )
    }

    deletingEntry?.let { entry ->
        SftpDeleteConfirmDialog(
            entry = entry,
            busy = deletingBusy,
            onConfirm = {
                onSetDeleteBusy(true)
                sftp.delete(sessionId, entry.path) { res ->
                    onSetDeleteBusy(false)
                    if (res.isSuccess) onDismissDelete()
                }
            },
            onDismiss = onDismissDelete
        )
    }

    editingFile?.let { file ->
        SftpEditorDialog(
            file = file,
            onSave = { newContent ->
                if (newContent.toByteArray(Charsets.UTF_8).size > 1_048_576) {
                    sftp.showToast("文件内容超过 1 MB，无法保存")
                    return@SftpEditorDialog
                }
                sftp.writeTextFile(sessionId, file.path, newContent)
                    .onSuccess {
                        sftp.showToast("文件已保存")
                        onDismissEditor()
                    }
                    .onFailure { e -> sftp.showToast("保存失败: ${e.message}") }
            },
            onDismiss = onDismissEditor
        )
    }
}
