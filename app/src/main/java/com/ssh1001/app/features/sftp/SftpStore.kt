package com.ssh1001.app.features.sftp

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.ssh1001.app.core.CoreBridgeClient
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.RemoteFileContent
import com.ssh1001.app.core.SFTPFileEntry
import com.ssh1001.app.core.SFTPListResult
import com.ssh1001.app.core.SFTPPeerTransferRequest
import com.ssh1001.app.core.SFTPPeerTransferResult
import com.ssh1001.app.core.TransferProgress
import com.ssh1001.app.core.VaultAware
import com.ssh1001.app.core.call
import com.ssh1001.app.core.callUnit
import com.ssh1001.app.core.payloadOf
import com.ssh1001.app.core.rpc
import com.ssh1001.app.shared.Toaster
import com.ssh1001.app.shared.runCatchingNonCancel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class SftpClipboardMode { COPY, CUT }

data class SftpClipboardState(
    val mode: SftpClipboardMode,
    val srcSessionId: String,
    val srcServerId: String,
    val srcServerName: String,
    val path: String,
    val name: String,
    val isDir: Boolean
)

data class SftpUiState(
    val transfers: Map<String, TransferProgress> = emptyMap(),
    val mutatedTick: Int = 0,
    val clipboard: SftpClipboardState? = null
)

internal fun formatTransferModeSuffix(mode: String): String = when (mode) {
    "direct_push" -> "（直连）"
    "direct_pull" -> "（反向直连）"
    "relay" -> "（中转）"
    else -> ""
}

internal fun checkSftpPasteSelfConflict(
    clip: SftpClipboardState,
    dstSessionId: String,
    dstServerId: String,
    dstDir: String
): String? {
    val sameEndpoint =
        (clip.srcServerId.isNotBlank() && dstServerId.isNotBlank() && clip.srcServerId == dstServerId) ||
            (clip.srcSessionId.isNotBlank() && clip.srcSessionId == dstSessionId)
    if (!sameEndpoint) return null
    val cleanSrc = clip.path.trimEnd('/').ifEmpty { "/" }
    val cleanDstDir = dstDir.trim().trimEnd('/').ifEmpty { "/" }
    val base = cleanSrc.substringAfterLast('/')
    val dstPath = if (cleanDstDir == "/") "/$base" else "$cleanDstDir/$base"
    if (dstPath == cleanSrc || (clip.isDir && (cleanDstDir == cleanSrc || cleanDstDir.startsWith("$cleanSrc/")))) {
        return "源路径与目标路径相同"
    }
    return null
}

data class PendingSftpDownload(val remotePath: String, val name: String, val isDir: Boolean)

/** Android-dependent file access kept behind a seam so transfer logic is JVM-testable. Uris are passed as strings. */
internal interface SftpLocalFiles {
    val cacheDir: File
    fun queryDisplayName(uri: String): String?
    fun openInput(uri: String): InputStream?
    fun openOutput(uri: String): OutputStream?
    fun deleteDocument(uri: String)
}

internal class AndroidSftpLocalFiles(private val appContext: Context) : SftpLocalFiles {
    override val cacheDir: File get() = appContext.cacheDir

    override fun queryDisplayName(uri: String): String? {
        var rawName: String? = null
        runCatching {
            appContext.contentResolver.query(
                Uri.parse(uri), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (ni >= 0 && !c.isNull(ni)) rawName = c.getString(ni)
                }
            }
        }
        return rawName
    }

    override fun openInput(uri: String): InputStream? = appContext.contentResolver.openInputStream(Uri.parse(uri))

    override fun openOutput(uri: String): OutputStream? = appContext.contentResolver.openOutputStream(Uri.parse(uri))

    override fun deleteDocument(uri: String) {
        runCatching {
            val parsed = Uri.parse(uri)
            val deleted = runCatching {
                DocumentsContract.deleteDocument(appContext.contentResolver, parsed)
            }.getOrDefault(false)
            if (!deleted) {
                appContext.contentResolver.delete(parsed, null, null)
            }
        }
    }
}

internal object SftpArchiveOps {
    val SUPPORTED_ARCHIVE_SUFFIXES = listOf(".tar.gz", ".tgz", ".tar.bz2", ".tar.xz", ".zip", ".tar")

    fun isSupportedArchiveName(name: String): Boolean {
        val lower = name.lowercase()
        return SUPPORTED_ARCHIVE_SUFFIXES.any { lower.endsWith(it) }
    }
}

class SftpStore internal constructor(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster,
    activeSessionIds: StateFlow<List<String>>,
    private val files: SftpLocalFiles,
    private val ioDispatcher: CoroutineDispatcher
) : VaultAware {

    constructor(
        appContext: Context,
        core: CoreBridgeClient,
        scope: CoroutineScope,
        toaster: Toaster,
        activeSessionIds: StateFlow<List<String>>,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    ) : this(core, scope, toaster, activeSessionIds, AndroidSftpLocalFiles(appContext.applicationContext), ioDispatcher)

    private val _state = MutableStateFlow(SftpUiState())
    val state: StateFlow<SftpUiState> = _state.asStateFlow()

    private val jobs = ConcurrentHashMap<String, Job>()
    private val activeTransferIds = ConcurrentHashMap<String, String>()
    private val pendingDownloads = ConcurrentHashMap<String, PendingSftpDownload>()

    init {
        scope.launch {
            core.events.collect { ev ->
                when (ev) {
                    is CoreEvent.SftpProgress -> {
                        val p = ev.progress
                        if (jobs.containsKey(p.sessionId)) {
                            val trackedId = activeTransferIds[p.sessionId]
                            if (p.transferId.isNotBlank()) {
                                if (trackedId == null) {
                                    activeTransferIds[p.sessionId] = p.transferId
                                } else if (trackedId != p.transferId) {
                                    return@collect
                                }
                            }
                            _state.update { it.copy(transfers = it.transfers + (p.sessionId to p)) }
                        }
                    }
                    is CoreEvent.SftpPeerDone -> bumpTick()
                    else -> Unit
                }
            }
        }
        scope.launch {
            var prev = emptySet<String>()
            activeSessionIds.collect { ids ->
                val cur = ids.toSet()
                (prev - cur).forEach { cancelSession(it) }
                prev = cur
            }
        }
        scope.launch(ioDispatcher) { purgeTempFiles() }
    }

    override fun onVaultUnlocked() {}

    override fun onVaultLocked() {
        val activeIds = jobs.keys.toList()
        val running = jobs.values.toList()
        running.forEach { it.cancel() }
        pendingDownloads.clear()
        _state.value = SftpUiState(mutatedTick = _state.value.mutatedTick)
        activeIds.forEach { sid ->
            scope.launch(NonCancellable) {
                runCatchingNonCancel { core.callUnit("sftpCancelTransfer", rpc("sessionId" to sid)) }
            }
        }
        scope.launch(ioDispatcher) {
            running.forEach { it.join() }
            purgeTempFiles()
        }
    }

    fun showToast(message: String) = toaster.show(message)

    fun copyEntry(sessionId: String, serverId: String, serverName: String, entry: SFTPFileEntry) {
        _state.update {
            it.copy(
                clipboard = SftpClipboardState(
                    mode = SftpClipboardMode.COPY,
                    srcSessionId = sessionId,
                    srcServerId = serverId,
                    srcServerName = serverName,
                    path = entry.path,
                    name = entry.name,
                    isDir = entry.isDir
                )
            )
        }
        toaster.show("已复制 ${entry.name}")
    }

    fun cutEntry(sessionId: String, serverId: String, serverName: String, entry: SFTPFileEntry) {
        _state.update {
            it.copy(
                clipboard = SftpClipboardState(
                    mode = SftpClipboardMode.CUT,
                    srcSessionId = sessionId,
                    srcServerId = serverId,
                    srcServerName = serverName,
                    path = entry.path,
                    name = entry.name,
                    isDir = entry.isDir
                )
            )
        }
        toaster.show("已剪切 ${entry.name}")
    }

    fun clearClipboard() {
        _state.update { it.copy(clipboard = null) }
    }

    fun pasteInto(
        dstSessionId: String,
        dstServerId: String,
        dstDir: String,
        onDone: (Result<SFTPPeerTransferResult>) -> Unit = {}
    ) {
        val clip = _state.value.clipboard ?: return
        val conflict = checkSftpPasteSelfConflict(clip, dstSessionId, dstServerId, dstDir)
        if (conflict != null) {
            toaster.show(conflict)
            onDone(Result.failure(IllegalArgumentException(conflict)))
            return
        }
        val targetDir = dstDir.trim().ifBlank { "/" }
        var outcome: Result<SFTPPeerTransferResult>? = null
        launchTransfer(
            sessionId = dstSessionId,
            reloadOnSuccess = true,
            successMsg = {
                val res = outcome?.getOrNull()
                val warn = res?.sourceDeleteWarn.orEmpty()
                if (warn.isNotBlank()) {
                    warn
                } else {
                    val suffix = formatTransferModeSuffix(res?.transferMode.orEmpty())
                    val verb = if (clip.mode == SftpClipboardMode.CUT) "已移动" else "已粘贴"
                    "$verb$suffix"
                }
            },
            cancelMsg = { "已取消传输" },
            failMsg = { err ->
                onDone(Result.failure(err))
                "粘贴失败: ${err.message}"
            }
        ) {
            val req = SFTPPeerTransferRequest(
                srcSessionId = clip.srcSessionId,
                srcServerId = clip.srcServerId,
                srcPaths = listOf(clip.path),
                dstSessionId = dstSessionId,
                dstServerId = dstServerId,
                dstDir = targetDir,
                deleteSource = clip.mode == SftpClipboardMode.CUT
            )
            val res = core.call<SFTPPeerTransferResult>("sftpTransferToServer", payloadOf(req)).getOrThrow()
            if (clip.mode == SftpClipboardMode.CUT && res.moved) {
                _state.update { if (it.clipboard == clip) it.copy(clipboard = null) else it }
            }
            outcome = Result.success(res)
            onDone(Result.success(res))
        }
    }

    // ---- Browsing ----

    suspend fun list(sessionId: String, path: String, showHidden: Boolean): Result<SFTPListResult> =
        core.call<SFTPListResult>("sftpList", rpc("sessionId" to sessionId, "remotePath" to path)).map { res ->
            if (showHidden) res else res.copy(entries = res.entries.filterNot { it.name.startsWith(".") })
        }

    suspend fun readTextFile(sessionId: String, remotePath: String): Result<RemoteFileContent> =
        core.call("sftpReadTextFile", rpc("sessionId" to sessionId, "remotePath" to remotePath))

    suspend fun writeTextFile(sessionId: String, remotePath: String, content: String): Result<Unit> =
        core.callUnit(
            "sftpWriteTextFile",
            rpc("sessionId" to sessionId, "remotePath" to remotePath, "content" to content)
        ).onSuccess { bumpTick() }

    // ---- File actions (fire-and-forget; toast on failure) ----

    fun mkdir(sessionId: String, currentDir: String, name: String, onDone: (Result<Unit>) -> Unit = {}) {
        val path = "${currentDir.trimEnd('/')}/$name"
        runOp(errorPrefix = "新建失败", onDone = onDone) {
            core.callUnit("sftpMkdir", rpc("sessionId" to sessionId, "remotePath" to path))
        }
    }

    fun rename(sessionId: String, oldPath: String, newName: String, onDone: (Result<Unit>) -> Unit = {}) {
        val dst = "${oldPath.substringBeforeLast('/')}/$newName"
        runOp(errorPrefix = "重命名失败", onDone = onDone) {
            core.callUnit("sftpRename", rpc("sessionId" to sessionId, "oldPath" to oldPath, "newPath" to dst))
        }
    }

    fun delete(sessionId: String, remotePath: String, onDone: (Result<Unit>) -> Unit = {}) {
        runOp(errorPrefix = "删除失败", onDone = onDone) {
            core.callUnit("sftpDelete", rpc("sessionId" to sessionId, "remotePath" to remotePath))
        }
    }

    fun chmod(sessionId: String, remotePath: String, modeOctal: String, onDone: (Result<Unit>) -> Unit = {}) {
        runOp(errorPrefix = "权限修改失败", onDone = onDone) {
            core.callUnit(
                "sftpChmod",
                rpc("sessionId" to sessionId, "remotePath" to remotePath, "modeOctal" to modeOctal)
            ).onSuccess { toaster.show("权限已修改") }
        }
    }

    fun compress(sessionId: String, currentDir: String, entryName: String, onDone: (Result<Unit>) -> Unit = {}) {
        runOp(errorPrefix = "压缩失败", onDone = onDone) {
            core.call<String>(
                "sftpCompress",
                rpc(
                    "sessionId" to sessionId,
                    "remoteDir" to currentDir,
                    "names" to listOf(entryName),
                    "format" to "tar.gz"
                )
            ).map { archive ->
                toaster.show("已压缩为 ${archive.ifBlank { "$entryName.tar.gz" }}")
            }
        }
    }

    fun extract(sessionId: String, archivePath: String, onDone: (Result<Unit>) -> Unit = {}) {
        runOp(errorPrefix = "解压失败", onDone = onDone) {
            core.callUnit("sftpExtractArchive", rpc("sessionId" to sessionId, "remotePath" to archivePath))
                .onSuccess { toaster.show("解压完成") }
        }
    }

    fun alignPermissions(sessionId: String, remotePath: String, onDone: (Result<Unit>) -> Unit = {}) {
        runOp(errorPrefix = "权限对齐失败", onDone = onDone) {
            core.call<String>("sftpAlignPermissions", rpc("sessionId" to sessionId, "remotePath" to remotePath))
                .map { mode -> toaster.show("权限已对齐为 $mode") }
        }
    }

    private fun runOp(
        errorPrefix: String,
        reloadOnSuccess: Boolean = true,
        onDone: (Result<Unit>) -> Unit = {},
        block: suspend () -> Result<Unit>
    ) {
        scope.launch {
            val res = block()
            res.onSuccess { if (reloadOnSuccess) bumpTick() }
                .onFailure { err -> toaster.show("$errorPrefix: ${err.message}") }
            onDone(res)
        }
    }

    // ---- Transfers ----

    fun setPendingDownloadTarget(sessionId: String, remotePath: String, name: String, isDir: Boolean) {
        pendingDownloads[sessionId] = PendingSftpDownload(remotePath, name, isDir)
    }

    fun consumePendingDownloadTarget(sessionId: String): PendingSftpDownload? = pendingDownloads.remove(sessionId)

    fun cancelTransfer(sessionId: String) {
        val transferId = activeTransferIds.remove(sessionId).orEmpty()
        jobs[sessionId]?.cancel()
        if (sessionId.isNotBlank()) {
            scope.launch(NonCancellable) {
                val payload = if (transferId.isNotBlank()) {
                    rpc("transferId" to transferId, "sessionId" to sessionId)
                } else {
                    rpc("sessionId" to sessionId)
                }
                runCatchingNonCancel { core.callUnit("sftpCancelTransfer", payload) }
            }
        }
    }

    /** Deletes a partial SAF document (picker result that is no longer used). */
    fun deletePartialDocument(uri: Uri) {
        val s = uri.toString()
        scope.launch(ioDispatcher + NonCancellable) { files.deleteDocument(s) }
    }

    fun startUpload(sessionId: String, remoteDir: String, uri: Uri) =
        startUploadFrom(sessionId, remoteDir, uri.toString())

    /** [isDir] downloads the folder as tar.gz; [fileName] is the picked document's name. */
    fun startDownload(sessionId: String, remotePath: String, fileName: String, isDir: Boolean, uri: Uri) =
        startDownloadTo(sessionId, remotePath, fileName, isDir, uri.toString())

    fun transferToServer(
        srcSessionId: String,
        srcPaths: List<String>,
        dstServerId: String,
        dstDir: String,
        dstSessionId: String = "",
        onDone: (Result<SFTPPeerTransferResult>) -> Unit = {}
    ) {
        val targetDir = dstDir.trim().ifBlank { "/tmp" }
        var outcome: Result<SFTPPeerTransferResult>? = null
        launchTransfer(
            sessionId = srcSessionId,
            reloadOnSuccess = false,
            successMsg = {
                val res = outcome?.getOrNull()
                val count = res?.filesTransferred ?: srcPaths.size
                val suffix = formatTransferModeSuffix(res?.transferMode.orEmpty())
                "跨机传输完成 ($count)$suffix"
            },
            cancelMsg = { "已取消跨机传输" },
            failMsg = { err ->
                onDone(Result.failure(err))
                "跨机传输失败: ${err.message}"
            }
        ) {
            val req = SFTPPeerTransferRequest(
                srcSessionId = srcSessionId,
                srcPaths = srcPaths,
                dstSessionId = dstSessionId.trim(),
                dstServerId = dstServerId,
                dstDir = targetDir
            )
            val res = core.call<SFTPPeerTransferResult>("sftpTransferToServer", payloadOf(req)).getOrThrow()
            outcome = Result.success(res)
            onDone(Result.success(res))
        }
    }

    internal fun startUploadFrom(sessionId: String, remoteDir: String, uri: String) {
        var fileName = "upload.bin"
        launchTransfer(
            sessionId = sessionId,
            reloadOnSuccess = true,
            successMsg = { "上传完成: $fileName" },
            cancelMsg = { "已取消上传: $fileName" },
            failMsg = { "上传失败: ${it.message}" }
        ) {
            var dir: File? = null
            try {
                val dest = withContext(ioDispatcher) {
                    val name = sanitizeUploadDisplayName(files.queryDisplayName(uri))
                    fileName = name
                    val d = newTempDir()
                    dir = d
                    val target = File(d, name)
                    val input = files.openInput(uri) ?: throw IllegalStateException("无法打开所选文件")
                    input.use { i -> target.outputStream().use { o -> copyCancellable(i, o) } }
                    target
                }
                core.callUnit(
                    "sftpUploadFiles",
                    rpc(
                        "sessionId" to sessionId,
                        "localPaths" to listOf(dest.absolutePath),
                        "remoteDir" to remoteDir
                    )
                ).getOrThrow()
            } finally {
                withContext(NonCancellable + ioDispatcher) { dir?.deleteRecursively() }
            }
        }
    }

    internal fun startDownloadTo(sessionId: String, remotePath: String, fileName: String, isDir: Boolean, uri: String) {
        launchTransfer(
            sessionId = sessionId,
            reloadOnSuccess = false,
            successMsg = { "下载完成: $fileName" },
            cancelMsg = { "已取消下载: $fileName" },
            failMsg = { "下载失败: ${it.message}" },
            cleanup = { withContext(NonCancellable + ioDispatcher) { files.deleteDocument(uri) } }
        ) {
            var dir: File? = null
            try {
                val tmp = withContext(ioDispatcher) {
                    val d = newTempDir()
                    dir = d
                    File(d, sanitizeUploadDisplayName(fileName))
                }
                core.callUnit(
                    if (isDir) "sftpDownloadFolderArchive" else "sftpDownloadFile",
                    rpc(
                        "sessionId" to sessionId,
                        "remotePath" to remotePath,
                        "localDestPath" to tmp.absolutePath
                    )
                ).getOrThrow()
                withContext(ioDispatcher) {
                    val output = files.openOutput(uri) ?: throw IllegalStateException("无法写入目标文件")
                    output.use { o -> tmp.inputStream().use { i -> copyCancellable(i, o) } }
                }
            } finally {
                withContext(NonCancellable + ioDispatcher) { dir?.deleteRecursively() }
            }
        }
    }

    private fun launchTransfer(
        sessionId: String,
        reloadOnSuccess: Boolean,
        successMsg: () -> String,
        cancelMsg: () -> String,
        failMsg: (Throwable) -> String,
        cleanup: suspend () -> Unit = {},
        work: suspend () -> Unit
    ) {
        _state.update { it.copy(transfers = it.transfers - sessionId) }
        activeTransferIds.remove(sessionId)
        var prevJob: Job? = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val thisJob = currentCoroutineContext()[Job]
            try {
                withContext(NonCancellable) { prevJob?.cancelAndJoin() }
                ensureActive()
                activeTransferIds.remove(sessionId)
                work()
                if (reloadOnSuccess) bumpTick()
                toaster.show(successMsg())
            } catch (_: CancellationException) {
                withContext(NonCancellable) { cleanup() }
                toaster.show(cancelMsg())
            } catch (e: Throwable) {
                withContext(NonCancellable) { cleanup() }
                toaster.show(failMsg(e))
            } finally {
                if (thisJob != null && jobs.remove(sessionId, thisJob)) {
                    activeTransferIds.remove(sessionId)
                    _state.update { it.copy(transfers = it.transfers - sessionId) }
                }
            }
        }
        prevJob = jobs.put(sessionId, job)
        prevJob?.cancel()
        job.start()
    }

    private fun cancelSession(sessionId: String) {
        val hadJob = jobs.containsKey(sessionId)
        activeTransferIds.remove(sessionId)
        jobs[sessionId]?.cancel()
        pendingDownloads.remove(sessionId)
        _state.update { it.copy(transfers = it.transfers - sessionId) }
        if (hadJob && sessionId.isNotBlank()) {
            scope.launch(NonCancellable) {
                runCatchingNonCancel { core.callUnit("sftpCancelTransfer", rpc("sessionId" to sessionId)) }
            }
        }
    }

    private fun bumpTick() {
        _state.update { it.copy(mutatedTick = it.mutatedTick + 1) }
    }

    private fun newTempDir(): File {
        val d = File(files.cacheDir, "$TEMP_PREFIX${UUID.randomUUID()}")
        d.mkdirs()
        return d
    }

    private fun purgeTempFiles() {
        if (jobs.isNotEmpty()) return
        runCatchingNonCancel {
            files.cacheDir.listFiles()?.forEach { f ->
                if (f.name.startsWith(TEMP_PREFIX)) f.deleteRecursively()
            }
        }
    }

    private suspend fun copyCancellable(input: InputStream, output: OutputStream) {
        val buf = ByteArray(COPY_BUFFER)
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buf)
            if (n < 0) break
            output.write(buf, 0, n)
        }
        output.flush()
    }

    private companion object {
        const val TEMP_PREFIX = "sftp-tmp-"
        const val COPY_BUFFER = 64 * 1024
    }
}
