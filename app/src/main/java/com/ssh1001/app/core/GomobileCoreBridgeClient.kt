package com.ssh1001.app.core

import com.ssh1001.core.ssh1001core.Ssh1001core
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.decodeFromString
import java.util.Base64

internal fun decodeRpcResponse(raw: String?): RpcResult {
    if (raw.isNullOrBlank()) return RpcResult(ok = false, error = "核心无响应", errorCode = "bridge")
    return try {
        val obj = CoreJson.json.parseToJsonElement(raw).jsonObject
        val ok = (obj["ok"] as? JsonPrimitive)?.booleanOrNull ?: false
        RpcResult(
            ok = ok,
            data = obj["data"],
            error = (obj["error"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            errorCode = (obj["errorCode"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        )
    } catch (t: Throwable) {
        RpcResult(ok = false, error = "核心返回格式异常", errorCode = "decode")
    }
}

internal fun CoreEventEnvelope.toCoreEvent(): CoreEvent = when (type) {
    "terminal:data" -> {
        val bytes = try {
            Base64.getDecoder().decode(dataB64)
        } catch (_: IllegalArgumentException) {
            ByteArray(0)
        }
        if (sessionId.isEmpty() || bytes.isEmpty()) CoreEvent.Unknown(type)
        else CoreEvent.TerminalData(sessionId, bytes)
    }
    "session:status" -> session?.let { CoreEvent.SessionStatus(it) } ?: CoreEvent.Unknown(type)
    "session:cwd" -> CoreEvent.SessionCwd(sessionId, cwd.ifBlank { path })
    "sftp:progress" -> progress?.let { CoreEvent.SftpProgress(it) } ?: CoreEvent.Unknown(type)
    "sftp:peer-done" -> CoreEvent.SftpPeerDone(sessionId, path)
    "sync:inbox" -> CoreEvent.SyncInbox(items.orEmpty())
    "sync:flow" -> status?.let { CoreEvent.SyncFlow(it) } ?: CoreEvent.Unknown(type)
    "tunnel:status" -> tunnel?.let { CoreEvent.TunnelStatus(it) } ?: CoreEvent.Unknown(type)
    "history:updated" -> CoreEvent.HistoryUpdated(serverId)
    "autocomplete:dir-ready" -> if (sessionId.isEmpty()) CoreEvent.Unknown(type) else CoreEvent.AutocompleteDirReady(sessionId, path)
    "setip:sync-prompt" -> setipPrompt?.let { CoreEvent.SetipSyncPrompt(it) } ?: CoreEvent.Unknown(type)
    "compose:update-available" -> composePrompt?.let { CoreEvent.ComposeUpdateAvailable(it) } ?: CoreEvent.Unknown(type)
    "compose:update-cleared" -> {
        val cleanDir = dir.ifBlank { path }
        if (sessionId.isEmpty()) CoreEvent.Unknown(type) else CoreEvent.ComposeUpdateCleared(sessionId, cleanDir)
    }
    "compose:update-progress" -> composeProgress?.let { CoreEvent.ComposeUpdateProgress(it) } ?: CoreEvent.Unknown(type)
    "docker:update-summary" -> dockerUpdate?.let { summary ->
        val normalized = if (summary.sessionId.isBlank() && sessionId.isNotBlank()) summary.copy(sessionId = sessionId) else summary
        CoreEvent.DockerUpdateAvailable(normalized)
    } ?: CoreEvent.Unknown(type)
    "proxy:session-status" -> remoteProxy?.let { st ->
        val normalized = if (st.sessionId.isBlank() && sessionId.isNotBlank()) st.copy(sessionId = sessionId) else st
        CoreEvent.ProxySessionStatus(normalized)
    } ?: CoreEvent.Unknown(type)
    "proxy:download-progress" -> proxyDownload?.let { ev ->
        val normalized = if (ev.sessionId.isBlank() && sessionId.isNotBlank()) ev.copy(sessionId = sessionId) else ev
        CoreEvent.ProxyDownloadProgress(normalized)
    } ?: CoreEvent.Unknown(type)
    "webdav:status" -> webdav?.let { CoreEvent.WebdavStatus(it) } ?: CoreEvent.Unknown(type)
    "host:os" -> hostOs?.let { CoreEvent.HostOS(it) } ?: CoreEvent.Unknown(type)
    "ops:health-report" -> data?.let { raw ->
        runCatching { CoreJson.json.decodeFromJsonElement<ServerHealthReport>(raw) }.getOrNull()
    }?.let { rep ->
        val normalized = if (rep.sessionId.isBlank() && sessionId.isNotBlank()) rep.copy(sessionId = sessionId) else rep
        CoreEvent.HealthReport(normalized)
    } ?: CoreEvent.Unknown(type)
    "ops:health-progress" -> data?.let { raw ->
        runCatching { CoreJson.json.decodeFromJsonElement<HealthActionProgressEvent>(raw) }.getOrNull()
    }?.let { ev ->
        val normalized = if (ev.sessionId.isBlank() && sessionId.isNotBlank()) ev.copy(sessionId = sessionId) else ev
        CoreEvent.HealthProgress(normalized)
    } ?: CoreEvent.Unknown(type)
    "vault:locked" -> CoreEvent.VaultLocked
    else -> CoreEvent.Unknown(type)
}

internal fun parseEventBatch(raw: String?): List<CoreEvent> {
    if (raw.isNullOrBlank() || raw == "[]" || raw == "null") return emptyList()
    return try {
        CoreJson.json.decodeFromString<List<CoreEventEnvelope>>(raw).map { it.toCoreEvent() }
    } catch (_: Throwable) {
        emptyList()
    }
}

/** Production [CoreBridgeClient] backed by the gomobile-generated `Ssh1001core` class. */
class GomobileCoreBridgeClient : CoreBridgeClient {
    private val pumpScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pumpLock = Any()
    private var pumpJob: Job? = null

    private val _events = MutableSharedFlow<CoreEvent>(
        replay = 0,
        extraBufferCapacity = 4096,
        onBufferOverflow = BufferOverflow.SUSPEND
    )
    override val events: SharedFlow<CoreEvent> = _events.asSharedFlow()

    override suspend fun init(config: CoreInitConfig): Result<VaultLockState> = withContext(Dispatchers.IO) {
        val res = try {
            decodeRpcResponse(
                Ssh1001core.init(
                    config.dataDir,
                    config.tempDir,
                    config.deviceName,
                    config.appVersion,
                    config.deviceKeyHex
                )
            )
        } catch (t: Throwable) {
            return@withContext Result.failure(CoreException(t.message ?: "核心初始化失败", "bridge"))
        }
        if (!res.ok) {
            return@withContext Result.failure(CoreException(res.error.ifBlank { "核心初始化失败" }, res.errorCode))
        }
        startPump()
        try {
            Result.success(CoreJson.json.decodeFromJsonElement<VaultLockState>(res.data ?: JsonObject(emptyMap())))
        } catch (_: Throwable) {
            Result.failure(CoreException("核心返回格式异常", "decode"))
        }
    }

    override suspend fun callRaw(method: String, payloadJson: String): RpcResult = withContext(Dispatchers.IO) {
        try {
            decodeRpcResponse(Ssh1001core.callJSON(method, payloadJson))
        } catch (t: Throwable) {
            RpcResult(ok = false, error = t.message ?: "核心调用失败", errorCode = "bridge")
        }
    }

    override fun writeInput(sessionId: String, data: ByteArray): Boolean =
        try {
            Ssh1001core.writeInput(sessionId, data) == 0
        } catch (_: Throwable) {
            false
        }

    override fun setSuspended(suspended: Boolean) {
        try {
            Ssh1001core.setSuspended(suspended)
        } catch (_: Throwable) {
        }
    }

    override fun shutdown() {
        synchronized(pumpLock) {
            pumpJob?.cancel()
            pumpJob = null
        }
        try {
            Ssh1001core.shutdown()
        } catch (_: Throwable) {
        }
    }

    private fun startPump() {
        synchronized(pumpLock) {
            if (pumpJob?.isActive == true) return
            pumpJob = pumpScope.launch {
                while (isActive) {
                    val raw = try {
                        Ssh1001core.waitEvents(250, 64)
                    } catch (_: Throwable) {
                        delay(50)
                        continue
                    }
                    for (ev in parseEventBatch(raw)) {
                        if (ev is CoreEvent.Unknown) continue
                        _events.emit(ev)
                    }
                }
            }
        }
    }

    fun close() {
        shutdown()
        pumpScope.cancel()
    }
}
