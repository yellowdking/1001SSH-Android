package com.ssh1001.app.features.terminal

import com.ssh1001.app.core.CompletionItem
import com.ssh1001.app.core.ComposeUpdateProgressEvent
import com.ssh1001.app.core.ComposeUpdatePrompt
import com.ssh1001.app.core.CoreBridgeClient
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.DockerUpdateSummary
import com.ssh1001.app.core.HostMetrics
import com.ssh1001.app.core.LocalSettings
import com.ssh1001.app.core.AppSettings
import com.ssh1001.app.core.RemoteProxyStatus
import com.ssh1001.app.core.ServerView
import com.ssh1001.app.core.SessionInfo
import com.ssh1001.app.core.SessionStatus
import com.ssh1001.app.core.SetipServerConfig
import com.ssh1001.app.core.SetipSyncPromptEvent
import com.ssh1001.app.core.VaultAware
import com.ssh1001.app.core.call
import com.ssh1001.app.core.callUnit
import com.ssh1001.app.core.checkDockerUpdates
import com.ssh1001.app.core.rpc
import com.ssh1001.app.core.sessionProxyGetStatus
import com.ssh1001.app.core.sessionProxySetEnabled
import com.ssh1001.app.shared.Toaster
import com.ssh1001.app.shared.runCatchingNonCancel
import com.ssh1001.app.shared.userMessage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/** One terminal tab: core [SessionInfo] plus client-side cwd and metrics. */
data class TerminalSession(
    val info: SessionInfo,
    val currentDir: String = "/",
    val metrics: HostMetrics? = null
) {
    val sessionId: String get() = info.sessionId
    val serverId: String get() = info.serverId
    val serverName: String get() = info.serverName
    val status: String get() = info.status
    val homeDir: String get() = info.homeDir.ifBlank { "/" }
    val viaSummary: String get() = info.viaSummary
    val isConnected: Boolean get() = info.status == SessionStatus.CONNECTED
    val isConnecting: Boolean get() = info.status == SessionStatus.CONNECTING
    val isPending: Boolean get() = sessionId.startsWith(TerminalStore.PENDING_PREFIX)
}

internal fun normalizeRemoteDirKey(raw: String): String {
    val trimmed = raw.trim().replace('\\', '/')
    if (trimmed.isEmpty()) return ""
    val collapsed = trimmed.replace(Regex("/+"), "/")
    return if (collapsed.length > 1) collapsed.trimEnd('/') else collapsed
}

data class TerminalUiState(
    val sessions: List<TerminalSession> = emptyList(),
    val activeSessionId: String? = null,
    val completions: List<CompletionItem> = emptyList(),
    val broadcastEnabled: Boolean = false,
    val composePromptsBySession: Map<String, ComposeUpdatePrompt> = emptyMap(),
    val dismissedComposeDirs: Set<String> = emptySet(),
    val composeProgressBySession: Map<String, ComposeUpdateProgressEvent> = emptyMap(),
    val dockerUpdatesBySession: Map<String, DockerUpdateSummary> = emptyMap(),
    val dockerUpdatingImageBySession: Map<String, String> = emptyMap(),
    val setipPromptsBySession: Map<String, SetipSyncPromptEvent> = emptyMap(),
    val setipUpdatingSessions: Set<String> = emptySet(),
    val remoteProxyBySession: Map<String, RemoteProxyStatus> = emptyMap(),
    val proxyTogglingSessions: Set<String> = emptySet()
) {
    val connectedSessionCount: Int
        get() = sessions.count { it.isConnected && !it.isPending }

    val broadcastTargetIds: List<String>
        get() {
            if (!broadcastEnabled) return emptyList()
            val targets = sessions.filter { it.isConnected && !it.isPending }.map { it.sessionId }
            return if (targets.size >= 2) targets else emptyList()
        }

    /** Active tab, falling back to the first one. */
    val activeSession: TerminalSession?
        get() = sessions.find { it.sessionId == activeSessionId } ?: sessions.firstOrNull()

    fun activeComposeProgress(sessionId: String? = activeSession?.sessionId): ComposeUpdateProgressEvent? {
        val sid = sessionId ?: return null
        val ev = composeProgressBySession[sid] ?: return null
        return if (!ev.done) ev else null
    }

    fun activeComposePrompt(sessionId: String? = activeSession?.sessionId, currentCwd: String? = null): ComposeUpdatePrompt? {
        val sid = sessionId ?: return null
        val prompt = composePromptsBySession[sid] ?: return null
        if (prompt.images.isEmpty()) return null
        val promptDir = normalizeRemoteDirKey(prompt.dir)
        val sessDir = normalizeRemoteDirKey(currentCwd ?: sessions.find { it.sessionId == sid }?.currentDir.orEmpty())
        if (promptDir.isEmpty() || sessDir.isEmpty() || promptDir != sessDir) return null
        if ("$sid|$promptDir" in dismissedComposeDirs) return null
        return prompt
    }

    fun activeSetipPrompt(sessionId: String? = activeSession?.sessionId): SetipSyncPromptEvent? {
        val sid = sessionId ?: return null
        val prompt = setipPromptsBySession[sid] ?: return null
        return if (prompt.needsListRefresh || prompt.needsScriptUpgrade) prompt else null
    }

    fun activeRemoteProxy(sessionId: String? = activeSession?.sessionId): RemoteProxyStatus? {
        val sid = sessionId ?: return null
        return remoteProxyBySession[sid]
    }

    fun activeDockerUpdate(sessionId: String? = activeSession?.sessionId): DockerUpdateSummary? {
        val sid = sessionId ?: return null
        val summary = dockerUpdatesBySession[sid] ?: return null
        return if (summary.dockerAvailable && summary.totalChecked > 0) summary else null
    }
}

/** Incremental UTF-8 decoder that keeps a trailing partial sequence for the next chunk. */
internal class Utf8StreamDecoder {
    private val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var pending = ByteArray(0)

    fun decode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val input = if (pending.isEmpty()) bytes else pending + bytes
        val inBuf = ByteBuffer.wrap(input)
        val out = CharBuffer.allocate(input.size + 1)
        decoder.decode(inBuf, out, false)
        pending = if (inBuf.hasRemaining()) input.copyOfRange(inBuf.position(), input.size) else ByteArray(0)
        out.flip()
        return out.toString()
    }
}

/** Payload shaping for scripts typed into the terminal (templates, history, fill vs execute). */
internal object TerminalScriptFormat {
    private data class HeredocSpec(val delim: String, val stripTabs: Boolean)

    private fun extractHeredocSpecs(line: String): List<HeredocSpec> {
        val specs = mutableListOf<HeredocSpec>()
        var q = '\u0000'
        var esc = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (esc) {
                esc = false
                i++
                continue
            }
            if (q != '\u0000') {
                if (q == '"' && c == '\\') esc = true
                else if (c == q) q = '\u0000'
                i++
                continue
            }
            when (c) {
                '\\' -> esc = true
                '\'', '"' -> q = c
                '#' -> if (i == 0 || line[i - 1] == ' ' || line[i - 1] == '\t' || line[i - 1] == ';') return specs
                '<' -> if (i + 1 < line.length && line[i + 1] == '<') {
                    if (i + 2 < line.length && line[i + 2] == '<') {
                        i += 3
                        continue
                    }
                    var j = i + 2
                    var stripTabs = false
                    if (j < line.length && line[j] == '-') {
                        stripTabs = true
                        j++
                    }
                    while (j < line.length && (line[j] == ' ' || line[j] == '\t')) j++
                    val d = StringBuilder()
                    var dq = '\u0000'
                    var desc = false
                    while (j < line.length) {
                        val ch = line[j]
                        if (desc) {
                            d.append(ch)
                            desc = false
                            j++
                            continue
                        }
                        if (dq != '\u0000') {
                            if (dq == '"' && ch == '\\') desc = true
                            else if (ch == dq) dq = '\u0000'
                            else d.append(ch)
                            j++
                            continue
                        }
                        if (ch == '\\') {
                            desc = true
                            j++
                            continue
                        }
                        if (ch == '\'' || ch == '"') {
                            dq = ch
                            j++
                            continue
                        }
                        if (ch in " \t;|&<>()") break
                        d.append(ch)
                        j++
                    }
                    val delim = d.toString()
                    if (delim.isNotEmpty()) specs += HeredocSpec(delim, stripTabs)
                    i = j
                    continue
                }
            }
            i++
        }
        return specs
    }

    /** Strips empty/comment lines outside heredocs while preserving heredoc bodies verbatim. */
    fun splitScriptExecLines(command: String): List<String> {
        val norm = command.replace("\r\n", "\n").replace("\r", "\n")
        val lines = mutableListOf<String>()
        val heredocs = ArrayDeque<HeredocSpec>()
        for (line in norm.split('\n')) {
            if (heredocs.isNotEmpty()) {
                lines += line
                val first = heredocs.first()
                val candidate = if (first.stripTabs) line.trimStart('\t') else line
                if (candidate == first.delim) heredocs.removeFirst()
                continue
            }
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            lines += line
            val specs = extractHeredocSpecs(line)
            if (specs.isNotEmpty()) heredocs.addAll(specs)
        }
        return lines
    }

    fun formatAutoExecImmediatePayload(script: String, bracketedPasteEnabled: Boolean): String? {
        val execLines = splitScriptExecLines(script)
        if (execLines.isEmpty()) return ""
        if (execLines.size == 1 && '\n' !in execLines[0]) return "${execLines[0]}\r"
        val trimmed = script.replace("\r\n", "\n").replace("\r", "\n").trim('\n')
        if (bracketedPasteEnabled && extractHeredocSpecs(trimmed).isEmpty()) {
            val safe = PasteGuard.sanitizePasteText(trimmed).replace("\n", "\r")
            return if (safe.isBlank()) "" else "\u001B[200~$safe\u001B[201~\r"
        }
        return null
    }

    fun formatSafeFillPayload(script: String, bracketedPasteEnabled: Boolean): String {
        val normalized = script.replace("\r\n", "\n").replace("\r", "\n").trimEnd('\n')
        if (normalized.isEmpty()) return ""
        if ('\n' !in normalized) return normalized
        if (bracketedPasteEnabled) {
            val safe = PasteGuard.sanitizePasteText(normalized).replace("\n", "\r")
            return if (safe.isEmpty()) "" else "\u001B[200~$safe\u001B[201~"
        }
        val parts = normalized.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return ""
        val sb = StringBuilder(normalized.length)
        for (i in parts.indices) {
            val part = parts[i]
            if (i > 0) {
                val prev = parts[i - 1]
                val needsSemi = !(prev.endsWith(";") || prev.endsWith("&&") || prev.endsWith("||") ||
                    prev.endsWith("|") || prev.endsWith("{") || prev.endsWith("(") ||
                    prev.endsWith("then") || prev.endsWith("do") || prev.endsWith("else") ||
                    prev.endsWith("\\"))
                sb.append(if (needsSemi) "; " else " ")
            }
            sb.append(part)
        }
        return sb.toString()
    }
}

/**
 * Terminal slice store: owns per-session [TerminalSessionController]s, feeds them from core
 * `terminal:data` events and talks to the Go core for connect/disconnect/resize/metrics/autocomplete.
 */
class TerminalStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster,
    private val appSettings: StateFlow<AppSettings>,
    private val localSettings: StateFlow<LocalSettings>,
    private val keepAlive: (activeCount: Int) -> Unit = {},
    writeExecutor: Executor? = null
) : VaultAware {

    private val _state = MutableStateFlow(TerminalUiState())
    val state: StateFlow<TerminalUiState> = _state.asStateFlow()

    private val _activeSessionCount = MutableStateFlow(0)
    /** Number of connected/connecting sessions. */
    val activeSessionCount: StateFlow<Int> = _activeSessionCount.asStateFlow()

    private val _sessionIds = MutableStateFlow<List<String>>(emptyList())
    /** Ids of live (connected/connecting) sessions, e.g. for SFTP. */
    val sessionIds: StateFlow<List<String>> = _sessionIds.asStateFlow()

    private val controllers = ConcurrentHashMap<String, TerminalSessionController>()
    private val decoders = ConcurrentHashMap<String, Utf8StreamDecoder>()
    private val earlyRawBytes = ConcurrentHashMap<String, ByteArrayOutputStream>()
    private val closedIdsLock = Any()
    private val closedIdsOrder = ArrayDeque<String>()
    private val closedIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val reconnecting: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val idAlias = ConcurrentHashMap<String, String>()
    private val resizeJobs = ConcurrentHashMap<String, Job>()
    private val scriptJobs = ConcurrentHashMap<String, Job>()
    private val dockerDismissJobs = ConcurrentHashMap<String, Job>()
    private val lastDockerPullDoneMessageBySession = ConcurrentHashMap<String, String>()
    private val lastDockerPullWarningBySession = ConcurrentHashMap<String, String>()
    private val terminalCompletedNoWarnSessions: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val tmuxAutoAttachByServer = ConcurrentHashMap<String, Boolean>()
    private val lastCompletionQueryBySession = ConcurrentHashMap<String, String>()
    private val completionReqSeq = AtomicLong(0L)
    private val lastWriteErrorToastMs = AtomicLong(0L)
    private val broadcastMutex = Mutex()

    private fun recordClosedId(sessionId: String) {
        if (sessionId.isBlank()) return
        synchronized(closedIdsLock) {
            if (closedIds.add(sessionId)) {
                closedIdsOrder.addLast(sessionId)
                while (closedIdsOrder.size > 256) {
                    val oldest = closedIdsOrder.removeFirst()
                    closedIds.remove(oldest)
                }
            }
        }
    }

    private fun notifyWriteFailure(message: String) {
        val now = System.currentTimeMillis()
        val prev = lastWriteErrorToastMs.get()
        if (now - prev >= 2500L && lastWriteErrorToastMs.compareAndSet(prev, now)) {
            toaster.show(message)
        }
    }

    @Volatile
    private var completionJob: Job? = null
    private var lastKeepAliveCount = 0

    private val writer: Executor = writeExecutor ?: Executors.newSingleThreadExecutor { r ->
        Thread(r, "TerminalCoreWriter").apply { isDaemon = true }
    }

    init {
        scope.launch {
            core.events.collect { event ->
                runCatching { handleEvent(event) }
            }
        }
    }

    fun sessionIdsFlow(): StateFlow<List<String>> = sessionIds

    /** Shows a transient message through the app toaster. */
    fun toast(message: String) = toaster.show(message)

    fun controller(sessionId: String): TerminalSessionController? = controllers[sessionId]

    fun session(sessionId: String): TerminalSession? = _state.value.sessions.find { it.sessionId == sessionId }

    // ---- Events ----

    private fun handleEvent(event: CoreEvent) {
        when (event) {
            is CoreEvent.TerminalData -> onTerminalData(event.sessionId, event.bytes)
            is CoreEvent.SessionStatus -> onSessionStatus(event.session)
            is CoreEvent.SessionCwd -> updateCwd(event.sessionId, event.path)
            is CoreEvent.AutocompleteDirReady -> onAutocompleteDirReady(event.sessionId)
            is CoreEvent.SetipSyncPrompt -> onSetipSyncPrompt(event.prompt)
            is CoreEvent.ComposeUpdateAvailable -> onComposeUpdateAvailable(event.prompt)
            is CoreEvent.ComposeUpdateCleared -> onComposeUpdateCleared(event.sessionId, event.dir)
            is CoreEvent.ComposeUpdateProgress -> onComposeUpdateProgress(event.progress)
            is CoreEvent.DockerUpdateAvailable -> onDockerUpdateAvailable(event.summary)
            is CoreEvent.ProxySessionStatus -> onProxySessionStatus(event.status)
            is CoreEvent.HistoryUpdated -> Unit
            CoreEvent.VaultLocked -> onVaultLocked()
            else -> Unit
        }
    }

    private fun onTerminalData(sessionId: String, bytes: ByteArray) {
        if (sessionId in closedIds) return
        // Buffer raw early bytes while a reconnect is in flight and this session is not yet registered
        // so ANSI colors, cursor sequences, and partial UTF-8 bytes survive controller migration intact.
        if (reconnecting.isNotEmpty() && session(sessionId) == null && controllers[sessionId] == null) {
            val buf = earlyRawBytes.getOrPut(sessionId) { ByteArrayOutputStream() }
            synchronized(buf) {
                val remaining = 131_072 - buf.size()
                if (remaining > 0) {
                    buf.write(bytes, 0, minOf(bytes.size, remaining))
                }
            }
            return
        }
        val ctrl = ensureController(sessionId)
        val text = decoders.getOrPut(sessionId) { Utf8StreamDecoder() }.decode(bytes)
        if (text.isNotEmpty()) ctrl.onRemoteOutput(text)
    }

    private fun flushEarlyRawBytes(sessionId: String, ctrl: TerminalSessionController) {
        val buf = earlyRawBytes.remove(sessionId) ?: return
        val raw = synchronized(buf) { buf.toByteArray() }
        if (raw.isEmpty()) return
        val text = decoders.getOrPut(sessionId) { Utf8StreamDecoder() }.decode(raw)
        if (text.isNotEmpty()) ctrl.onRemoteOutput(text)
    }

    private fun onSessionStatus(info: SessionInfo) {
        val sid = info.sessionId
        if (sid.isEmpty() || sid in closedIds || sid in reconnecting) return
        val ctrl = ensureController(sid)
        if (tmuxAutoAttachByServer[info.serverId] == true) {
            ctrl.setTmuxAutoAttach(true)
        }
        mutate { st ->
            val existing = st.sessions.find { it.sessionId == sid }
            if (existing != null) {
                val dir = if (existing.currentDir.isBlank() || existing.currentDir == "/") {
                    info.homeDir.ifBlank { existing.currentDir }
                } else {
                    existing.currentDir
                }
                val updated = existing.copy(
                    info = info,
                    currentDir = dir.ifBlank { "/" },
                    metrics = if (info.status == SessionStatus.CONNECTED) existing.metrics else null
                )
                st.copy(sessions = st.sessions.map { if (it.sessionId == sid) updated else it })
            } else {
                val added = TerminalSession(info = info, currentDir = info.homeDir.ifBlank { "/" })
                st.copy(
                    sessions = st.sessions + added,
                    activeSessionId = st.activeSessionId ?: sid
                )
            }
        }
    }

    // ---- Controllers ----

    private fun resolveId(sessionId: String): String = idAlias[sessionId] ?: sessionId

    private fun ensureController(
        sessionId: String,
        cols: Int = 80,
        rows: Int = 24,
        tmuxAutoAttach: Boolean = false
    ): TerminalSessionController =
        controllers.getOrPut(sessionId) { makeController(sessionId, cols, rows, tmuxAutoAttach) }.also {
            if (tmuxAutoAttach) it.setTmuxAutoAttach(true)
        }

    private fun makeController(sessionId: String, cols: Int, rows: Int, tmuxAutoAttach: Boolean = false) = TerminalSessionController(
        sessionId = sessionId,
        initialCols = cols,
        initialRows = rows,
        initialTmuxAutoAttach = tmuxAutoAttach,
        keywordHighlightEnabled = { appSettings.value.keywordHighlightEnabled },
        onCwdDetected = { path -> onCwdDetected(resolveId(sessionId), path) },
        onSendInput = { text -> sendInput(resolveId(sessionId), text) },
        onSendReply = { reply -> enqueueWrite(resolveId(sessionId), reply.toByteArray(Charsets.UTF_8)) }
    )

    private fun onCwdDetected(sessionId: String, path: String) {
        if (path.isBlank()) return
        updateCwd(sessionId, path)
        scope.launch {
            runCatchingNonCancel {
                core.callUnit("setSessionCWD", rpc("sessionId" to sessionId, "remotePath" to path))
            }
        }
    }

    private fun updateCwd(sessionId: String, path: String) {
        if (path.isBlank()) return
        val cur = session(sessionId) ?: return
        if (cur.currentDir == path) return
        val nextNorm = normalizeRemoteDirKey(path)
        mutate { st ->
            val existingPrompt = st.composePromptsBySession[sessionId]
            val nextPrompts = if (existingPrompt != null && normalizeRemoteDirKey(existingPrompt.dir) != nextNorm) {
                st.composePromptsBySession - sessionId
            } else {
                st.composePromptsBySession
            }
            st.copy(
                sessions = st.sessions.map { if (it.sessionId == sessionId) it.copy(currentDir = path) else it },
                composePromptsBySession = nextPrompts
            )
        }
    }

    private fun onSetipSyncPrompt(prompt: SetipSyncPromptEvent) {
        val sid = prompt.sessionId
        if (sid.isBlank() || sid in closedIds) return
        if (!prompt.needsListRefresh && !prompt.needsScriptUpgrade) {
            mutate { it.copy(setipPromptsBySession = it.setipPromptsBySession - sid) }
            return
        }
        mutate { it.copy(setipPromptsBySession = it.setipPromptsBySession + (sid to prompt)) }
    }

    private fun onProxySessionStatus(status: RemoteProxyStatus) {
        val sid = status.sessionId
        if (sid.isBlank() || sid in closedIds) return
        mutate { st ->
            st.copy(remoteProxyBySession = st.remoteProxyBySession + (sid to status))
        }
    }

    fun refreshSessionProxyStatus(sessionId: String) {
        if (sessionId.isBlank() || sessionId.startsWith(PENDING_PREFIX) || sessionId in closedIds) return
        val s = session(sessionId) ?: return
        if (!s.isConnected) return
        scope.launch {
            val res = runCatchingNonCancel {
                core.sessionProxyGetStatus(sessionId).getOrThrow()
            }
            res.onSuccess { status ->
                if (sessionId !in closedIds && session(sessionId) != null) {
                    val normalized = if (status.sessionId.isBlank()) status.copy(sessionId = sessionId) else status
                    mutate { st ->
                        st.copy(remoteProxyBySession = st.remoteProxyBySession + (sessionId to normalized))
                    }
                }
            }
        }
    }

    fun setSessionProxyEnabled(sessionId: String, enabled: Boolean, injectEnv: Boolean = true) {
        if (sessionId.isBlank() || sessionId.startsWith(PENDING_PREFIX)) return
        val s = session(sessionId)
        if (s == null || !s.isConnected) {
            toaster.show("会话尚未连接")
            return
        }
        if (sessionId in _state.value.proxyTogglingSessions) return
        mutate { it.copy(proxyTogglingSessions = it.proxyTogglingSessions + sessionId) }
        scope.launch {
            val res = runCatchingNonCancel {
                core.sessionProxySetEnabled(sessionId, enabled, injectEnv).getOrThrow()
            }
            mutate { st ->
                val nextMap = res.getOrNull()?.let { updated ->
                    val normalized = if (updated.sessionId.isBlank()) updated.copy(sessionId = sessionId) else updated
                    st.remoteProxyBySession + (sessionId to normalized)
                } ?: st.remoteProxyBySession
                st.copy(
                    proxyTogglingSessions = st.proxyTogglingSessions - sessionId,
                    remoteProxyBySession = nextMap
                )
            }
            res.onFailure { err ->
                toaster.show(err.userMessage("代理切换失败"))
            }
        }
    }

    fun toggleSessionProxy(sessionId: String, injectEnv: Boolean = true) {
        val current = _state.value.remoteProxyBySession[sessionId]?.enabled == true
        setSessionProxyEnabled(sessionId, !current, injectEnv)
    }

    private fun onComposeUpdateAvailable(prompt: ComposeUpdatePrompt) {
        val sid = prompt.sessionId
        if (sid.isBlank() || sid in closedIds || prompt.images.isEmpty()) return
        val cleanDir = normalizeRemoteDirKey(prompt.dir)
        if (cleanDir.isEmpty()) return
        mutate { st ->
            val curDir = st.sessions.find { it.sessionId == sid }?.currentDir.orEmpty()
            if (curDir.isNotBlank() && curDir != "/" && normalizeRemoteDirKey(curDir) != cleanDir) {
                st
            } else {
                st.copy(
                    composePromptsBySession = st.composePromptsBySession + (sid to prompt.copy(dir = cleanDir))
                )
            }
        }
    }

    private fun onComposeUpdateCleared(sessionId: String, dir: String) {
        if (sessionId.isBlank()) return
        val cleanDir = normalizeRemoteDirKey(dir)
        mutate { st ->
            val curPrompt = st.composePromptsBySession[sessionId]
            val shouldClear = curPrompt != null && (cleanDir.isEmpty() || normalizeRemoteDirKey(curPrompt.dir) == cleanDir)
            if (!shouldClear) st
            else st.copy(composePromptsBySession = st.composePromptsBySession - sessionId)
        }
    }

    private fun onComposeUpdateProgress(progress: ComposeUpdateProgressEvent) {
        val sid = progress.sessionId
        if (sid.isBlank() || sid in closedIds) return
        if (progress.done) {
            if (progress.error.isNotBlank()) {
                toaster.show(progress.message.ifBlank { progress.error })
            } else {
                if ((progress.dir.isBlank() || sid in _state.value.dockerUpdatingImageBySession) && progress.message.isNotBlank()) {
                    lastDockerPullDoneMessageBySession[sid] = progress.message
                }
                if (progress.warning.isNotBlank()) {
                    if (sid in _state.value.dockerUpdatingImageBySession || sid in _state.value.composeProgressBySession) {
                        lastDockerPullWarningBySession[sid] = progress.warning
                    } else if (terminalCompletedNoWarnSessions.remove(sid)) {
                        toaster.show(progress.warning)
                    }
                }
            }
            mutate { st ->
                val nextPrompts = if (progress.error.isBlank()) {
                    st.composePromptsBySession - sid
                } else {
                    st.composePromptsBySession
                }
                st.copy(
                    composeProgressBySession = st.composeProgressBySession - sid,
                    composePromptsBySession = nextPrompts
                )
            }
        } else {
            mutate { st ->
                st.copy(composeProgressBySession = st.composeProgressBySession + (sid to progress))
            }
        }
    }

    private fun onDockerUpdateAvailable(summary: DockerUpdateSummary) {
        val sid = summary.sessionId
        if (sid.isBlank() || sid in closedIds || !summary.dockerAvailable || summary.totalChecked <= 0) return
        dockerDismissJobs.remove(sid)?.cancel()
        mutate { st ->
            st.copy(dockerUpdatesBySession = st.dockerUpdatesBySession + (sid to summary))
        }
        val outdated = summary.items.any { it.hasUpdate || it.localTagNewer }
        if (summary.updatableCount == 0 && !outdated) {
            dockerDismissJobs[sid] = scope.launch {
                delay(6000L)
                mutate { st ->
                    st.copy(dockerUpdatesBySession = st.dockerUpdatesBySession - sid)
                }
            }
        }
    }

    fun dismissDockerUpdate(sessionId: String) {
        if (sessionId.isBlank()) return
        dockerDismissJobs.remove(sessionId)?.cancel()
        mutate { st ->
            st.copy(dockerUpdatesBySession = st.dockerUpdatesBySession - sessionId)
        }
    }

    fun updateDockerImage(sessionId: String, image: String, mode: String = "proxy", composeDir: String = "") {
        val cleanImg = image.trim()
        val cleanDir = composeDir.trim()
        if (sessionId.isBlank() || (cleanImg.isEmpty() && cleanDir.isEmpty())) return
        if (sessionId in _state.value.dockerUpdatingImageBySession) return
        val busyToken = if (cleanDir.isNotEmpty()) "compose:$cleanDir" else cleanImg
        lastDockerPullDoneMessageBySession.remove(sessionId)
        lastDockerPullWarningBySession.remove(sessionId)
        terminalCompletedNoWarnSessions.remove(sessionId)
        mutate { st ->
            st.copy(dockerUpdatingImageBySession = st.dockerUpdatingImageBySession + (sessionId to busyToken))
        }
        scope.launch {
            val pullRes = runCatchingNonCancel {
                if (cleanDir.isNotEmpty()) {
                    core.callUnit(
                        "composeRunUpdate",
                        rpc(
                            "sessionId" to sessionId,
                            "dir" to cleanDir,
                            "mode" to (if (mode == "direct") "direct" else "proxy"),
                            "images" to emptyList<String>()
                        )
                    ).getOrThrow()
                } else {
                    val rpcMethod = if (mode == "direct") "dockerDirectPullImage" else "dockerProxyPullImage"
                    core.callUnit(
                        rpcMethod,
                        rpc("sessionId" to sessionId, "image" to cleanImg)
                    ).getOrThrow()
                }
            }
            if (pullRes.isFailure) {
                lastDockerPullDoneMessageBySession.remove(sessionId)
                lastDockerPullWarningBySession.remove(sessionId)
                mutate { st ->
                    st.copy(dockerUpdatingImageBySession = st.dockerUpdatingImageBySession - sessionId)
                }
                pullRes.exceptionOrNull()?.let { toaster.show(it.userMessage("更新失败")) }
                return@launch
            }
            val warn = lastDockerPullWarningBySession.remove(sessionId).orEmpty()
            val msg = lastDockerPullDoneMessageBySession.remove(sessionId).orEmpty()
                .ifBlank { if (cleanDir.isNotEmpty()) "更新完成" else "镜像已更新" }
            val nextRes = runCatchingNonCancel { core.checkDockerUpdates(sessionId).getOrThrow() }
            mutate { st ->
                st.copy(dockerUpdatingImageBySession = st.dockerUpdatingImageBySession - sessionId)
            }
            if (warn.isBlank()) {
                terminalCompletedNoWarnSessions.add(sessionId)
            }
            toaster.show(warn.ifBlank { msg })
            nextRes.onSuccess { summary ->
                if (summary.dockerAvailable && summary.totalChecked > 0) {
                    onDockerUpdateAvailable(summary.copy(sessionId = sidOrFallback(summary.sessionId, sessionId)))
                }
            }
        }
    }

    private fun sidOrFallback(candidate: String, fallback: String): String = candidate.ifBlank { fallback }

    fun dismissComposePrompt(sessionId: String, dir: String = "") {
        if (sessionId.isBlank()) return
        mutate { st ->
            val targetDir = normalizeRemoteDirKey(dir.ifBlank { st.composePromptsBySession[sessionId]?.dir.orEmpty() })
            val nextDismissed = if (targetDir.isNotEmpty()) {
                st.dismissedComposeDirs + "$sessionId|$targetDir"
            } else {
                st.dismissedComposeDirs
            }
            st.copy(
                dismissedComposeDirs = nextDismissed,
                composePromptsBySession = st.composePromptsBySession - sessionId
            )
        }
    }

    fun runComposeUpdate(sessionId: String, mode: String) {
        if (sessionId.isBlank()) return
        val snap = _state.value
        val prompt = snap.composePromptsBySession[sessionId]
        val dir = prompt?.dir?.ifBlank { session(sessionId)?.currentDir.orEmpty() }
            ?: session(sessionId)?.currentDir.orEmpty()
        val images = prompt?.images?.map { it.image }?.filter { it.isNotBlank() }.orEmpty()
        val initialMsg = if (mode == "proxy") "代理更新..." else "直接更新..."
        mutate { st ->
            st.copy(
                composeProgressBySession = st.composeProgressBySession + (
                    sessionId to ComposeUpdateProgressEvent(
                        sessionId = sessionId,
                        dir = dir,
                        mode = mode,
                        stage = "start",
                        percent = 0,
                        message = initialMsg,
                        done = false
                    )
                    )
            )
        }
        lastDockerPullWarningBySession.remove(sessionId)
        terminalCompletedNoWarnSessions.remove(sessionId)
        scope.launch {
            val res = runCatchingNonCancel {
                core.callUnit(
                    "composeRunUpdate",
                    rpc(
                        "sessionId" to sessionId,
                        "dir" to dir,
                        "mode" to mode,
                        "images" to images
                    )
                ).getOrThrow()
            }
            res.onSuccess {
                val warn = lastDockerPullWarningBySession.remove(sessionId).orEmpty()
                val cleanDir = normalizeRemoteDirKey(dir)
                mutate { st ->
                    st.copy(
                        composeProgressBySession = st.composeProgressBySession - sessionId,
                        composePromptsBySession = st.composePromptsBySession - sessionId,
                        dismissedComposeDirs = st.dismissedComposeDirs - "$sessionId|$cleanDir"
                    )
                }
                if (warn.isBlank()) {
                    terminalCompletedNoWarnSessions.add(sessionId)
                }
                toaster.show(warn.ifBlank { "更新完成" })
            }.onFailure { err ->
                lastDockerPullWarningBySession.remove(sessionId)
                mutate { st ->
                    st.copy(composeProgressBySession = st.composeProgressBySession - sessionId)
                }
                toaster.show(err.userMessage("更新失败"))
            }
        }
    }

    fun dismissSetipPrompt(sessionId: String) {
        if (sessionId.isBlank()) return
        mutate { it.copy(setipPromptsBySession = it.setipPromptsBySession - sessionId) }
    }

    fun pushSetipListsFromPrompt(sessionId: String) {
        if (sessionId.isBlank()) return
        val prompt = _state.value.setipPromptsBySession[sessionId]
        val serverId = prompt?.serverId?.ifBlank { session(sessionId)?.serverId.orEmpty() }
            ?: session(sessionId)?.serverId.orEmpty()
        mutate { it.copy(setipUpdatingSessions = it.setipUpdatingSessions + sessionId) }
        scope.launch {
            val res = runCatchingNonCancel {
                core.call<SetipServerConfig>(
                    "setipPushLists",
                    rpc("sessionId" to sessionId, "serverId" to serverId)
                ).getOrThrow()
            }
            mutate { st ->
                st.copy(
                    setipUpdatingSessions = st.setipUpdatingSessions - sessionId,
                    setipPromptsBySession = if (res.isSuccess) st.setipPromptsBySession - sessionId else st.setipPromptsBySession
                )
            }
            res.onSuccess {
                toaster.show(if (prompt?.needsScriptUpgrade == true) "已更新并推送" else "列表已推送")
            }.onFailure { err ->
                toaster.show(err.userMessage("推送失败"))
            }
        }
    }

    // ---- Input ----

    fun setBroadcastEnabled(enabled: Boolean) {
        val canBroadcast = _state.value.sessions.size >= 2
        val target = enabled && canBroadcast
        if (_state.value.broadcastEnabled == target) return
        mutate { it.copy(broadcastEnabled = target) }
    }

    fun toggleBroadcast() {
        setBroadcastEnabled(!_state.value.broadcastEnabled)
    }

    /** Tracks the line locally and writes UTF-8 bytes to the PTY in order (or broadcasts when enabled). */
    fun sendInput(sessionId: String, text: String) {
        if (text.isEmpty()) return
        val snap = _state.value
        if (snap.broadcastEnabled) {
            val targets = snap.sessions
                .filter { it.isConnected && !it.isPending }
                .map { it.sessionId }
            if (targets.size >= 2 && sessionId in targets) {
                targets.forEach { id -> controllers[id]?.onLocalInput(text) }
                enqueueBroadcast(targets, text)
                return
            }
        }
        controllers[sessionId]?.onLocalInput(text)
        enqueueWrite(sessionId, text.toByteArray(Charsets.UTF_8))
    }

    private fun enqueueBroadcast(sessionIds: List<String>, data: String) {
        scope.launch {
            broadcastMutex.withLock {
                // Drain prior single-session writes on writer to preserve input ordering across mode switches.
                val barrier = CompletableDeferred<Unit>()
                writer.execute { barrier.complete(Unit) }
                barrier.await()
                val res = runCatchingNonCancel {
                    core.call<Int>(
                        "broadcastTerminalInput",
                        rpc("sessionIds" to sessionIds, "data" to data)
                    ).getOrThrow()
                }
                res.onSuccess { written ->
                    if (written < sessionIds.size) {
                        notifyWriteFailure("部分终端写入失败 (${sessionIds.size - written}/${sessionIds.size})")
                    }
                }.onFailure {
                    notifyWriteFailure("广播写入失败")
                }
            }
        }
    }

    private fun enqueueWrite(sessionId: String, data: ByteArray) {
        writer.execute {
            val ok = runCatching { core.writeInput(sessionId, data) }.getOrDefault(false)
            if (!ok && sessionId !in closedIds) {
                notifyWriteFailure("终端写入失败")
            }
        }
    }

    /** Runs or fills [script] in [sessionId] (or active session), respecting active Broadcast targets. */
    fun runScript(sessionId: String, script: String, autoExecute: Boolean = true): Boolean {
        val snap = _state.value
        val targetId = sessionId.ifBlank { snap.activeSession?.sessionId.orEmpty() }
        val targetSession = snap.sessions.find { it.sessionId == targetId }
        if (targetId.isBlank() || targetSession == null || !targetSession.isConnected || targetSession.isPending) {
            toaster.show("请先连接 SSH 终端")
            return false
        }
        val ctrl = controllers[targetId] ?: ensureController(targetId)
        val normalized = script.replace("\r\n", "\n").replace("\r", "\n")
        val bcastTargets = snap.broadcastTargetIds
        val isBroadcast = bcastTargets.size >= 2 && targetId in bcastTargets
        val bracketed = if (isBroadcast) {
            bcastTargets.all { controllers[it]?.isBracketedPasteEnabled() == true }
        } else {
            ctrl.isBracketedPasteEnabled()
        }
        if (!autoExecute) {
            val fill = TerminalScriptFormat.formatSafeFillPayload(normalized, bracketed)
            if (fill.isEmpty()) return false
            sendInput(targetId, fill)
            return true
        }
        val immediate = TerminalScriptFormat.formatAutoExecImmediatePayload(normalized, bracketed)
        if (immediate != null) {
            if (immediate.isNotEmpty()) sendInput(targetId, immediate)
            return immediate.isNotEmpty()
        }
        val lines = TerminalScriptFormat.splitScriptExecLines(normalized)
        if (lines.isEmpty()) return false
        scriptJobs.remove(targetId)?.cancel()
        scriptJobs[targetId] = scope.launch {
            for ((idx, line) in lines.withIndex()) {
                if (!isActive) break
                if (idx > 0) delay(35L)
                if (!isActive) break
                sendInput(targetId, "$line\r")
            }
        }
        return true
    }

    /** Executes [shortcutId] via Go core's `runShortcut` RPC (heredoc-safe 35ms pacing), respecting active Broadcast targets. */
    fun runShortcut(sessionId: String, shortcutId: String, execute: Boolean, onSuccess: () -> Unit = {}): Boolean {
        val snap = _state.value
        val primaryId = sessionId.ifBlank { snap.activeSession?.sessionId.orEmpty() }
        val primarySession = snap.sessions.find { it.sessionId == primaryId }
        if (primaryId.isBlank() || primarySession == null || !primarySession.isConnected || primarySession.isPending) {
            toaster.show("请先连接 SSH 终端")
            return false
        }
        val bcastTargets = snap.broadcastTargetIds
        val targets = if (bcastTargets.size >= 2 && primaryId in bcastTargets) bcastTargets else listOf(primaryId)
        scope.launch {
            var anyOk = false
            var firstErr: Throwable? = null
            for (sid in targets) {
                val payload = rpc("sessionId" to sid, "shortcutId" to shortcutId, "execute" to execute)
                runCatchingNonCancel { core.callUnit("runShortcut", payload).getOrThrow() }
                    .onSuccess { anyOk = true }
                    .onFailure { if (firstErr == null) firstErr = it }
            }
            if (anyOk) {
                onSuccess()
            } else if (firstErr != null) {
                toaster.show(firstErr!!.userMessage("执行失败"))
            }
        }
        return true
    }

    fun resizeSession(sessionId: String, cols: Int, rows: Int) {
        val c = cols.coerceIn(10, 400)
        val r = rows.coerceIn(5, 200)
        controllers[sessionId]?.resize(c, r)
        if (sessionId.startsWith(PENDING_PREFIX)) return
        resizeJobs.remove(sessionId)?.cancel()
        resizeJobs[sessionId] = scope.launch {
            delay(35L)
            resizeJobs.remove(sessionId)
            runCatchingNonCancel {
                core.callUnit("resizeTerminal", rpc("sessionId" to sessionId, "cols" to c, "rows" to r))
            }
        }
    }

    // ---- Autocomplete & metrics ----

    fun requestCompletions(sessionId: String, input: String, immediate: Boolean = false) {
        completionJob?.cancel()
        val seq = completionReqSeq.incrementAndGet()
        if (!appSettings.value.autocompleteEnabled || input.isBlank()) {
            lastCompletionQueryBySession.remove(sessionId)
            if (_state.value.completions.isNotEmpty()) mutate { it.copy(completions = emptyList()) }
            return
        }
        val activeSid = _state.value.activeSession?.sessionId
        if (activeSid != null && activeSid != sessionId) {
            return
        }
        lastCompletionQueryBySession[sessionId] = input
        val serverId = session(sessionId)?.serverId.orEmpty()
        val delayMs = if (immediate || input.codePointCount(0, input.length) <= 1 || input.endsWith("/") || input.endsWith(" ")) {
            0L
        } else {
            35L
        }
        completionJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            val items = runCatchingNonCancel {
                core.call<List<CompletionItem>>(
                    "suggestCommands",
                    rpc("input" to input, "serverId" to serverId, "sessionId" to sessionId)
                ).getOrThrow()
            }.getOrNull().orEmpty()
            if (!isActive || seq != completionReqSeq.get()) return@launch
            mutate {
                if (seq == completionReqSeq.get() && (it.activeSessionId == sessionId || it.activeSession?.sessionId == sessionId)) {
                    it.copy(completions = items.take(MAX_COMPLETION_ITEMS))
                } else {
                    it
                }
            }
        }
    }

    private fun onAutocompleteDirReady(sessionId: String) {
        val activeSid = _state.value.activeSession?.sessionId ?: return
        if (activeSid != sessionId) return
        val ctrl = controllers[sessionId] ?: return
        if (ctrl.isTuiSuppressed() || ctrl.awaitingSecret.value) return
        val query = lastCompletionQueryBySession[sessionId]?.takeIf { it.isNotBlank() }
            ?: ctrl.committedLine.takeIf { it.isNotBlank() }
            ?: return
        requestCompletions(sessionId, query, immediate = true)
    }

    fun applyCompletion(sessionId: String, item: CompletionItem) {
        val snap = _state.value
        val targets = snap.broadcastTargetIds
        if (targets.size >= 2 && sessionId in targets) {
            targets.forEach { tid ->
                val peerCtrl = controllers[tid] ?: ensureController(tid)
                val edit = TerminalInputLine.computeCompletionInsert(peerCtrl.committedLine, item.insertText)
                val delta = "\u007F".repeat(edit.backspaces) + edit.insertText
                if (delta.isNotEmpty()) {
                    peerCtrl.onLocalInput(delta)
                    enqueueWrite(tid, delta.toByteArray(Charsets.UTF_8))
                }
            }
            return
        }
        val ctrl = controllers[sessionId] ?: ensureController(sessionId)
        val edit = TerminalInputLine.computeCompletionInsert(ctrl.committedLine, item.insertText)
        val delta = "\u007F".repeat(edit.backspaces) + edit.insertText
        if (delta.isNotEmpty()) {
            ctrl.onLocalInput(delta)
            enqueueWrite(sessionId, delta.toByteArray(Charsets.UTF_8))
        }
    }

    fun clearCompletions(sessionId: String? = null) {
        completionJob?.cancel()
        completionReqSeq.incrementAndGet()
        if (sessionId != null) {
            lastCompletionQueryBySession.remove(sessionId)
        } else {
            _state.value.activeSession?.sessionId?.let { lastCompletionQueryBySession.remove(it) }
        }
        if (_state.value.completions.isNotEmpty()) mutate { it.copy(completions = emptyList()) }
    }

    /** One metrics sample; the screen calls this periodically while visible. */
    suspend fun refreshMetrics(sessionId: String) {
        if (!appSettings.value.monitorBarEnabled) return
        val s = session(sessionId) ?: return
        if (!s.isConnected) return
        val metrics = runCatchingNonCancel {
            core.call<HostMetrics>("getSessionMetrics", rpc("sessionId" to sessionId)).getOrThrow()
        }.getOrNull() ?: return
        if (session(sessionId) != null) updateSession(sessionId) { it.copy(metrics = metrics) }
    }

    // ---- Lifecycle ----

    fun setActiveSessionId(sessionId: String?) {
        if (sessionId != null && session(sessionId) == null) return
        if (_state.value.activeSessionId == sessionId) return
        completionJob?.cancel()
        completionReqSeq.incrementAndGet()
        mutate { it.copy(activeSessionId = sessionId, completions = emptyList()) }
        if (sessionId != null) {
            refreshSessionProxyStatus(sessionId)
        }
    }

    fun openSessionAsync(server: ServerView, cols: Int = 80, rows: Int = 24) {
        scope.launch { openSession(server, cols, rows) }
    }

    /** Connects [server]; returns the new session id or null on failure. */
    suspend fun openSession(server: ServerView, cols: Int = 80, rows: Int = 24): String? {
        val c = cols.coerceAtLeast(10)
        val r = rows.coerceAtLeast(5)
        if (server.id.isNotBlank()) {
            tmuxAutoAttachByServer[server.id] = server.tmuxAutoAttach
        }
        val placeholderId = PENDING_PREFIX + UUID.randomUUID().toString()
        val startDir = server.defaultRemotePath.ifBlank { "/" }
        val placeholder = TerminalSession(
            info = SessionInfo(
                sessionId = placeholderId,
                serverId = server.id,
                serverName = server.name,
                host = server.host,
                port = server.port,
                username = server.username,
                status = SessionStatus.CONNECTING,
                homeDir = startDir
            ),
            currentDir = startDir
        )
        mutate { it.copy(sessions = it.sessions + placeholder, activeSessionId = placeholderId, completions = emptyList()) }

        val result = runCatchingNonCancel {
            core.call<SessionInfo>(
                "connectServer",
                rpc("serverId" to server.id, "cols" to c, "rows" to r)
            ).getOrThrow()
        }
        val info = result.getOrNull()
        if (info == null) {
            mutate { st ->
                val rest = st.sessions.filterNot { it.sessionId == placeholderId }
                st.copy(
                    sessions = rest,
                    activeSessionId = if (st.activeSessionId == placeholderId) rest.lastOrNull()?.sessionId else st.activeSessionId
                )
            }
            val err = result.exceptionOrNull()
            if (err != null) toaster.show(err.userMessage("连接失败"))
            return null
        }
        if (session(placeholderId) == null) {
            // Closed while connecting, or vault locked: release the new session.
            closedIds.add(info.sessionId)
            runCatchingNonCancel { core.callUnit("disconnectSession", rpc("sessionId" to info.sessionId)) }
            return null
        }
        val sid = info.sessionId
        closedIds.remove(sid)
        val ctrl = ensureController(sid, c, r, server.tmuxAutoAttach)
        if (ctrl.screenSize() != (r to c)) ctrl.resize(c, r)
        val initialDir = (server.defaultRemotePath.ifBlank { info.homeDir }).ifBlank { "/" }
        mutate { st ->
            val old = st.sessions.find { it.sessionId == sid }
            val mergedInfo = if (old != null && (old.info.status != SessionStatus.CONNECTING || old.info.sftpReady)) {
                info.copy(
                    status = old.info.status,
                    sftpReady = old.info.sftpReady || info.sftpReady,
                    error = old.info.error.ifBlank { info.error },
                    homeDir = info.homeDir.ifBlank { old.info.homeDir }
                )
            } else {
                info
            }
            val merged = TerminalSession(info = mergedInfo, currentDir = old?.currentDir?.takeIf { it.isNotBlank() && it != "/" } ?: initialDir)
            val replaced = st.sessions.filterNot { it.sessionId == placeholderId || it.sessionId == sid }
            val idx = st.sessions.indexOfFirst { it.sessionId == placeholderId }.coerceIn(0, replaced.size)
            st.copy(
                sessions = replaced.toMutableList().apply { add(idx, merged) },
                activeSessionId = sid
            )
        }
        refreshSessionProxyStatus(sid)
        return sid
    }

    fun closeSession(sessionId: String) {
        if (!dropSession(sessionId)) return
        if (sessionId.startsWith(PENDING_PREFIX)) return
        scope.launch {
            runCatchingNonCancel { core.callUnit("disconnectSession", rpc("sessionId" to sessionId)) }
        }
    }

    fun disconnectAll() {
        val ids = _state.value.sessions.map { it.sessionId }
        ids.forEach { dropSession(it) }
        if (ids.isEmpty()) return
        scope.launch {
            ids.filterNot { it.startsWith(PENDING_PREFIX) }.forEach { id ->
                runCatchingNonCancel { core.callUnit("disconnectSession", rpc("sessionId" to id)) }
            }
        }
    }

    private fun dropSession(sessionId: String): Boolean {
        val existed = session(sessionId) != null
        recordClosedId(sessionId)
        controllers.remove(sessionId)
        decoders.remove(sessionId)
        earlyRawBytes.remove(sessionId)
        reconnecting.remove(sessionId)
        resizeJobs.remove(sessionId)?.cancel()
        scriptJobs.remove(sessionId)?.cancel()
        dockerDismissJobs.remove(sessionId)?.cancel()
        lastDockerPullDoneMessageBySession.remove(sessionId)
        lastDockerPullWarningBySession.remove(sessionId)
        terminalCompletedNoWarnSessions.remove(sessionId)
        lastCompletionQueryBySession.remove(sessionId)
        idAlias.entries.removeAll { it.key == sessionId || it.value == sessionId }
        if (!existed) return false
        completionJob?.cancel()
        completionReqSeq.incrementAndGet()
        mutate { st ->
            val rest = st.sessions.filterNot { it.sessionId == sessionId }
            st.copy(
                sessions = rest,
                activeSessionId = if (st.activeSessionId == sessionId) rest.lastOrNull()?.sessionId else st.activeSessionId,
                completions = emptyList(),
                composePromptsBySession = st.composePromptsBySession - sessionId,
                composeProgressBySession = st.composeProgressBySession - sessionId,
                dockerUpdatesBySession = st.dockerUpdatesBySession - sessionId,
                dockerUpdatingImageBySession = st.dockerUpdatingImageBySession - sessionId,
                setipPromptsBySession = st.setipPromptsBySession - sessionId,
                setipUpdatingSessions = st.setipUpdatingSessions - sessionId,
                remoteProxyBySession = st.remoteProxyBySession - sessionId,
                proxyTogglingSessions = st.proxyTogglingSessions - sessionId,
                dismissedComposeDirs = st.dismissedComposeDirs.filterNot { it.startsWith("$sessionId|") }.toSet()
            )
        }
        return true
    }

    fun reconnectSession(sessionId: String) {
        scope.launch { reconnect(sessionId) }
    }

    private suspend fun reconnect(sessionId: String) {
        val old = session(sessionId) ?: return
        if (old.isPending || old.isConnecting || !reconnecting.add(sessionId)) return
        val ctrl = controllers[sessionId]
        val (rows, cols) = ctrl?.screenSize() ?: (24 to 80)
        updateSession(sessionId) { it.copy(info = it.info.copy(status = SessionStatus.CONNECTING, error = ""), metrics = null) }
        ctrl?.resetForReconnect("\r\n\u001B[36m[1001SSH] 正在重新连接...\u001B[0m\r\n")
        resizeJobs.remove(sessionId)?.cancel()
        runCatchingNonCancel { core.callUnit("disconnectSession", rpc("sessionId" to sessionId)) }
        val result = runCatchingNonCancel {
            core.call<SessionInfo>(
                "connectServer",
                rpc("serverId" to old.serverId, "cols" to cols.coerceAtLeast(10), "rows" to rows.coerceAtLeast(5))
            ).getOrThrow()
        }
        val info = result.getOrNull()
        if (session(sessionId) == null) {
            // Closed or vault locked meanwhile.
            reconnecting.remove(sessionId)
            if (info != null) {
                recordClosedId(info.sessionId)
                earlyRawBytes.remove(info.sessionId)
                runCatchingNonCancel { core.callUnit("disconnectSession", rpc("sessionId" to info.sessionId)) }
            }
            return
        }
        if (info == null) {
            reconnecting.remove(sessionId)
            val err = result.exceptionOrNull()
            updateSession(sessionId) {
                it.copy(info = it.info.copy(status = SessionStatus.DISCONNECTED, error = err?.message.orEmpty()))
            }
            if (err != null) toaster.show(err.userMessage("连接失败"))
            return
        }
        val newSid = info.sessionId
        val earlyNewCtrl = if (newSid != sessionId) controllers.remove(newSid) else null
        if (newSid != sessionId) {
            recordClosedId(sessionId)
            synchronized(closedIdsLock) {
                closedIds.remove(newSid)
                closedIdsOrder.remove(newSid)
            }
            if (idAlias.size > 256) {
                val activeKeys = _state.value.sessions.map { it.sessionId }.toSet()
                idAlias.entries.removeAll { it.value !in activeKeys && it.value != sessionId }
            }
            idAlias.entries.forEach { if (it.value == sessionId) it.setValue(newSid) }
            idAlias[sessionId] = newSid
            val migrated = controllers.remove(sessionId)
            decoders.remove(sessionId)
            if (migrated != null) {
                controllers[newSid] = migrated
                flushEarlyRawBytes(newSid, migrated)
            } else if (earlyNewCtrl != null) {
                controllers[newSid] = earlyNewCtrl
                flushEarlyRawBytes(newSid, earlyNewCtrl)
            }
        }
            val boundCtrl = controllers[newSid]
                ?: ensureController(newSid, cols, rows, tmuxAutoAttachByServer[old.serverId] == true)
            flushEarlyRawBytes(newSid, boundCtrl)
            lastCompletionQueryBySession.remove(sessionId)
        mutate { st ->
            val earlyNewSess = if (newSid != sessionId) st.sessions.find { it.sessionId == newSid } else null
            val mergedInfo = if (earlyNewSess != null && (earlyNewSess.info.status != SessionStatus.CONNECTING || earlyNewSess.info.sftpReady)) {
                info.copy(
                    status = earlyNewSess.info.status,
                    sftpReady = earlyNewSess.info.sftpReady || info.sftpReady,
                    error = earlyNewSess.info.error.ifBlank { info.error },
                    homeDir = info.homeDir.ifBlank { earlyNewSess.info.homeDir }
                )
            } else {
                info
            }
            val freshDir = earlyNewSess?.currentDir?.takeIf { it.isNotBlank() && it != "/" }
                ?: mergedInfo.homeDir.ifBlank { "/" }
            val merged = TerminalSession(info = mergedInfo, currentDir = freshDir)
            val rest = st.sessions.filter { it.sessionId == sessionId || it.sessionId != newSid }
            st.copy(
                sessions = rest.map { if (it.sessionId == sessionId) merged else it },
                activeSessionId = if (st.activeSessionId == sessionId) newSid else st.activeSessionId,
                remoteProxyBySession = st.remoteProxyBySession - sessionId,
                proxyTogglingSessions = st.proxyTogglingSessions - sessionId
            )
        }
        reconnecting.remove(sessionId)
        refreshSessionProxyStatus(newSid)
    }

    override fun onVaultUnlocked() {
        synchronized(closedIdsLock) {
            closedIds.clear()
            closedIdsOrder.clear()
        }
        earlyRawBytes.clear()
    }

    override fun onVaultLocked() {
        val ids = _state.value.sessions.map { it.sessionId } + controllers.keys
        ids.forEach { recordClosedId(it) }
        earlyRawBytes.clear()
        completionJob?.cancel()
        completionReqSeq.incrementAndGet()
        resizeJobs.values.forEach { it.cancel() }
        resizeJobs.clear()
        scriptJobs.values.forEach { it.cancel() }
        scriptJobs.clear()
        dockerDismissJobs.values.forEach { it.cancel() }
        dockerDismissJobs.clear()
        lastDockerPullDoneMessageBySession.clear()
        lastDockerPullWarningBySession.clear()
        terminalCompletedNoWarnSessions.clear()
        controllers.clear()
        decoders.clear()
        reconnecting.clear()
        idAlias.clear()
        tmuxAutoAttachByServer.clear()
        lastCompletionQueryBySession.clear()
        mutate { TerminalUiState() }
    }

    // ---- State helpers ----

    private fun updateSession(sessionId: String, transform: (TerminalSession) -> TerminalSession) {
        mutate { st ->
            st.copy(sessions = st.sessions.map { if (it.sessionId == sessionId) transform(it) else it })
        }
    }

    private fun mutate(transform: (TerminalUiState) -> TerminalUiState) {
        _state.update { cur ->
            val next = transform(cur)
            if (next.broadcastEnabled && next.sessions.size < 2) {
                next.copy(broadcastEnabled = false)
            } else {
                next
            }
        }
        val sessions = _state.value.sessions
        val live = sessions.filter { it.isConnected || it.isConnecting }
        _sessionIds.value = live.filterNot { it.isPending }.map { it.sessionId }
        _activeSessionCount.value = live.size
        syncKeepAlive(live.size)
    }

    @Synchronized
    private fun syncKeepAlive(count: Int) {
        if (count == lastKeepAliveCount) return
        lastKeepAliveCount = count
        runCatching { keepAlive(count) }
    }

    companion object {
        const val PENDING_PREFIX = "pending-"
        const val MAX_COMPLETION_ITEMS = 8
    }
}
