package com.ssh1001.app

import com.ssh1001.app.core.CoreBridgeClient
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.CoreInitConfig
import com.ssh1001.app.core.CoreJson
import com.ssh1001.app.core.RpcResult
import com.ssh1001.app.core.VaultLockState
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap

/** Scriptable in-memory [CoreBridgeClient] for slice store unit tests. */
class FakeCoreBridgeClient : CoreBridgeClient {
    data class Call(val method: String, val payloadJson: String) {
        val payload: Map<String, JsonElement> get() = CoreJson.json.parseToJsonElement(payloadJson).jsonObject
    }

    val calls = CopyOnWriteArrayList<Call>()
    val writes = CopyOnWriteArrayList<Pair<String, ByteArray>>()
    var suspended = false
        private set
    var initConfig: CoreInitConfig? = null
        private set
    var initResult: Result<VaultLockState> = Result.success(VaultLockState())

    private val handlers = ConcurrentHashMap<String, (String) -> RpcResult>()
    private val suspendHandlers = ConcurrentHashMap<String, suspend (String) -> RpcResult>()
    private val _events = MutableSharedFlow<CoreEvent>(extraBufferCapacity = 256, onBufferOverflow = BufferOverflow.SUSPEND)
    override val events: SharedFlow<CoreEvent> = _events.asSharedFlow()

    /** Replies `{ok:true,data:<dataJson>}` for [method]. */
    fun respond(method: String, dataJson: String = "true") {
        suspendHandlers.remove(method)
        handlers[method] = { RpcResult(ok = true, data = CoreJson.json.parseToJsonElement(dataJson)) }
    }

    fun respondWith(method: String, handler: (String) -> RpcResult) {
        suspendHandlers.remove(method)
        handlers[method] = handler
    }

    fun respondSuspend(method: String, handler: suspend (String) -> RpcResult) {
        handlers.remove(method)
        suspendHandlers[method] = handler
    }

    fun fail(method: String, error: String, code: String = "") {
        suspendHandlers.remove(method)
        handlers[method] = { RpcResult(ok = false, error = error, errorCode = code) }
    }

    fun callsOf(method: String): List<Call> = calls.filter { it.method == method }

    suspend fun emit(event: CoreEvent) = _events.emit(event)

    fun tryEmit(event: CoreEvent): Boolean = _events.tryEmit(event)

    override suspend fun init(config: CoreInitConfig): Result<VaultLockState> {
        initConfig = config
        return initResult
    }

    override suspend fun callRaw(method: String, payloadJson: String): RpcResult {
        calls += Call(method, payloadJson)
        suspendHandlers[method]?.let { return it(payloadJson) }
        val h = handlers[method] ?: return RpcResult(ok = false, error = "未知方法: $method", errorCode = "rpc_unknown")
        return h(payloadJson)
    }

    override fun writeInput(sessionId: String, data: ByteArray): Boolean {
        writes += sessionId to data
        return true
    }

    override fun setSuspended(suspended: Boolean) {
        this.suspended = suspended
    }

    override fun shutdown() {}
}
