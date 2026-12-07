package com.gravityssh.app.features.sftp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.gravityssh.app.core.RemoteFileContent
import com.gravityssh.app.core.SFTPFileEntry
import com.gravityssh.app.core.ServerView
import kotlinx.coroutines.launch

@Composable
internal fun SftpOverlays(
    sftp: SftpStore,
    sessionId: String,
    currentPath: String,
    peerTargets: List<ServerView>,
    showMkdir: Boolean,
    selectedEntry: SFTPFileEntry?,
    peerTransferEntry: SFTPFileEntry?,
    renamingEntry: SFTPFileEntry?,
    deletingEntry: SFTPFileEntry?,
    deletingBusy: Boolean,
    editingFile: RemoteFileContent?,
    onDismissMkdir: () -> Unit,
    onDismissSelected: () -> Unit,
    onStartPeerTransfer: (SFTPFileEntry) -> Unit,
    onDismissPeerTransfer: () -> Unit,
    onStartRename: (SFTPFileEntry) -> Unit,
    onDismissRename: () -> Unit,
    onStartDelete: (SFTPFileEntry) -> Unit,
    onDismissDelete: () -> Unit,
    onSetDeleteBusy: (Boolean) -> Unit,
    onOpenEditor: (RemoteFileContent) -> Unit,
    onDismissEditor: () -> Unit,
    onStartDownload: (SFTPFileEntry) -> Unit
) {
    val scope = rememberCoroutineScope()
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
            onPeerTransfer = { onStartPeerTransfer(entry) },
            onRename = { onStartRename(entry) },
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
            onConfirm = { dstServerId, dstDir ->
                onDismissPeerTransfer()
                sftp.transferToServer(sessionId, listOf(entry.path), dstServerId, dstDir)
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
