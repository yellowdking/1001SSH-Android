package com.gravityssh.app.features.ops

import com.gravityssh.app.core.CoreBridgeClient
import com.gravityssh.app.core.OpsSnapshot
import com.gravityssh.app.core.VaultAware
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

data class OpsUiState(
    val snapshots: Map<String, OpsSnapshot> = emptyMap(),
    val loadingSessions: Set<String> = emptySet(),
    val actionBusy: Boolean = false,
    val logsTitle: String? = null,
    val logsContent: String? = null,
    val logsLoading: Boolean = false
)

class OpsStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster
) : VaultAware {
    private val _state = MutableStateFlow(OpsUiState())
    val state: StateFlow<OpsUiState> = _state.asStateFlow()

    private val epoch = AtomicInteger(0)

    override fun onVaultUnlocked() {}

    override fun onVaultLocked() {
        epoch.incrementAndGet()
        _state.value = OpsUiState()
    }

    fun inspect(sessionId: String, section: String = "all") {
        if (sessionId.isBlank()) return
        val ticket = epoch.get()
        _state.update { it.copy(loadingSessions = it.loadingSessions + sessionId) }
        scope.launch {
            val res = core.call<OpsSnapshot>(
                "opsInspect",
                rpc("sessionId" to sessionId, "section" to section)
            )
            if (ticket != epoch.get()) return@launch
            res.onSuccess { snap ->
                _state.update { st ->
                    val prev = st.snapshots[sessionId]
                    val merged = when (section) {
                        "ports" -> (prev ?: snap).copy(ports = snap.ports, collectedAt = snap.collectedAt)
                        "processes" -> (prev ?: snap).copy(processes = snap.processes, collectedAt = snap.collectedAt)
                        "docker" -> (prev ?: snap).copy(
                            containers = snap.containers,
                            dockerAvailable = snap.dockerAvailable,
                            collectedAt = snap.collectedAt
                        )
                        else -> snap
                    }
                    st.copy(
                        snapshots = st.snapshots + (sessionId to merged),
                        loadingSessions = st.loadingSessions - sessionId
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(loadingSessions = it.loadingSessions - sessionId) }
                toaster.show("读取运维信息失败: ${err.message}")
            }
        }
    }

    fun killProcess(sessionId: String, pid: Int, force: Boolean = false, onDone: (Boolean) -> Unit = {}) {
        if (sessionId.isBlank() || pid <= 1) return
        val ticket = epoch.get()
        _state.update { it.copy(actionBusy = true) }
        scope.launch {
            val res = core.callUnit(
                "opsKillProcess",
                rpc("sessionId" to sessionId, "pid" to pid, "force" to force)
            )
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(actionBusy = false) }
            res.onSuccess {
                toaster.show("已结束进程 $pid")
                inspect(sessionId, "processes")
            }.onFailure { err ->
                toaster.show("结束进程失败: ${err.message}")
            }
            onDone(res.isSuccess)
        }
    }

    fun dockerAction(sessionId: String, containerId: String, action: String, onDone: (Boolean) -> Unit = {}) {
        if (sessionId.isBlank() || containerId.isBlank()) return
        val ticket = epoch.get()
        _state.update { it.copy(actionBusy = true) }
        scope.launch {
            val res = core.callUnit(
                "opsDockerAction",
                rpc("sessionId" to sessionId, "containerId" to containerId, "action" to action)
            )
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(actionBusy = false) }
            res.onSuccess {
                toaster.show("操作完成")
                inspect(sessionId, "docker")
            }.onFailure { err ->
                toaster.show("操作失败: ${err.message}")
            }
            onDone(res.isSuccess)
        }
    }

    fun loadDockerLogs(sessionId: String, containerId: String, containerName: String = containerId, tail: Int = 120) {
        if (sessionId.isBlank() || containerId.isBlank()) return
        val ticket = epoch.get()
        _state.update {
            it.copy(
                logsTitle = containerName.ifBlank { containerId },
                logsContent = null,
                logsLoading = true
            )
        }
        scope.launch {
            val res = core.call<String>(
                "opsDockerLogs",
                rpc("sessionId" to sessionId, "containerId" to containerId, "tail" to tail)
            )
            if (ticket != epoch.get()) return@launch
            res.onSuccess { logs ->
                _state.update { it.copy(logsContent = logs, logsLoading = false) }
            }.onFailure { err ->
                _state.update { it.copy(logsTitle = null, logsContent = null, logsLoading = false) }
                toaster.show("读取日志失败: ${err.message}")
            }
        }
    }

    fun dismissLogs() {
        _state.update { it.copy(logsTitle = null, logsContent = null, logsLoading = false) }
    }

    fun toast(message: String) = toaster.show(message)
}
