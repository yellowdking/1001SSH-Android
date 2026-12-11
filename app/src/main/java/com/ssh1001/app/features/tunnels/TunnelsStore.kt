package com.ssh1001.app.features.tunnels

import com.ssh1001.app.core.CoreBridgeClient
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.TunnelRule
import com.ssh1001.app.core.TunnelStatusValue
import com.ssh1001.app.core.TunnelView
import com.ssh1001.app.core.VaultAware
import com.ssh1001.app.core.call
import com.ssh1001.app.core.callUnit
import com.ssh1001.app.core.payloadOf
import com.ssh1001.app.core.rpc
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

data class TunnelsUiState(
    val tunnels: List<TunnelView> = emptyList(),
    val loading: Boolean = false,
    val busyIds: Set<String> = emptySet()
)

class TunnelsStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster
) : VaultAware {
    private val _state = MutableStateFlow(TunnelsUiState())
    val state: StateFlow<TunnelsUiState> = _state.asStateFlow()

    val runningCount: StateFlow<Int> = _state
        .map { st -> st.tunnels.count { it.status == TunnelStatusValue.RUNNING } }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, 0)

    private val epoch = AtomicInteger(0)

    @Volatile
    private var unlocked = false

    init {
        scope.launch {
            core.events.collect { ev ->
                when (ev) {
                    is CoreEvent.TunnelStatus -> if (unlocked) {
                        upsertTunnel(ev.tunnel)
                    }
                    CoreEvent.VaultLocked -> onVaultLocked()
                    else -> Unit
                }
            }
        }
    }

    override fun onVaultUnlocked() {
        unlocked = true
        refresh()
    }

    override fun onVaultLocked() {
        unlocked = false
        epoch.incrementAndGet()
        _state.value = TunnelsUiState()
    }

    fun refresh(serverId: String = "") {
        val ticket = epoch.get()
        _state.update { it.copy(loading = true) }
        scope.launch {
            val res = core.call<List<TunnelView>>("listTunnels", rpc("serverId" to serverId))
            if (ticket != epoch.get()) return@launch
            res.onSuccess { list ->
                _state.update { it.copy(tunnels = list, loading = false) }
            }.onFailure { err ->
                _state.update { it.copy(loading = false) }
                toaster.show("读取隧道失败: ${err.message}")
            }
        }
    }

    fun saveTunnel(rule: TunnelRule, onResult: (Boolean) -> Unit = {}) {
        val ticket = epoch.get()
        scope.launch {
            val res = core.call<TunnelView>("saveTunnel", payloadOf(rule))
            if (ticket == epoch.get()) {
                res.onSuccess { saved ->
                    upsertTunnel(saved)
                    toaster.show("已保存隧道")
                }.onFailure { err ->
                    toaster.show("保存失败: ${err.message}")
                }
            }
            onResult(res.isSuccess)
        }
    }

    fun deleteTunnel(id: String) {
        val ticket = epoch.get()
        scope.launch {
            core.callUnit("deleteTunnel", rpc("id" to id))
                .onSuccess {
                    if (ticket == epoch.get()) {
                        _state.update { st -> st.copy(tunnels = st.tunnels.filterNot { it.id == id }, busyIds = st.busyIds - id) }
                    }
                    toaster.show("已删除隧道")
                }
                .onFailure { err -> toaster.show("删除失败: ${err.message}") }
        }
    }

    fun startTunnel(id: String) {
        val ticket = epoch.get()
        _state.update { it.copy(busyIds = it.busyIds + id) }
        scope.launch {
            val res = core.call<TunnelView>("startTunnel", rpc("id" to id))
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(busyIds = it.busyIds - id) }
            res.onSuccess { view ->
                upsertTunnel(view)
                toaster.show("已启动")
            }.onFailure { err ->
                toaster.show("启动失败: ${err.message}")
                refresh()
            }
        }
    }

    fun stopTunnel(id: String) {
        val ticket = epoch.get()
        _state.update { it.copy(busyIds = it.busyIds + id) }
        scope.launch {
            val res = core.callUnit("stopTunnel", rpc("id" to id))
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(busyIds = it.busyIds - id) }
            res.onSuccess {
                _state.update { st ->
                    st.copy(
                        tunnels = st.tunnels.map { t ->
                            if (t.id == id) t.copy(status = TunnelStatusValue.STOPPED, activeConns = 0) else t
                        }
                    )
                }
                toaster.show("已停止")
            }.onFailure { err ->
                toaster.show("停止失败: ${err.message}")
            }
        }
    }

    fun toggleTunnel(tunnel: TunnelView) {
        if (tunnel.id in _state.value.busyIds) return
        if (tunnel.status == TunnelStatusValue.RUNNING) {
            stopTunnel(tunnel.id)
        } else {
            startTunnel(tunnel.id)
        }
    }

    fun stopAll() {
        val ticket = epoch.get()
        val runningIds = _state.value.tunnels
            .filter { it.status == TunnelStatusValue.RUNNING }
            .map { it.id }
            .filter { it.isNotBlank() }
        if (runningIds.isEmpty()) return
        _state.update { st ->
            st.copy(
                tunnels = st.tunnels.map { t ->
                    if (t.id in runningIds) t.copy(status = TunnelStatusValue.STOPPED, activeConns = 0) else t
                },
                busyIds = st.busyIds - runningIds.toSet()
            )
        }
        scope.launch {
            runningIds.forEach { id ->
                if (ticket == epoch.get()) {
                    core.callUnit("stopTunnel", rpc("id" to id))
                }
            }
        }
    }

    fun showToast(message: String) = toaster.show(message)

    private fun upsertTunnel(view: TunnelView) {
        if (view.id.isBlank()) return
        _state.update { st ->
            val idx = st.tunnels.indexOfFirst { it.id == view.id }
            val next = if (idx >= 0) {
                st.tunnels.toMutableList().apply { set(idx, view) }
            } else {
                st.tunnels + view
            }
            st.copy(tunnels = next)
        }
    }
}
