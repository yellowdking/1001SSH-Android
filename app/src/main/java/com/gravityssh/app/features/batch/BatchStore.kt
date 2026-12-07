package com.gravityssh.app.features.batch

import com.gravityssh.app.core.BatchExecRequest
import com.gravityssh.app.core.BatchExecResult
import com.gravityssh.app.core.CoreBridgeClient
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.core.VaultAware
import com.gravityssh.app.core.call
import com.gravityssh.app.core.payloadOf
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

data class BatchUiState(
    val selectedServerIds: Set<String> = emptySet(),
    val selectedGroup: String = "",
    val command: String = "",
    val running: Boolean = false,
    val results: List<BatchExecResult> = emptyList()
)

class BatchStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster
) : VaultAware {
    private val _state = MutableStateFlow(BatchUiState())
    val state: StateFlow<BatchUiState> = _state.asStateFlow()

    private val epoch = AtomicInteger(0)
    private var execJob: Job? = null

    override fun onVaultUnlocked() {}

    override fun onVaultLocked() {
        epoch.incrementAndGet()
        execJob?.cancel()
        execJob = null
        _state.value = BatchUiState()
    }

    fun toggleServer(serverId: String) {
        if (serverId.isBlank()) return
        _state.update { st ->
            val next = if (serverId in st.selectedServerIds) {
                st.selectedServerIds - serverId
            } else {
                st.selectedServerIds + serverId
            }
            st.copy(selectedServerIds = next)
        }
    }

    fun selectAll(servers: List<ServerView>) {
        val visible = filterServersByGroup(servers, _state.value.selectedGroup)
        _state.update { st ->
            st.copy(selectedServerIds = st.selectedServerIds + visible.map { it.id })
        }
    }

    fun clearSelection() {
        _state.update { it.copy(selectedServerIds = emptySet()) }
    }

    fun setGroup(group: String) {
        _state.update { it.copy(selectedGroup = group) }
    }

    fun setCommand(command: String) {
        _state.update { it.copy(command = command) }
    }

    fun clearResults() {
        _state.update { it.copy(results = emptyList()) }
    }

    fun execute(timeoutSec: Int = 30) {
        val snap = _state.value
        if (snap.running) return
        val cmd = snap.command.trim()
        if (snap.selectedServerIds.isEmpty() && snap.selectedGroup.isBlank()) {
            toaster.show("请选择主机")
            return
        }
        if (cmd.isEmpty()) {
            toaster.show("请输入命令")
            return
        }
        val ticket = epoch.get()
        _state.update { it.copy(running = true, results = emptyList()) }
        execJob?.cancel()
        execJob = scope.launch {
            val req = BatchExecRequest(
                serverIds = snap.selectedServerIds.toList(),
                group = if (snap.selectedServerIds.isEmpty()) snap.selectedGroup else "",
                command = cmd,
                timeoutSec = timeoutSec
            )
            val res = core.call<List<BatchExecResult>>("batchExecServers", payloadOf(req))
            if (ticket != epoch.get()) return@launch
            res.onSuccess { list ->
                _state.update { it.copy(running = false, results = list) }
                val okCount = list.count { it.ok }
                toaster.show("完成 $okCount/${list.size}")
            }.onFailure { err ->
                _state.update { it.copy(running = false) }
                toaster.show("执行失败: ${err.message}")
            }
        }
    }

    fun showToast(message: String) = toaster.show(message)

    companion object {
        internal fun filterServersByGroup(servers: List<ServerView>, group: String): List<ServerView> {
            if (group.isBlank()) return servers
            return servers.filter { (it.group.ifBlank { "默认分组" }) == group }
        }
    }
}
