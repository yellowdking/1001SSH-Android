package com.gravityssh.app.features.diagnostics

import com.gravityssh.app.core.CoreBridgeClient
import com.gravityssh.app.core.DiagnosticSummary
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

data class DiagnosticsUiState(
    val summary: DiagnosticSummary = DiagnosticSummary(),
    val loading: Boolean = false
)

internal fun diagnosticsStatusLine(total: Long, errors: Int): String = "记录 $total · 异常 $errors"

/** Redacted in-memory blackbox of the Go core (getDiagnostics / exportDiagnostics / clearDiagnostics). */
class DiagnosticsStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster
) {
    private val _state = MutableStateFlow(DiagnosticsUiState())
    val state: StateFlow<DiagnosticsUiState> = _state.asStateFlow()

    fun refresh() {
        scope.launch {
            _state.update { it.copy(loading = true) }
            core.call<DiagnosticSummary>("getDiagnostics", rpc("limit" to VISIBLE_LIMIT))
                .onSuccess { s -> _state.update { it.copy(summary = s, loading = false) } }
                .onFailure { e ->
                    _state.update { it.copy(loading = false) }
                    toaster.show(e.message ?: "刷新失败")
                }
        }
    }

    /** Exports the redacted text blackbox and hands it to [onText] (clipboard). */
    fun copy(onText: (String) -> Unit) {
        scope.launch {
            core.call<String>("exportDiagnostics", rpc("limit" to EXPORT_LIMIT))
                .onSuccess { text ->
                    onText(text)
                    toaster.show("已复制")
                }
                .onFailure { e -> toaster.show(e.message ?: "复制失败") }
        }
    }

    fun clear() {
        scope.launch {
            core.callUnit("clearDiagnostics")
                .onSuccess { _state.value = DiagnosticsUiState() }
                .onFailure { e -> toaster.show(e.message ?: "清空失败") }
        }
    }

    companion object {
        const val VISIBLE_LIMIT = 30
        const val EXPORT_LIMIT = 200
    }
}
