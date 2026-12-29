package com.ssh1001.app.features.hosts

import com.ssh1001.app.core.CoreBridgeClient
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.SSHCacheClearResult
import com.ssh1001.app.core.SSHCacheInfo
import com.ssh1001.app.core.ServerLatencyResult
import com.ssh1001.app.core.ServerSaveRequest
import com.ssh1001.app.core.ServerView
import com.ssh1001.app.core.VaultAware
import com.ssh1001.app.core.call
import com.ssh1001.app.core.callUnit
import com.ssh1001.app.core.payloadOf
import com.ssh1001.app.core.rpc
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

data class HostsUiState(
    val servers: List<ServerView> = emptyList(),
    val loading: Boolean = false,
    val sshCache: SSHCacheInfo? = null,
    val latencies: Map<String, ServerLatencyResult> = emptyMap(),
    val probingLatency: Boolean = false
)

class HostsStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster
) : VaultAware {
    private val _state = MutableStateFlow(HostsUiState())
    val state: StateFlow<HostsUiState> = _state.asStateFlow()

    /** Bumped on lock so in-flight loads never repopulate cleared state. */
    private val epoch = AtomicInteger(0)

    var onMutated: (() -> Unit)? = null

    init {
        scope.launch {
            core.events.collect { ev ->
                if (ev is CoreEvent.HostOS) {
                    val sid = ev.event.serverId.trim()
                    val osId = ev.event.osId.trim()
                    if (sid.isNotEmpty() && osId.isNotEmpty()) {
                        _state.update { st ->
                            var changed = false
                            val next = st.servers.map { srv ->
                                if (srv.id == sid && srv.detectedOs != osId) {
                                    changed = true
                                    srv.copy(detectedOs = osId)
                                } else srv
                            }
                            if (changed) st.copy(servers = next) else st
                        }
                    }
                }
            }
        }
    }

    override fun onVaultUnlocked() {
        refresh()
    }

    override fun onVaultLocked() {
        epoch.incrementAndGet()
        _state.value = HostsUiState()
    }

    fun refresh() {
        val ticket = epoch.get()
        _state.update { it.copy(loading = true) }
        scope.launch {
            val res = core.call<List<ServerView>>("listServers")
            if (ticket != epoch.get()) return@launch
            res.onSuccess { list -> _state.update { it.copy(servers = list, loading = false) } }
                .onFailure { err ->
                    _state.update { it.copy(loading = false) }
                    toaster.show("读取主机失败: ${err.message}")
                }
        }
    }

    fun saveServer(req: ServerSaveRequest, onResult: (Boolean) -> Unit = {}) {
        scope.launch {
            val res = core.call<ServerView>("saveServer", payloadOf(req))
            res.onSuccess { saved ->
                if (req.id.isNotBlank()) {
                    _state.update { st -> st.copy(latencies = st.latencies - req.id) }
                }
                toaster.show("已保存主机 ${saved.name}")
                refresh()
                onMutated?.invoke()
            }.onFailure { err ->
                toaster.show("保存失败: ${err.message}")
            }
            onResult(res.isSuccess)
        }
    }

    fun deleteServer(id: String) {
        scope.launch {
            core.callUnit("deleteServer", rpc("id" to id))
                .onSuccess {
                    _state.update { st -> st.copy(latencies = st.latencies - id) }
                    toaster.show("已删除主机")
                    refresh()
                    onMutated?.invoke()
                }
                .onFailure { err -> toaster.show("删除失败: ${err.message}") }
        }
    }

    suspend fun testConnection(req: ServerSaveRequest): Result<String> =
        core.call("testServerConnection", payloadOf(req))

    fun loadSshCache() {
        val ticket = epoch.get()
        scope.launch {
            core.call<SSHCacheInfo>("getSSHCacheInfo").onSuccess { info ->
                if (ticket == epoch.get()) _state.update { it.copy(sshCache = info) }
            }
        }
    }

    fun clearHostKey(host: String, port: Int) {
        scope.launch {
            core.call<SSHCacheClearResult>("clearSSHHostCache", rpc("host" to host, "port" to port))
                .onSuccess { res ->
                    toaster.show(if (res.removed + res.removedKnownHosts > 0) "已清除主机指纹" else "未找到主机指纹")
                    loadSshCache()
                }
                .onFailure { err -> toaster.show("清除主机指纹失败: ${err.message}") }
        }
    }

    fun deleteKnownHostKey(hostPort: String) {
        scope.launch {
            core.callUnit("deleteKnownHostKey", rpc("hostPort" to hostPort))
                .onSuccess {
                    toaster.show("已清除 $hostPort")
                    loadSshCache()
                }
                .onFailure { err -> toaster.show("删除主机指纹失败: ${err.message}") }
        }
    }

    fun clearAllKnownHosts() {
        scope.launch {
            core.call<SSHCacheClearResult>("clearAllSSHCache")
                .onSuccess { res ->
                    toaster.show("已清除 ${res.removed} 条主机指纹")
                    loadSshCache()
                }
                .onFailure { err -> toaster.show("清除主机指纹失败: ${err.message}") }
        }
    }

    fun probeLatency(serverIds: List<String> = emptyList()) {
        if (_state.value.probingLatency) return
        val ticket = epoch.get()
        _state.update { it.copy(probingLatency = true) }
        scope.launch {
            val res = core.call<List<ServerLatencyResult>>(
                "probeServersLatency",
                rpc("serverIds" to serverIds)
            )
            if (ticket != epoch.get()) return@launch
            res.onSuccess { list ->
                val byId = list.associateBy { it.serverId }
                _state.update { st ->
                    st.copy(
                        latencies = st.latencies + byId,
                        probingLatency = false
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(probingLatency = false) }
                toaster.show("测速失败: ${err.message}")
            }
        }
    }
}
