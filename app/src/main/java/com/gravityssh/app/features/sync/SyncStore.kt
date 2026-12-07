package com.gravityssh.app.features.sync

import com.gravityssh.app.core.CoreBridgeClient
import com.gravityssh.app.core.CoreEvent
import com.gravityssh.app.core.SyncDirectSendResult
import com.gravityssh.app.core.SyncFlowSession
import com.gravityssh.app.core.SyncFlowStatus
import com.gravityssh.app.core.SyncImportSummary
import com.gravityssh.app.core.SyncInboxItem
import com.gravityssh.app.core.SyncOverview
import com.gravityssh.app.core.SyncPingInfo
import com.gravityssh.app.core.SyncReceivePreview
import com.gravityssh.app.core.SyncRelayStatus
import com.gravityssh.app.core.VaultAware
import com.gravityssh.app.core.call
import com.gravityssh.app.core.callUnit
import com.gravityssh.app.core.rpc
import com.gravityssh.app.shared.Toaster
import com.gravityssh.app.shared.runCatchingNonCancel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

enum class SyncFlowStage {
    IDLE,
    WAITING_PEER,
    AWAITING_SAS_INPUT,
    AWAITING_SAS_CONFIRM,
    TRANSFERRING,
    READY_PREVIEW,
    COMPLETED,
    ERROR
}

/** Maps Go `SyncFlowStatus.state` strings to UI stages (`cancelled` / unknown -> IDLE). */
internal fun mapSyncFlowStage(state: String): SyncFlowStage = when (state) {
    "waiting_peer" -> SyncFlowStage.WAITING_PEER
    "awaiting_sas_input" -> SyncFlowStage.AWAITING_SAS_INPUT
    "awaiting_sas_confirm" -> SyncFlowStage.AWAITING_SAS_CONFIRM
    "transferring" -> SyncFlowStage.TRANSFERRING
    "ready_preview" -> SyncFlowStage.READY_PREVIEW
    "completed" -> SyncFlowStage.COMPLETED
    "error" -> SyncFlowStage.ERROR
    else -> SyncFlowStage.IDLE
}

data class SyncUiState(
    val localDeviceId: String = "",
    val localDeviceLabel: String = "",
    val relay: SyncRelayStatus = SyncRelayStatus(),
    val pairedDevices: List<com.gravityssh.app.core.SyncPairedDevice> = emptyList(),
    val serverCount: Int = 0,
    val keyCount: Int = 0,
    val shortcutCount: Int = 0,
    val templateCount: Int = 0,
    val tunnelCount: Int = 0,
    val inboxItems: List<SyncInboxItem> = emptyList(),
    val isRefreshingInbox: Boolean = false,
    val flowStage: SyncFlowStage = SyncFlowStage.IDLE,
    val flowSessionId: String = "",
    val flowPurpose: String = "",
    val flowRole: String = "",
    val flowMode: Int = 1,
    val pairUri: String = "",
    val roomCode: String = "",
    val expiresAtEpochSec: Long = 0L,
    val sasCode: String = "",
    val sasAttemptsRemaining: Int = 3,
    val bytesDone: Long = 0L,
    val bytesTotal: Long = 0L,
    val suggestPipeDeviceId: String? = null,
    val pendingPreview: SyncReceivePreview? = null,
    val pendingInboxItemId: String? = null,
    val statusMessage: String = "",
    val errorMessage: String? = null,
    val pingResult: SyncPingInfo? = null,
    val isPinging: Boolean = false,
    val actionBusy: Boolean = false,
    val lastSummary: SyncImportSummary? = null
)

private fun SyncUiState.withFlowReset(): SyncUiState = copy(
    flowStage = SyncFlowStage.IDLE,
    flowSessionId = "",
    flowPurpose = "",
    flowRole = "",
    flowMode = 1,
    pairUri = "",
    roomCode = "",
    expiresAtEpochSec = 0L,
    sasCode = "",
    sasAttemptsRemaining = 3,
    bytesDone = 0L,
    bytesTotal = 0L,
    statusMessage = "",
    errorMessage = null
)

private fun isTerminalStage(stage: SyncFlowStage): Boolean =
    stage == SyncFlowStage.IDLE || stage == SyncFlowStage.COMPLETED || stage == SyncFlowStage.ERROR

class SyncStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster
) : VaultAware {

    private val _state = MutableStateFlow(SyncUiState())
    val state: StateFlow<SyncUiState> = _state.asStateFlow()

    /** Invoked after an import changed vault data (hosts/keys/shortcuts/templates); wired by AppGraph. */
    var onDataImported: (() -> Unit)? = null

    private val busy = AtomicBoolean(false)

    @Volatile
    private var unlocked = false

    @Volatile
    private var foreground = true

    init {
        scope.launch {
            core.events.collect { event ->
                when (event) {
                    is CoreEvent.SyncFlow -> applyFlowStatus(event.status)
                    is CoreEvent.SyncInbox -> if (unlocked) {
                        _state.update { it.copy(inboxItems = event.items) }
                    }
                    is CoreEvent.VaultLocked -> onVaultLocked()
                    else -> Unit
                }
            }
        }
    }

    // ---- lifecycle ----

    override fun onVaultUnlocked() {
        unlocked = true
        refreshOverview()
        refreshInbox(silent = true)
        if (foreground) startInboxWatch()
    }

    override fun onVaultLocked() {
        unlocked = false
        busy.set(false)
        _state.value = SyncUiState()
    }

    fun onAppForeground() {
        foreground = true
        if (unlocked) startInboxWatch()
    }

    fun onAppBackground() {
        foreground = false
        if (unlocked) {
            scope.launch { runCatchingNonCancel { core.callUnit("stopWatchSyncInbox") } }
        }
    }

    private fun startInboxWatch() {
        scope.launch { runCatchingNonCancel { core.callUnit("startWatchSyncInbox") } }
    }

    private fun restartInboxWatch() {
        if (unlocked && foreground) {
            scope.launch { runCatchingNonCancel { core.callUnit("restartWatchSyncInbox") } }
        }
    }

    fun showToast(message: String) = toaster.show(message)

    // ---- banners ----

    fun clearLastSummary() {
        _state.update { it.copy(lastSummary = null) }
    }

    fun clearTransientBanners() {
        _state.update { cur ->
            if (cur.flowStage == SyncFlowStage.COMPLETED || cur.flowStage == SyncFlowStage.ERROR) {
                cur.withFlowReset()
            } else {
                cur.copy(errorMessage = null, statusMessage = "")
            }
        }
    }

    // ---- overview / relay ----

    fun refreshOverview() {
        scope.launch {
            core.call<SyncOverview>("getSyncOverview").onSuccess { ov ->
                if (unlocked) applyOverview(ov)
            }
        }
    }

    private fun applyOverview(ov: SyncOverview) {
        _state.update {
            it.copy(
                localDeviceId = ov.localDeviceId,
                localDeviceLabel = ov.localDeviceLabel,
                relay = ov.relay,
                pairedDevices = ov.pairedDevices,
                serverCount = ov.serverCount,
                keyCount = ov.keyCount,
                shortcutCount = ov.shortcutCount,
                templateCount = ov.templateCount,
                tunnelCount = ov.tunnelCount
            )
        }
    }

    fun saveCustomRelay(rawUri: String, onResult: (Result<SyncRelayStatus>) -> Unit = {}) {
        val trimmed = normalizeSyncInput(rawUri)
        scope.launch {
            val res = core.call<SyncRelayStatus>("setCustomSyncRelay", rpc("rawUri" to trimmed))
            res.onSuccess { status ->
                _state.update { it.copy(relay = status, pingResult = null, inboxItems = emptyList()) }
                when (status.mode) {
                    "custom" -> {
                        val safeDisplay = redactUri(status.endpoint)
                            .substringBefore('#')
                            .ifBlank { status.redactedUri.substringBefore('#') }
                        showToast("已保存自定义中继: $safeDisplay")
                    }
                    "default" -> showToast("已恢复官方默认中继")
                    else -> showToast("已清除自定义中继")
                }
                refreshOverview()
                refreshInbox(silent = true)
                restartInboxWatch()
            }.onFailure { err ->
                showToast((err.message ?: "中继地址无效").substringBefore('#'))
            }
            onResult(res)
        }
    }

    fun unlockOfficialRelay(code: String, onResult: (Result<Unit>) -> Unit = {}) {
        val trimmed = code.trim()
        scope.launch {
            val res = core.call<SyncRelayStatus>("unlockOfficialSyncRelay", rpc("code" to trimmed))
            res.onSuccess { status ->
                _state.update { it.copy(relay = status, pingResult = null, inboxItems = emptyList()) }
                showToast("已启用官方默认中继")
                refreshOverview()
                refreshInbox(silent = true)
                restartInboxWatch()
            }
            onResult(res.map { })
        }
    }

    fun testRelay(rawUri: String = "", onResult: (Result<SyncPingInfo>) -> Unit = {}) {
        val normalized = normalizeSyncInput(rawUri)
        _state.update { it.copy(isPinging = true) }
        scope.launch {
            val res = core.call<SyncPingInfo>("testSyncRelay", rpc("rawUri" to normalized))
            _state.update { cur ->
                cur.copy(
                    isPinging = false,
                    pingResult = res.getOrNull()
                )
            }
            onResult(res)
        }
    }

    fun updateDeviceLabel(label: String, onResult: (Result<Unit>) -> Unit = {}) {
        val trimmed = label.trim()
        scope.launch {
            val res = core.callUnit("setSyncDeviceLabel", rpc("label" to trimmed))
            res.onSuccess {
                _state.update { it.copy(localDeviceLabel = trimmed) }
                showToast("已更新本机同步名称")
            }.onFailure { showToast(it.message ?: "更新设备名称失败") }
            onResult(res)
        }
    }

    // ---- inbox ----

    fun refreshInbox(silent: Boolean = false, onResult: (Result<List<SyncInboxItem>>) -> Unit = {}) {
        _state.update { it.copy(isRefreshingInbox = true) }
        scope.launch {
            val res = core.call<List<SyncInboxItem>>("listSyncInbox")
            _state.update { cur ->
                val items = res.getOrNull()
                if (items != null && unlocked) {
                    cur.copy(isRefreshingInbox = false, inboxItems = items)
                } else {
                    cur.copy(isRefreshingInbox = false)
                }
            }
            if (!silent) res.onFailure { showToast(it.message ?: "刷新收件箱失败") }
            onResult(res)
        }
    }

    private fun launchBusy(block: suspend () -> Unit) {
        if (!busy.compareAndSet(false, true)) return
        _state.update { it.copy(actionBusy = true) }
        scope.launch {
            try {
                block()
            } finally {
                busy.set(false)
                _state.update { it.copy(actionBusy = false, pendingInboxItemId = null) }
            }
        }
    }

    fun applyInboxItem(
        itemId: String,
        importMode: String,
        onResult: (Result<SyncImportSummary>) -> Unit = {}
    ) {
        launchBusy {
            _state.update { it.copy(pendingInboxItemId = itemId) }
            val res = core.call<SyncImportSummary>(
                "applyInboxSync",
                rpc("itemId" to itemId, "importMode" to importMode)
            )
            res.onSuccess { summary ->
                _state.update { cur ->
                    cur.copy(
                        lastSummary = summary,
                        inboxItems = cur.inboxItems.filterNot { it.itemId == itemId }
                    )
                }
                showToast("导入完成")
                onDataImported?.invoke()
            }.onFailure { showToast(it.message ?: "导入失败") }
            onResult(res)
        }
    }

    fun dismissInboxItem(itemId: String, onResult: (Result<Unit>) -> Unit = {}) {
        launchBusy {
            val res = core.callUnit("dismissInboxItem", rpc("itemId" to itemId))
            res.onSuccess {
                _state.update { cur -> cur.copy(inboxItems = cur.inboxItems.filterNot { it.itemId == itemId }) }
                showToast("已删除")
            }.onFailure { showToast(it.message ?: "删除失败") }
            onResult(res)
        }
    }

    // ---- paired devices ----

    fun sendToPairedDevice(
        deviceId: String,
        deliveryMode: String = "auto",
        onResult: (Result<Unit>) -> Unit = {}
    ) {
        launchBusy {
            val res = core.call<SyncDirectSendResult>(
                "sendSyncToDevice",
                rpc("deviceId" to deviceId, "deliveryMode" to deliveryMode)
            )
            res.onSuccess { out ->
                when {
                    out.status == "pipe_offer_ready" && out.sessionId.isNotBlank() -> {
                        _state.update {
                            it.copy(
                                suggestPipeDeviceId = null,
                                flowStage = SyncFlowStage.WAITING_PEER,
                                flowSessionId = out.sessionId,
                                flowPurpose = "direct",
                                flowRole = "initiator",
                                flowMode = 0,
                                pairUri = out.pairUri,
                                roomCode = out.roomCode,
                                expiresAtEpochSec = parseRfc3339EpochSec(out.expiresAt),
                                statusMessage = out.message,
                                errorMessage = null
                            )
                        }
                    }
                    out.status == "suggest_pipe" -> {
                        if (deliveryMode == "pipe") {
                            showToast(out.message.ifBlank { "推送失败" })
                        } else {
                            _state.update { it.copy(suggestPipeDeviceId = deviceId) }
                        }
                    }
                    else -> {
                        _state.update { it.copy(suggestPipeDeviceId = null) }
                        showToast(if (deliveryMode == "pipe") "实时直传完成" else "已推送")
                    }
                }
            }.onFailure { showToast(it.message ?: "推送失败") }
            onResult(res.map { })
        }
    }

    fun revokePairedDevice(deviceId: String, onResult: (Result<Unit>) -> Unit = {}) {
        launchBusy {
            val res = core.callUnit("revokeSyncDevice", rpc("deviceId" to deviceId))
            res.onSuccess {
                showToast("已解除配对")
                refreshOverview()
            }.onFailure { showToast(it.message ?: "解除配对失败") }
            onResult(res)
        }
    }

    // ---- interactive flows ----

    fun startDeviceBindOffer(mode: Int, includeRelay: Boolean = false) {
        startFlow("startSyncDeviceBind", rpc("mode" to mode, "includeRelay" to includeRelay))
    }

    fun acceptDeviceBind(codeOrUri: String, onResult: (Boolean) -> Unit = {}) {
        val clean = normalizeSyncInput(codeOrUri)
        if (clean.isEmpty()) {
            onResult(false)
            return
        }
        startFlow("acceptSyncDeviceBind", rpc("codeOrUri" to clean), onResult)
    }

    fun startOneShotSend(mode: Int, includeRelay: Boolean = false) {
        startFlow("startSyncOneShotSend", rpc("mode" to mode, "includeRelay" to includeRelay))
    }

    fun startReceive(codeOrUri: String, onResult: (Boolean) -> Unit = {}) {
        val clean = normalizeSyncInput(codeOrUri)
        if (clean.isEmpty()) {
            onResult(false)
            return
        }
        startFlow("startSyncReceive", rpc("codeOrUri" to clean), onResult)
    }

    private fun startFlow(
        method: String,
        payload: kotlinx.serialization.json.JsonElement,
        onResult: (Boolean) -> Unit = {}
    ) {
        _state.update { it.copy(lastSummary = null, errorMessage = null) }
        scope.launch {
            val res = core.call<SyncFlowSession>(method, payload)
            res.onSuccess { session ->
                applySession(session)
            }.onFailure { err ->
                val msg = (err.message ?: "同步失败").substringBefore('#')
                _state.update { it.copy(errorMessage = msg) }
            }
            onResult(res.isSuccess)
        }
    }

    fun submitSasInput(sasDigits: String) {
        val sid = _state.value.flowSessionId
        if (sid.isBlank()) return
        scope.launch {
            core.callUnit("submitSyncSASInput", rpc("sessionId" to sid, "sasCode" to sasDigits.trim()))
                .onFailure { err ->
                    _state.update { it.copy(errorMessage = (err.message ?: "安全码提交失败").substringBefore('#')) }
                }
        }
    }

    fun confirmResponderSas(approved: Boolean) {
        val sid = _state.value.flowSessionId
        if (sid.isBlank()) return
        scope.launch {
            core.callUnit("confirmSyncSAS", rpc("sessionId" to sid, "approved" to approved))
                .onSuccess {
                    if (!approved) _state.update { it.withFlowReset() }
                }.onFailure { err ->
                    _state.update { it.copy(errorMessage = (err.message ?: "操作失败").substringBefore('#')) }
                }
        }
    }

    fun cancelFlow() {
        val sid = _state.value.flowSessionId
        _state.update { it.withFlowReset().copy(pendingPreview = null) }
        if (sid.isBlank()) return
        scope.launch { runCatchingNonCancel { core.callUnit("cancelSyncFlow", rpc("sessionId" to sid)) } }
    }

    fun applyPendingPreview(importMode: String, onResult: (Result<SyncImportSummary>) -> Unit = {}) {
        val previewId = _state.value.pendingPreview?.previewId.orEmpty()
        if (previewId.isBlank()) return
        launchBusy {
            val res = core.call<SyncImportSummary>(
                "applySyncReceive",
                rpc("previewId" to previewId, "mode" to importMode)
            )
            res.onSuccess { summary ->
                _state.update { it.withFlowReset().copy(pendingPreview = null, lastSummary = summary) }
                showToast("同步导入完成")
                onDataImported?.invoke()
            }.onFailure { showToast(it.message ?: "同步导入失败") }
            onResult(res)
        }
    }

    fun clearPendingPreview() {
        val previewId = _state.value.pendingPreview?.previewId.orEmpty()
        _state.update { cur ->
            val reset = if (cur.flowStage == SyncFlowStage.READY_PREVIEW) cur.withFlowReset() else cur
            reset.copy(pendingPreview = null)
        }
        if (previewId.isBlank()) return
        scope.launch { runCatchingNonCancel { core.callUnit("clearSyncPreview", rpc("previewId" to previewId)) } }
    }

    // ---- flow state mapping ----

    private fun applySession(session: SyncFlowSession) {
        _state.update { cur ->
            if (cur.flowSessionId == session.sessionId) return@update cur
            cur.copy(
                flowStage = mapSyncFlowStage(session.state).takeIf { it != SyncFlowStage.IDLE }
                    ?: SyncFlowStage.WAITING_PEER,
                flowSessionId = session.sessionId,
                flowPurpose = session.purpose,
                flowRole = session.role,
                flowMode = session.mode,
                pairUri = session.pairUri,
                roomCode = session.roomCode,
                expiresAtEpochSec = parseRfc3339EpochSec(session.expiresAt),
                serverCount = if (session.serverCount > 0) session.serverCount else cur.serverCount,
                keyCount = if (session.keyCount > 0) session.keyCount else cur.keyCount,
                shortcutCount = if (session.shortcutCount > 0) session.shortcutCount else cur.shortcutCount,
                templateCount = if (session.templateCount > 0) session.templateCount else cur.templateCount,
                tunnelCount = if (session.tunnelCount > 0) session.tunnelCount else cur.tunnelCount,
                suggestPipeDeviceId = null,
                statusMessage = "",
                errorMessage = null
            )
        }
    }

    private fun applyFlowStatus(status: SyncFlowStatus) {
        if (!unlocked) return
        var completed = false
        _state.update { cur ->
            val sameSession = cur.flowSessionId.isBlank() || cur.flowSessionId == status.sessionId
            if (!sameSession && !isTerminalStage(cur.flowStage)) return@update cur
            val stage = mapSyncFlowStage(status.state)
            if (stage == SyncFlowStage.IDLE) {
                // cancelled (or unknown): drop the flow
                return@update if (sameSession) cur.withFlowReset().copy(pendingPreview = null) else cur
            }
            if (stage == SyncFlowStage.COMPLETED) completed = true
            val sasNeedsInput = stage == SyncFlowStage.AWAITING_SAS_INPUT
            cur.copy(
                flowStage = stage,
                flowSessionId = status.sessionId,
                flowPurpose = status.purpose.ifBlank { cur.flowPurpose },
                flowRole = status.role.ifBlank { cur.flowRole },
                flowMode = if (status.mode != 0) status.mode else cur.flowMode,
                pairUri = status.pairUri.ifBlank { cur.pairUri },
                roomCode = status.roomCode.ifBlank { cur.roomCode },
                expiresAtEpochSec = parseRfc3339EpochSec(status.expiresAt).takeIf { it > 0L } ?: cur.expiresAtEpochSec,
                sasCode = status.sas,
                sasAttemptsRemaining = if (status.sasAttemptsRemaining > 0) status.sasAttemptsRemaining else cur.sasAttemptsRemaining,
                bytesDone = status.bytesDone,
                bytesTotal = status.bytesTotal,
                pendingPreview = when {
                    stage == SyncFlowStage.READY_PREVIEW -> status.preview ?: cur.pendingPreview
                    stage == SyncFlowStage.ERROR -> null
                    else -> cur.pendingPreview
                },
                statusMessage = status.message,
                errorMessage = when {
                    stage == SyncFlowStage.ERROR -> status.message.ifBlank { "同步失败" }.substringBefore('#')
                    sasNeedsInput && status.message.isNotBlank() -> status.message.substringBefore('#')
                    else -> null
                }
            )
        }
        if (completed) refreshOverview()
    }
}
