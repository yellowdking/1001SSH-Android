package com.ssh1001.app.core

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.decodeFromJsonElement

/** Failure of a Go core RPC ({ok:false,error,errorCode}) or of the bridge itself. */
class CoreException(message: String, val code: String = "") : Exception(message)

/** Decoded `{ok,data,error,errorCode}` RPC envelope. */
data class RpcResult(
    val ok: Boolean,
    val data: JsonElement? = null,
    val error: String = "",
    val errorCode: String = ""
)

/** Typed view of one element returned by WaitEvents. */
sealed interface CoreEvent {
    class TerminalData(val sessionId: String, val bytes: ByteArray) : CoreEvent
    data class SessionStatus(val session: SessionInfo) : CoreEvent
    data class SessionCwd(val sessionId: String, val path: String) : CoreEvent
    data class SftpProgress(val progress: TransferProgress) : CoreEvent
    data class SftpPeerDone(val sessionId: String, val path: String) : CoreEvent
    data class SyncInbox(val items: List<SyncInboxItem>) : CoreEvent
    data class SyncFlow(val status: SyncFlowStatus) : CoreEvent
    data class TunnelStatus(val tunnel: TunnelView) : CoreEvent
    data class HistoryUpdated(val serverId: String?) : CoreEvent
    data class AutocompleteDirReady(val sessionId: String, val path: String) : CoreEvent
    data class SetipSyncPrompt(val prompt: SetipSyncPromptEvent) : CoreEvent
    data class ComposeUpdateAvailable(val prompt: ComposeUpdatePrompt) : CoreEvent
    data class ComposeUpdateCleared(val sessionId: String, val dir: String) : CoreEvent
    data class ComposeUpdateProgress(val progress: ComposeUpdateProgressEvent) : CoreEvent
    data class DockerUpdateAvailable(val summary: DockerUpdateSummary) : CoreEvent
    data class ProxySessionStatus(val status: RemoteProxyStatus) : CoreEvent
    data class ProxyDownloadProgress(val progress: ProxyDownloadProgressEvent) : CoreEvent
    data class WebdavStatus(val view: WebDAVSyncView) : CoreEvent
    data class HostOS(val event: HostOSEvent) : CoreEvent
    data class HealthReport(val report: ServerHealthReport) : CoreEvent
    data class HealthProgress(val progress: HealthActionProgressEvent) : CoreEvent
    data object VaultLocked : CoreEvent
    data class Unknown(val type: String) : CoreEvent
}

data class CoreInitConfig(
    val dataDir: String,
    val tempDir: String,
    val deviceName: String,
    val appVersion: String,
    val deviceKeyHex: String
)

/**
 * Single seam between Kotlin and the unified Go core (ssh1001core.aar).
 * All slice stores talk to Go exclusively through this interface; unit tests use a fake.
 */
interface CoreBridgeClient {
    /** Every non-RPC event pushed by the core. Collect continuously; terminal bytes are not replayed. */
    val events: SharedFlow<CoreEvent>

    suspend fun init(config: CoreInitConfig): Result<VaultLockState>

    suspend fun callRaw(method: String, payloadJson: String = "{}"): RpcResult

    /** Synchronous raw PTY write (call from a background thread, preserve ordering per session). */
    fun writeInput(sessionId: String, data: ByteArray): Boolean

    fun setSuspended(suspended: Boolean)

    fun shutdown()
}

val EmptyPayload: JsonElement = JsonObject(emptyMap())

/** Builds a JSON object payload from simple values (String/Boolean/Number/List/JsonElement/null). */
fun rpc(vararg pairs: Pair<String, Any?>): JsonObject =
    JsonObject(pairs.associate { (k, v) -> k to toJsonElement(v) })

private fun toJsonElement(v: Any?): JsonElement = when (v) {
    null -> JsonNull
    is JsonElement -> v
    is String -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Iterable<*> -> JsonArray(v.map { toJsonElement(it) })
    else -> JsonPrimitive(v.toString())
}

inline fun <reified T> payloadOf(value: T): JsonElement = CoreJson.json.encodeToJsonElement(value)

/** Calls [method] and decodes `data` as [Resp]. */
suspend inline fun <reified Resp> CoreBridgeClient.call(
    method: String,
    payload: JsonElement = EmptyPayload
): Result<Resp> {
    val res = callRaw(method, payload.toString())
    if (!res.ok) return Result.failure(CoreException(res.error.ifBlank { "操作失败" }, res.errorCode))
    return try {
        val data = res.data ?: JsonNull
        Result.success(CoreJson.json.decodeFromJsonElement<Resp>(data))
    } catch (t: Throwable) {
        Result.failure(CoreException("核心返回格式异常", "decode"))
    }
}

/** Calls [method] ignoring `data`. */
suspend fun CoreBridgeClient.callUnit(
    method: String,
    payload: JsonElement = EmptyPayload
): Result<Unit> {
    val res = callRaw(method, payload.toString())
    return if (res.ok) Result.success(Unit)
    else Result.failure(CoreException(res.error.ifBlank { "操作失败" }, res.errorCode))
}

// ---- v2.5.0 Session Reverse Proxy, System Update & Proxy Download RPCs ----

suspend fun CoreBridgeClient.sessionProxyGetStatus(sessionId: String): Result<RemoteProxyStatus> =
    call("sessionProxyGetStatus", rpc("sessionId" to sessionId))

suspend fun CoreBridgeClient.sessionProxySetEnabled(
    sessionId: String,
    enabled: Boolean,
    injectEnv: Boolean = true
): Result<RemoteProxyStatus> =
    call("sessionProxySetEnabled", rpc("sessionId" to sessionId, "enabled" to enabled, "injectEnv" to injectEnv))

suspend fun CoreBridgeClient.sessionProxySystemUpdate(
    sessionId: String,
    mode: String
): Result<RemoteProxyStatus> =
    call("sessionProxySystemUpdate", rpc("sessionId" to sessionId, "mode" to mode))

suspend fun CoreBridgeClient.sessionProxyDownload(
    req: ProxyDownloadRequest
): Result<ProxyDownloadResult> =
    call("sessionProxyDownload", payloadOf(req))

suspend fun CoreBridgeClient.checkDockerUpdates(
    sessionId: String
): Result<DockerUpdateSummary> =
    call("checkDockerUpdates", rpc("sessionId" to sessionId))

// ---- Server Health Check RPCs ----

suspend fun CoreBridgeClient.opsHealthCheck(
    sessionId: String,
    deep: Boolean = true,
    refreshIndex: Boolean = false
): Result<ServerHealthReport> =
    call("opsHealthCheck", rpc("sessionId" to sessionId, "deep" to deep, "refreshIndex" to refreshIndex))

suspend fun CoreBridgeClient.opsHealthPreviewUpdates(
    sessionId: String,
    securityOnly: Boolean = false
): Result<HealthUpdatePreview> =
    call("opsHealthPreviewUpdates", rpc("sessionId" to sessionId, "securityOnly" to securityOnly))

suspend fun CoreBridgeClient.opsHealthInspectIssueLogs(
    sessionId: String,
    itemId: String,
    detail: String = ""
): Result<String> =
    call("opsHealthInspectIssueLogs", rpc("sessionId" to sessionId, "itemId" to itemId, "detail" to detail))

suspend fun CoreBridgeClient.opsHealthOptimize(
    sessionId: String,
    actionIds: List<String>
): Result<HealthOptimizeResult> =
    call("opsHealthOptimize", rpc("sessionId" to sessionId, "actionIds" to actionIds))
