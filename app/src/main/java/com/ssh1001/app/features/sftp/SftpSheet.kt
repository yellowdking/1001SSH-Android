package com.ssh1001.app.features.sftp

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ssh1001.app.core.RemoteFileContent
import com.ssh1001.app.core.SFTPFileEntry
import com.ssh1001.app.core.ServerView
import com.ssh1001.app.shared.theme.AgBg
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
fun SftpSheet(
    sftp: SftpStore,
    sessionId: String,
    serverId: String = "",
    serverName: String,
    homeDir: String,
    currentDir: String,
    followTerminal: Boolean = true,
    peerTargets: List<ServerView> = emptyList(),
    activeSessionCwds: Map<String, String> = emptyMap(),
    activeSessionIdsByServer: Map<String, String> = emptyMap(),
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val sid = sessionId

    val transfer by remember(sftp, sid) {
        sftp.state.map { it.transfers[sid] }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = sftp.state.value.transfers[sid])
    val mutatedTick by remember(sftp) {
        sftp.state.map { it.mutatedTick }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = sftp.state.value.mutatedTick)
    val clipboard by remember(sftp) {
        sftp.state.map { it.clipboard }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = sftp.state.value.clipboard)
    val listState = rememberLazyListState()

    val initialPath = remember(sid) { currentDir.ifBlank { homeDir } }
    var currentPath by remember(sid) { mutableStateOf(initialPath) }
    var requestedPath by remember(sid) { mutableStateOf(initialPath) }
    var lastLoadedPath by remember(sid) { mutableStateOf("") }
    var failedPath by remember(sid) { mutableStateOf<String?>(null) }
    var parentPath by remember(sid) { mutableStateOf("/") }
    var entries by remember(sid) { mutableStateOf<List<SFTPFileEntry>>(emptyList()) }
    var showHidden by remember(sid) { mutableStateOf(false) }
    var loading by remember(sid) { mutableStateOf(true) }
    var errorMsg by remember(sid) { mutableStateOf<String?>(null) }
    var showMkdir by remember(sid) { mutableStateOf(false) }
    var selectedEntry by remember(sid) { mutableStateOf<SFTPFileEntry?>(null) }
    var peerTransferEntry by remember(sid) { mutableStateOf<SFTPFileEntry?>(null) }
    var renamingEntry by remember(sid) { mutableStateOf<SFTPFileEntry?>(null) }
    var chmodEntry by remember(sid) { mutableStateOf<SFTPFileEntry?>(null) }
    var deletingEntry by remember(sid) { mutableStateOf<SFTPFileEntry?>(null) }
    var deletingBusy by remember(sid) { mutableStateOf(false) }
    var editingFile by remember(sid) { mutableStateOf<RemoteFileContent?>(null) }
    var savedDownloadPath by rememberSaveable(sid) { mutableStateOf<String?>(null) }
    var savedDownloadName by rememberSaveable(sid) { mutableStateOf<String?>(null) }
    var savedDownloadIsDir by rememberSaveable(sid) { mutableStateOf(false) }
    var reloadJob by remember(sid) { mutableStateOf<Job?>(null) }
    var reloadGen by remember(sid) { mutableIntStateOf(0) }

    val reload: (String) -> Unit = { path ->
        requestedPath = path
        reloadJob?.cancel()
        val gen = ++reloadGen
        reloadJob = scope.launch {
            loading = true
            errorMsg = null
            failedPath = null
            try {
                val res = sftp.list(sid, path, showHidden).getOrThrow()
                if (reloadGen != gen) return@launch
                val pathChanged = res.path != lastLoadedPath
                currentPath = res.path
                requestedPath = res.path
                parentPath = res.parent
                entries = res.entries
                lastLoadedPath = res.path
                if (pathChanged) {
                    listState.scrollToItem(0)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (reloadGen == gen) {
                    errorMsg = e.message ?: "读取目录失败"
                    failedPath = path
                    if (lastLoadedPath.isNotBlank()) {
                        // Keep currently visible directory as target for subsequent hidden-toggle/mutation reloads
                        requestedPath = currentPath
                    }
                }
            } finally {
                if (reloadGen == gen) loading = false
            }
        }
    }

    var lastFollowedDir by remember(sid) { mutableStateOf(initialPath) }
    LaunchedEffect(sid, currentDir, followTerminal) {
        if (followTerminal && currentDir.isNotBlank() && currentDir != lastFollowedDir) {
            lastFollowedDir = currentDir
            if (currentDir != requestedPath) {
                reload(currentDir)
            }
        }
    }

    LaunchedEffect(sid, showHidden, mutatedTick) { reload(requestedPath) }

    val uploadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        sftp.startUpload(sid, currentPath, uri)
    }

    val downloadLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
        val pending = sftp.consumePendingDownloadTarget(sid)
        val targetPath = pending?.remotePath ?: savedDownloadPath
        val targetName = pending?.name ?: savedDownloadName
        val targetIsDir = pending?.isDir ?: savedDownloadIsDir
        savedDownloadPath = null
        savedDownloadName = null
        savedDownloadIsDir = false
        if (uri == null) return@rememberLauncherForActivityResult
        if (targetPath.isNullOrBlank() || targetName.isNullOrBlank()) {
            sftp.deletePartialDocument(uri)
            sftp.showToast("下载目标已失效，请重新发起下载")
            return@rememberLauncherForActivityResult
        }
        sftp.startDownload(sid, targetPath, targetName, targetIsDir, uri)
    }

    val hasLoadedOnce = lastLoadedPath.isNotBlank()
    val canNavigateUp = currentPath != "/" && parentPath.isNotBlank() && parentPath != currentPath

    val handleBack: () -> Boolean = handleBack@{
        if (errorMsg != null && hasLoadedOnce) {
            errorMsg = null
            failedPath = null
            return@handleBack true
        }
        if (canNavigateUp) {
            reload(parentPath)
            return@handleBack true
        }
        false
    }

    BackHandler(enabled = editingFile == null) {
        if (!handleBack()) onDismiss()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = AgBg
        ) {
            SftpBrowserContent(
                serverName = serverName,
                currentPath = currentPath,
                canNavigateUp = canNavigateUp,
                showHidden = showHidden,
                loading = loading,
                hasLoadedOnce = hasLoadedOnce,
                errorMsg = errorMsg,
                transfer = transfer,
                clipboard = clipboard,
                entries = entries,
                listState = listState,
                onUp = { if (canNavigateUp) reload(parentPath) },
                onHome = { reload(homeDir) },
                onRefresh = { reload(if (hasLoadedOnce) currentPath else (failedPath ?: requestedPath)) },
                onRetryError = { reload(failedPath ?: requestedPath) },
                onDismissError = { errorMsg = null; failedPath = null },
                onToggleHidden = { showHidden = !showHidden },
                onMkdir = { showMkdir = true },
                onUpload = { uploadLauncher.launch(arrayOf("*/*")) },
                onPaste = { sftp.pasteInto(sid, serverId, currentPath) },
                onClearClipboard = { sftp.clearClipboard() },
                onCancelTransfer = { sftp.cancelTransfer(sid) },
                onTapEntry = { if (it.isDir) reload(it.path) else selectedEntry = it },
                onMenuEntry = { selectedEntry = it },
                onDismiss = onDismiss
            )
        }

        SftpOverlays(
            sftp = sftp,
            sessionId = sid,
            serverId = serverId,
            serverName = serverName,
            currentPath = currentPath,
            peerTargets = peerTargets,
            activeSessionCwds = activeSessionCwds,
            activeSessionIdsByServer = activeSessionIdsByServer,
            showMkdir = showMkdir,
            selectedEntry = selectedEntry,
            peerTransferEntry = peerTransferEntry,
            renamingEntry = renamingEntry,
            chmodEntry = chmodEntry,
            deletingEntry = deletingEntry,
            deletingBusy = deletingBusy,
            editingFile = editingFile,
            onDismissMkdir = { showMkdir = false },
            onDismissSelected = { selectedEntry = null },
            onStartPeerTransfer = { selectedEntry = null; peerTransferEntry = it },
            onDismissPeerTransfer = { peerTransferEntry = null },
            onStartRename = { selectedEntry = null; renamingEntry = it },
            onDismissRename = { renamingEntry = null },
            onStartChmod = { selectedEntry = null; chmodEntry = it },
            onDismissChmod = { chmodEntry = null },
            onStartDelete = { selectedEntry = null; deletingEntry = it },
            onDismissDelete = { deletingEntry = null },
            onSetDeleteBusy = { deletingBusy = it },
            onOpenEditor = { editingFile = it },
            onDismissEditor = { editingFile = null },
            onStartDownload = { entry ->
                selectedEntry = null
                val suggested = if (entry.isDir) "${entry.name}.tar.gz" else entry.name
                sftp.setPendingDownloadTarget(sid, entry.path, suggested, entry.isDir)
                savedDownloadPath = entry.path
                savedDownloadName = suggested
                savedDownloadIsDir = entry.isDir
                downloadLauncher.launch(suggested)
            }
        )
    }
}
