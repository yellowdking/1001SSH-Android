package com.gravityssh.app.features.tools

import com.gravityssh.app.core.BuiltinTemplate
import com.gravityssh.app.core.CommandRecord
import com.gravityssh.app.core.CommandShortcut
import com.gravityssh.app.core.CoreBridgeClient
import com.gravityssh.app.core.CoreEvent
import com.gravityssh.app.core.PresetLoadResult
import com.gravityssh.app.core.VaultAware
import com.gravityssh.app.core.call
import com.gravityssh.app.core.callUnit
import com.gravityssh.app.core.payloadOf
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
import kotlinx.coroutines.launch

data class ToolsUiState(
    val shortcuts: List<CommandShortcut> = emptyList(),
    val templates: List<BuiltinTemplate> = emptyList(),
    val history: List<CommandRecord> = emptyList(),
    val loading: Boolean = false
)

private const val HISTORY_LIMIT = 200
private const val HISTORY_DEBOUNCE_MS = 300L

class ToolsStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster
) : VaultAware {

    private val _state = MutableStateFlow(ToolsUiState())
    val state: StateFlow<ToolsUiState> = _state.asStateFlow()

    private var historyJob: Job? = null
    private var historyServerId: String = ""

    init {
        scope.launch {
            core.events.collect { ev ->
                if (ev is CoreEvent.HistoryUpdated) scheduleHistoryRefresh()
            }
        }
    }

    override fun onVaultUnlocked() {
        refresh()
    }

    override fun onVaultLocked() {
        historyJob?.cancel()
        historyJob = null
        historyServerId = ""
        _state.value = ToolsUiState()
    }

    fun showToast(message: String) {
        toaster.show(message)
    }

    fun refresh() {
        scope.launch {
            _state.update { it.copy(loading = true) }
            loadShortcuts()
            loadTemplates()
            loadHistory(historyServerId, silent = true)
            _state.update { it.copy(loading = false) }
        }
    }

    private fun scheduleHistoryRefresh() {
        historyJob?.cancel()
        historyJob = scope.launch {
            delay(HISTORY_DEBOUNCE_MS)
            loadHistory(historyServerId, silent = true)
        }
    }

    private suspend fun loadShortcuts() {
        runCatchingNonCancel { core.call<List<CommandShortcut>>("listShortcuts").getOrThrow() }
            .onSuccess { list -> _state.update { it.copy(shortcuts = list) } }
            .onFailure { toaster.show("加载失败: ${it.userMessage()}") }
    }

    private suspend fun loadTemplates() {
        runCatchingNonCancel { core.call<List<BuiltinTemplate>>("listOpsTemplates").getOrThrow() }
            .onSuccess { list -> _state.update { it.copy(templates = list) } }
            .onFailure { toaster.show("加载失败: ${it.userMessage()}") }
    }

    private suspend fun loadHistory(serverId: String, silent: Boolean) {
        val payload = rpc("serverId" to serverId, "limit" to HISTORY_LIMIT)
        runCatchingNonCancel { core.call<List<CommandRecord>>("listCommandHistory", payload).getOrThrow() }
            .onSuccess { list -> _state.update { it.copy(history = list) } }
            .onFailure { if (!silent) toaster.show("加载失败: ${it.userMessage()}") }
    }

    fun refreshHistory(serverId: String = "") {
        historyServerId = serverId
        scope.launch { loadHistory(serverId, silent = false) }
    }

    // ---- shortcuts ----

    fun saveShortcut(sc: CommandShortcut) {
        scope.launch {
            val payload = rpc(
                "id" to sc.id,
                "name" to sc.name,
                "command" to sc.command,
                "description" to sc.description,
                "category" to sc.category,
                "autoExecute" to sc.autoExecute,
                "pinned" to sc.pinned,
                "useCount" to sc.useCount
            )
            runCatchingNonCancel { core.call<CommandShortcut>("saveShortcut", payload).getOrThrow() }
                .onSuccess { saved ->
                    _state.update { s ->
                        val exists = s.shortcuts.any { it.id == saved.id }
                        s.copy(
                            shortcuts = if (exists) s.shortcuts.map { if (it.id == saved.id) saved else it }
                            else s.shortcuts + saved
                        )
                    }
                    toaster.show("已保存快捷命令 ${saved.name}")
                }
                .onFailure { toaster.show("保存失败: ${it.userMessage()}") }
        }
    }

    fun deleteShortcut(id: String) {
        scope.launch {
            runCatchingNonCancel { core.callUnit("deleteShortcut", rpc("id" to id)).getOrThrow() }
                .onSuccess {
                    _state.update { s -> s.copy(shortcuts = s.shortcuts.filterNot { it.id == id }) }
                    toaster.show("已删除快捷命令")
                }
                .onFailure { toaster.show("删除失败: ${it.userMessage()}") }
        }
    }

    fun refreshShortcuts() {
        scope.launch { loadShortcuts() }
    }

    fun runShortcut(sessionId: String, shortcutId: String, execute: Boolean) {
        scope.launch {
            val payload = rpc("sessionId" to sessionId, "shortcutId" to shortcutId, "execute" to execute)
            runCatchingNonCancel { core.callUnit("runShortcut", payload).getOrThrow() }
                .onSuccess { loadShortcuts() }
                .onFailure { toaster.show(it.userMessage("执行失败")) }
        }
    }

    /** Writes raw [command] text to the PTY; multi-line text is only allowed when [execute]. */
    fun runCommand(sessionId: String, command: String, execute: Boolean): Boolean {
        if (sessionId.isBlank()) {
            toaster.show("请先连接一台 SSH 主机再执行命令")
            return false
        }
        val text = command.replace("\r\n", "\n").replace('\r', '\n').trim('\n')
        if (text.isBlank()) return false
        if (!execute && text.contains('\n')) {
            toaster.show("仅支持单行命令")
            return false
        }
        val wire = if (execute) text.replace("\n", "\r") + "\r" else text
        val bytes = wire.toByteArray(Charsets.UTF_8)
        scope.launch { core.writeInput(sessionId, bytes) }
        return true
    }

    // ---- templates ----

    fun saveTemplate(tpl: BuiltinTemplate) {
        scope.launch {
            runCatchingNonCancel {
                core.call<BuiltinTemplate>("saveOpsTemplate", payloadOf(tpl)).getOrThrow()
            }.onSuccess { saved ->
                _state.update { s ->
                    val exists = s.templates.any { it.id == saved.id }
                    s.copy(
                        templates = if (exists) s.templates.map { if (it.id == saved.id) saved else it }
                        else s.templates + saved
                    )
                }
                toaster.show("已保存运维模板 ${saved.name}")
            }.onFailure { toaster.show("保存失败: ${it.userMessage()}") }
        }
    }

    fun deleteTemplate(id: String) {
        scope.launch {
            runCatchingNonCancel { core.callUnit("deleteOpsTemplate", rpc("id" to id)).getOrThrow() }
                .onSuccess {
                    _state.update { s -> s.copy(templates = s.templates.filterNot { it.id == id }) }
                    toaster.show("已删除运维模板")
                }
                .onFailure { toaster.show("删除失败: ${it.userMessage()}") }
        }
    }

    fun loadPresetTemplates() {
        scope.launch {
            runCatchingNonCancel { core.call<PresetLoadResult>("loadPresetTemplates").getOrThrow() }
                .onSuccess { res ->
                    toaster.show("预置模板加载完成：新增 ${res.added} 项，跳过 ${res.skipped} 项")
                    loadTemplates()
                }
                .onFailure { toaster.show("加载失败: ${it.userMessage()}") }
        }
    }

    // ---- history ----

    fun clearHistory(serverId: String = "") {
        scope.launch {
            runCatchingNonCancel {
                core.callUnit("clearHistory", rpc("serverId" to serverId)).getOrThrow()
            }.onSuccess {
                toaster.show("已清空命令历史")
                if (serverId.isBlank()) _state.update { it.copy(history = emptyList()) }
                else loadHistory(historyServerId, silent = true)
            }.onFailure { toaster.show("清空失败: ${it.userMessage()}") }
        }
    }

    fun deleteHistory(id: String) {
        scope.launch {
            runCatchingNonCancel { core.callUnit("deleteHistoryEntry", rpc("id" to id)).getOrThrow() }
                .onSuccess { _state.update { s -> s.copy(history = s.history.filterNot { it.id == id }) } }
                .onFailure { toaster.show("删除失败: ${it.userMessage()}") }
        }
    }
}
