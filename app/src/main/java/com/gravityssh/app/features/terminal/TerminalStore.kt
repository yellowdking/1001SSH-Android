package com.gravityssh.app.features.terminal

import com.gravityssh.app.core.CompletionItem
import com.gravityssh.app.core.CoreBridgeClient
import com.gravityssh.app.core.CoreEvent
import com.gravityssh.app.core.HostMetrics
import com.gravityssh.app.core.LocalSettings
import com.gravityssh.app.core.AppSettings
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.core.SessionInfo
import com.gravityssh.app.core.SessionStatus
import com.gravityssh.app.core.VaultAware
import com.gravityssh.app.core.call
import com.gravityssh.app.core.callUnit
import com.gravityssh.app.core.rpc
import com.gravityssh.app.shared.Toaster
import com.gravityssh.app.shared.runCatchingNonCancel
import com.gravityssh.app.shared.userMessage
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
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors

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

data class TerminalUiState(
    val sessions: List<TerminalSession> = emptyList(),
    val activeSessionId: String? = null,
    val completions: List<CompletionItem> = emptyList(),
    val broadcastEnabled: Boolean = false
) {
    /** Active tab, falling back to the first one. */
    val activeSession: TerminalSession?
        get() = sessions.find { it.sessionId == activeSessionId } ?: sessions.firstOrNull()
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
    fun formatAutoExecImmediatePayload(script: String, bracketedPasteEnabled: Boolean): String? {
        val trimmed = script.replace("\r\n", "\n").replace("\r", "\n").trim('\n')
        if (trimmed.isBlank()) return ""
        if ('\n' !in trimmed) return "$trimmed\r"
        if (bracketedPasteEnabled) {
            val safe = PasteGuard.sanitizePasteText(trimmed).replace("\n", "\r")
            return if (safe.isBlank()) "" else "\u001B[200~$safe\u001B[201~\r"
        }
        val outer = trimmed.trim()
        if (outer.startsWith("(") && outer.endsWith(")")) {
            return "$trimmed\r"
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
    private val closedIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val reconnecting: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val idAlias = ConcurrentHashMap<String, String>()
    private val resizeJobs = ConcurrentHashMap<String, Job>()
    private val scriptJobs = ConcurrentHashMap<String, Job>()
    private val broadcastMutex = Mutex()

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
            is CoreEvent.HistoryUpdated -> Unit
            CoreEvent.VaultLocked -> onVaultLocked()
            else -> Unit
        }
    }

    private fun onTerminalData(sessionId: String, bytes: ByteArray) {
        if (sessionId in closedIds) return
        val ctrl = ensureController(sessionId)
        val text = decoders.getOrPut(sessionId) { Utf8StreamDecoder() }.decode(bytes)
        if (text.isNotEmpty()) ctrl.onRemoteOutput(text)
    }

    private fun onSessionStatus(info: SessionInfo) {
        val sid = info.sessionId
        if (sid.isEmpty() || sid in closedIds || sid in reconnecting) return
        ensureController(sid)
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

    private fun ensureController(sessionId: String, cols: Int = 80, rows: Int = 24): TerminalSessionController =
        controllers.getOrPut(sessionId) { makeController(sessionId, cols, rows) }

    private fun makeController(sessionId: String, cols: Int, rows: Int) = TerminalSessionController(
        sessionId = sessionId,
        initialCols = cols,
        initialRows = rows,
        keywordHighlightEnabled = { appSettings.value.keywordHighlightEnabled },
        onCwdDetected = { path -> onCwdDetected(resolveId(sessionId), path) },
        onSendInput = { text -> sendInput(resolveId(sessionId), text) },
        onSendReply = { reply -> enqueueWrite(resolveId(sessionId), reply.toByteArray(Charsets.UTF_8)) }
    )

    private fun onCwdDetected(sessionId: String, path: String) {
        if (path.isBlank()) return
        updateCwd(sessionId, path)
        if (appSettings.value.sftpFollowTerminal) {
            scope.launch {
                runCatchingNonCancel {
                    core.callUnit("setSessionCWD", rpc("sessionId" to sessionId, "remotePath" to path))
                }
            }
        }
    }

    private fun updateCwd(sessionId: String, path: String) {
        if (path.isBlank()) return
        val cur = session(sessionId) ?: return
        if (cur.currentDir == path) return
        updateSession(sessionId) { it.copy(currentDir = path) }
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
                runCatchingNonCancel {
                    core.call<Int>(
                        "broadcastTerminalInput",
                        rpc("sessionIds" to sessionIds, "data" to data)
                    )
                }
            }
        }
    }

    private fun enqueueWrite(sessionId: String, data: ByteArray) {
        writer.execute {
            runCatching { core.writeInput(sessionId, data) }
        }
    }

    /** Runs or fills [script] in the session (templates, history). */
    fun runScript(sessionId: String, script: String, autoExecute: Boolean = true) {
        val ctrl = controllers[sessionId] ?: return
        val normalized = script.replace("\r\n", "\n").replace("\r", "\n")
        val bracketed = ctrl.isBracketedPasteEnabled()
        if (!autoExecute) {
            val fill = TerminalScriptFormat.formatSafeFillPayload(normalized, bracketed)
            if (fill.isNotEmpty()) sendInput(sessionId, fill)
            return
        }
        val immediate = TerminalScriptFormat.formatAutoExecImmediatePayload(normalized, bracketed)
        if (immediate != null) {
            if (immediate.isNotEmpty()) sendInput(sessionId, immediate)
            return
        }
        val lines = normalized.trim('\n').split('\n')
        if (lines.isEmpty()) return
        scriptJobs.remove(sessionId)?.cancel()
        scriptJobs[sessionId] = scope.launch {
            for (line in lines) {
                if (!isActive) break
                sendInput(sessionId, "$line\r")
                delay(35L)
            }
        }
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

    fun requestCompletions(sessionId: String, input: String) {
        completionJob?.cancel()
        if (!appSettings.value.autocompleteEnabled || input.isBlank()) {
            clearCompletions()
            return
        }
        val serverId = session(sessionId)?.serverId.orEmpty()
        completionJob = scope.launch {
            delay(70L)
            val items = runCatchingNonCancel {
                core.call<List<CompletionItem>>(
                    "suggestCommands",
                    rpc("input" to input, "serverId" to serverId, "sessionId" to sessionId)
                ).getOrThrow()
            }.getOrNull().orEmpty()
            if (!isActive) return@launch
            mutate { it.copy(completions = items.take(5)) }
        }
    }

    fun clearCompletions() {
        completionJob?.cancel()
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
        mutate { it.copy(activeSessionId = sessionId, completions = emptyList()) }
    }

    fun openSessionAsync(server: ServerView, cols: Int = 80, rows: Int = 24) {
        scope.launch { openSession(server, cols, rows) }
    }

    /** Connects [server]; returns the new session id or null on failure. */
    suspend fun openSession(server: ServerView, cols: Int = 80, rows: Int = 24): String? {
        val c = cols.coerceAtLeast(10)
        val r = rows.coerceAtLeast(5)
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
        val ctrl = ensureController(sid, c, r)
        if (ctrl.screenSize() != (r to c)) ctrl.resize(c, r)
        val initialDir = (server.defaultRemotePath.ifBlank { info.homeDir }).ifBlank { "/" }
        mutate { st ->
            val old = st.sessions.find { it.sessionId == sid }
            val merged = TerminalSession(info = info, currentDir = old?.currentDir?.takeIf { it.isNotBlank() && it != "/" } ?: initialDir)
            val replaced = st.sessions.filterNot { it.sessionId == placeholderId || it.sessionId == sid }
            val idx = st.sessions.indexOfFirst { it.sessionId == placeholderId }.coerceIn(0, replaced.size)
            st.copy(
                sessions = replaced.toMutableList().apply { add(idx, merged) },
                activeSessionId = sid
            )
        }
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
        closedIds.add(sessionId)
        controllers.remove(sessionId)
        decoders.remove(sessionId)
        reconnecting.remove(sessionId)
        resizeJobs.remove(sessionId)?.cancel()
        scriptJobs.remove(sessionId)?.cancel()
        idAlias.entries.removeAll { it.key == sessionId || it.value == sessionId }
        if (!existed) return false
        completionJob?.cancel()
        mutate { st ->
            val rest = st.sessions.filterNot { it.sessionId == sessionId }
            st.copy(
                sessions = rest,
                activeSessionId = if (st.activeSessionId == sessionId) rest.lastOrNull()?.sessionId else st.activeSessionId,
                completions = emptyList()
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
        ctrl?.resetForReconnect("\r\n\u001B[36m[GravitySSH] 正在重新连接...\u001B[0m\r\n")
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
                closedIds.add(info.sessionId)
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
        if (newSid != sessionId) {
            closedIds.add(sessionId)
            closedIds.remove(newSid)
            idAlias.entries.forEach { if (it.value == sessionId) it.setValue(newSid) }
            idAlias[sessionId] = newSid
            controllers.remove(sessionId)?.let { controllers[newSid] = it }
            decoders.remove(sessionId)
        }
        if (controllers[newSid] == null) ensureController(newSid, cols, rows)
        mutate { st ->
            val keepDir = st.sessions.find { it.sessionId == sessionId }?.currentDir ?: "/"
            val merged = TerminalSession(info = info, currentDir = keepDir)
            val rest = st.sessions.filter { it.sessionId == sessionId || it.sessionId != newSid }
            st.copy(
                sessions = rest.map { if (it.sessionId == sessionId) merged else it },
                activeSessionId = if (st.activeSessionId == sessionId) newSid else st.activeSessionId
            )
        }
        reconnecting.remove(sessionId)
    }

    override fun onVaultUnlocked() {
        closedIds.clear()
    }

    override fun onVaultLocked() {
        val ids = _state.value.sessions.map { it.sessionId } + controllers.keys
        closedIds.addAll(ids)
        completionJob?.cancel()
        resizeJobs.values.forEach { it.cancel() }
        resizeJobs.clear()
        scriptJobs.values.forEach { it.cancel() }
        scriptJobs.clear()
        controllers.clear()
        decoders.clear()
        reconnecting.clear()
        idAlias.clear()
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
    }
}
