package com.gravityssh.app.features.snapshots

import com.gravityssh.app.core.CoreBridgeClient
import com.gravityssh.app.core.VaultAware
import com.gravityssh.app.core.VaultSnapshotInfo
import com.gravityssh.app.core.call
import com.gravityssh.app.core.callUnit
import com.gravityssh.app.core.rpc
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

data class SnapshotsUiState(
    val snapshots: List<VaultSnapshotInfo> = emptyList(),
    val loading: Boolean = false,
    val busy: Boolean = false
)

class SnapshotsStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster
) : VaultAware {
    private val _state = MutableStateFlow(SnapshotsUiState())
    val state: StateFlow<SnapshotsUiState> = _state.asStateFlow()

    /** Invoked after a snapshot is restored so AppGraph refreshes hosts/keys/tools/tunnels/settings/sync. */
    var onRestored: (() -> Unit)? = null

    private val epoch = AtomicInteger(0)

    override fun onVaultUnlocked() {
        refresh()
    }

    override fun onVaultLocked() {
        epoch.incrementAndGet()
        _state.value = SnapshotsUiState()
    }

    fun refresh() {
        val ticket = epoch.get()
        _state.update { it.copy(loading = true) }
        scope.launch {
            val res = core.call<List<VaultSnapshotInfo>>("listVaultSnapshots")
            if (ticket != epoch.get()) return@launch
            res.onSuccess { list ->
                _state.update { it.copy(snapshots = list, loading = false) }
            }.onFailure {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    fun createSnapshot(reason: String = "手动快照") {
        if (_state.value.busy) return
        val ticket = epoch.get()
        _state.update { it.copy(busy = true) }
        scope.launch {
            val res = core.call<VaultSnapshotInfo>("createVaultSnapshot", rpc("reason" to reason))
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(busy = false) }
            res.onSuccess {
                toaster.show("已创建快照")
                refresh()
            }.onFailure { err ->
                toaster.show("创建快照失败: ${err.message}")
            }
        }
    }

    fun restoreSnapshot(id: String) {
        if (id.isBlank() || _state.value.busy) return
        val ticket = epoch.get()
        _state.update { it.copy(busy = true) }
        scope.launch {
            val res = core.call<VaultSnapshotInfo>("restoreVaultSnapshot", rpc("id" to id))
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(busy = false) }
            res.onSuccess {
                onRestored?.invoke()
                refresh()
                toaster.show("已恢复快照")
            }.onFailure { err ->
                toaster.show("恢复快照失败: ${err.message}")
            }
        }
    }

    fun deleteSnapshot(id: String) {
        if (id.isBlank() || _state.value.busy) return
        val ticket = epoch.get()
        _state.update { it.copy(busy = true) }
        scope.launch {
            val res = core.callUnit("deleteVaultSnapshot", rpc("id" to id))
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(busy = false) }
            res.onSuccess {
                _state.update { st -> st.copy(snapshots = st.snapshots.filterNot { it.id == id }) }
                toaster.show("已删除快照")
            }.onFailure { err ->
                toaster.show("删除快照失败: ${err.message}")
            }
        }
    }
}
