package com.ssh1001.app.features.ops

import com.ssh1001.app.core.ComposeUpdateProgressEvent
import com.ssh1001.app.core.CoreBridgeClient
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.DockerUpdateSummary
import com.ssh1001.app.core.HealthActionProgressEvent
import com.ssh1001.app.core.HealthActionResult
import com.ssh1001.app.core.HealthUpdatePreview
import com.ssh1001.app.core.OpsSnapshot
import com.ssh1001.app.core.ProxyDownloadProgressEvent
import com.ssh1001.app.core.ProxyDownloadRequest
import com.ssh1001.app.core.ProxyDownloadResult
import com.ssh1001.app.core.RemoteProxyStatus
import com.ssh1001.app.core.ServerHealthReport
import com.ssh1001.app.core.SetipComboPreset
import com.ssh1001.app.core.SetipInspectResult
import com.ssh1001.app.core.SetipListCacheStatus
import com.ssh1001.app.core.SetipProvinceInfo
import com.ssh1001.app.core.SetipRuleSpec
import com.ssh1001.app.core.SetipRunMode
import com.ssh1001.app.core.SetipServerConfig
import com.ssh1001.app.core.VaultAware
import com.ssh1001.app.core.call
import com.ssh1001.app.core.callUnit
import com.ssh1001.app.core.checkDockerUpdates
import com.ssh1001.app.core.opsHealthCheck
import com.ssh1001.app.core.opsHealthInspectIssueLogs
import com.ssh1001.app.core.opsHealthOptimize
import com.ssh1001.app.core.opsHealthPreviewUpdates
import com.ssh1001.app.core.payloadOf
import com.ssh1001.app.core.rpc
import com.ssh1001.app.core.sessionProxyDownload
import com.ssh1001.app.core.sessionProxyGetStatus
import com.ssh1001.app.core.sessionProxySetEnabled
import com.ssh1001.app.core.sessionProxySystemUpdate
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

val DEFAULT_SETIP_PROVINCES: List<SetipProvinceInfo> = listOf(
    SetipProvinceInfo(1, "110000", "北京", "bj"),
    SetipProvinceInfo(2, "120000", "天津", "tj"),
    SetipProvinceInfo(3, "130000", "河北", "he"),
    SetipProvinceInfo(4, "140000", "山西", "sx"),
    SetipProvinceInfo(5, "150000", "内蒙古", "nm"),
    SetipProvinceInfo(6, "210000", "辽宁", "ln"),
    SetipProvinceInfo(7, "220000", "吉林", "jl"),
    SetipProvinceInfo(8, "230000", "黑龙江", "hl"),
    SetipProvinceInfo(9, "310000", "上海", "sh"),
    SetipProvinceInfo(10, "320000", "江苏", "js"),
    SetipProvinceInfo(11, "330000", "浙江", "zj"),
    SetipProvinceInfo(12, "340000", "安徽", "ah"),
    SetipProvinceInfo(13, "350000", "福建", "fj"),
    SetipProvinceInfo(14, "360000", "江西", "jx"),
    SetipProvinceInfo(15, "370000", "山东", "sd"),
    SetipProvinceInfo(16, "410000", "河南", "ha"),
    SetipProvinceInfo(17, "420000", "湖北", "hb"),
    SetipProvinceInfo(18, "430000", "湖南", "hn"),
    SetipProvinceInfo(19, "440000", "广东", "gd"),
    SetipProvinceInfo(20, "450000", "广西", "gx"),
    SetipProvinceInfo(21, "460000", "海南", "hi"),
    SetipProvinceInfo(22, "500000", "重庆", "cq"),
    SetipProvinceInfo(23, "510000", "四川", "sc"),
    SetipProvinceInfo(24, "520000", "贵州", "gz"),
    SetipProvinceInfo(25, "530000", "云南", "yn"),
    SetipProvinceInfo(26, "540000", "西藏", "xz"),
    SetipProvinceInfo(27, "610000", "陕西", "sn"),
    SetipProvinceInfo(28, "620000", "甘肃", "gs"),
    SetipProvinceInfo(29, "630000", "青海", "qh"),
    SetipProvinceInfo(30, "640000", "宁夏", "nx"),
    SetipProvinceInfo(31, "650000", "新疆", "xj")
)

private val SHORT_TO_NAME: Map<String, String> = buildMap {
    put("china", "全国")
    for (p in DEFAULT_SETIP_PROVINCES) {
        put(p.short, p.name)
    }
}

internal fun formatSetipRegionsDisplay(raw: String): String {
    val tokens = raw.split(',', '_', ' ')
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return raw
    return tokens.joinToString(" · ") { SHORT_TO_NAME[it] ?: it }
}

data class OpsUiState(
    val snapshots: Map<String, OpsSnapshot> = emptyMap(),
    val loadingSessions: Set<String> = emptySet(),
    val actionBusy: Boolean = false,
    val logsTitle: String? = null,
    val logsContent: String? = null,
    val logsLoading: Boolean = false,
    val proxyPullBusySessions: Set<String> = emptySet(),
    val proxyPullStatusBySession: Map<String, String> = emptyMap(),
    val dockerUpdatesBySession: Map<String, DockerUpdateSummary> = emptyMap(),
    val checkingDockerUpdatesSessions: Set<String> = emptySet(),
    val setipCacheStatus: SetipListCacheStatus = SetipListCacheStatus(provinces = DEFAULT_SETIP_PROVINCES),
    val setipInspectBySession: Map<String, SetipInspectResult> = emptyMap(),
    val setipDraftBySession: Map<String, SetipServerConfig> = emptyMap(),
    val setipLoadingSessions: Set<String> = emptySet(),
    val setipBusy: Boolean = false,
    val remoteProxyBySession: Map<String, RemoteProxyStatus> = emptyMap(),
    val proxyLoadingSessions: Set<String> = emptySet(),
    val proxyBusySessions: Set<String> = emptySet(),
    val proxyDownloadBusySessions: Set<String> = emptySet(),
    val proxyDownloadProgressBySession: Map<String, ProxyDownloadProgressEvent> = emptyMap(),
    val dockerPostUpdateWarningBySession: Map<String, String> = emptyMap(),
    val healthReportsBySession: Map<String, ServerHealthReport> = emptyMap(),
    val healthLoadingSessions: Set<String> = emptySet(),
    val healthRefreshingIndexSessions: Set<String> = emptySet(),
    val healthErrorBySession: Map<String, String> = emptyMap(),
    val healthBusyActionBySession: Map<String, String> = emptyMap(),
    val healthProgressBySession: Map<String, List<HealthActionProgressEvent>> = emptyMap(),
    val healthLastResultsBySession: Map<String, List<HealthActionResult>> = emptyMap(),
    val healthCopyingLogItemBySession: Map<String, String> = emptyMap(),
    val healthUpdatePreviewBySession: Map<String, HealthUpdatePreview> = emptyMap(),
    val healthPreviewLoadingSessions: Set<String> = emptySet()
)

class OpsStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster
) : VaultAware {
    private val _state = MutableStateFlow(OpsUiState())
    val state: StateFlow<OpsUiState> = _state.asStateFlow()

    private val epoch = AtomicInteger(0)
    private val lastPullDoneMessageBySession = ConcurrentHashMap<String, String>()
    private val lastPullWarningsBySession = ConcurrentHashMap<String, MutableList<String>>()
    private val opsCompletedNoWarnSessions: MutableSet<String> = ConcurrentHashMap.newKeySet()

    init {
        scope.launch {
            core.events.collect { ev ->
                when (ev) {
                    is CoreEvent.ComposeUpdateProgress -> {
                        val sid = ev.progress.sessionId
                        if (sid.isNotBlank()) {
                            val hasWarning = ev.progress.done && ev.progress.error.isBlank() && ev.progress.warning.isNotBlank()
                            if (hasWarning || ev.progress.dir.isBlank() || sid in _state.value.proxyPullBusySessions) {
                                onDockerProxyPullProgress(ev.progress)
                            }
                        }
                    }
                    is CoreEvent.DockerUpdateAvailable -> {
                        val sid = ev.summary.sessionId
                        if (sid.isNotBlank()) {
                            _state.update { it.copy(dockerUpdatesBySession = it.dockerUpdatesBySession + (sid to ev.summary)) }
                        }
                    }
                    is CoreEvent.ProxySessionStatus -> {
                        val sid = ev.status.sessionId
                        if (sid.isNotBlank()) {
                            _state.update { it.copy(remoteProxyBySession = it.remoteProxyBySession + (sid to ev.status)) }
                        }
                    }
                    is CoreEvent.ProxyDownloadProgress -> {
                        onProxyDownloadProgress(ev.progress)
                    }
                    is CoreEvent.HealthReport -> {
                        val sid = ev.report.sessionId
                        if (sid.isNotBlank()) {
                            _state.update { st ->
                                st.copy(
                                    healthReportsBySession = st.healthReportsBySession + (sid to ev.report),
                                    healthErrorBySession = st.healthErrorBySession - sid
                                )
                            }
                        }
                    }
                    is CoreEvent.HealthProgress -> {
                        onHealthActionProgress(ev.progress)
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun onProxyDownloadProgress(progress: ProxyDownloadProgressEvent) {
        val sid = progress.sessionId
        if (sid.isBlank()) return
        if (progress.done) {
            _state.update { it.copy(proxyDownloadProgressBySession = it.proxyDownloadProgressBySession - sid) }
        } else {
            _state.update { it.copy(proxyDownloadProgressBySession = it.proxyDownloadProgressBySession + (sid to progress)) }
        }
    }

    private fun mergePostUpdateWarning(existing: String?, incoming: String): String {
        val clean = incoming.trim()
        if (clean.isEmpty()) return existing.orEmpty()
        val prev = existing.orEmpty().trim()
        if (prev.isEmpty()) return clean
        if (clean in prev.split("；")) return prev
        return "$prev；$clean"
    }

    private fun onDockerProxyPullProgress(progress: ComposeUpdateProgressEvent) {
        val sid = progress.sessionId
        if (progress.done) {
            if (progress.error.isBlank()) {
                val isBusy = sid in _state.value.proxyPullBusySessions
                if (progress.message.isNotBlank() && isBusy) {
                    lastPullDoneMessageBySession[sid] = progress.message
                }
                val warn = progress.warning.trim()
                if (warn.isNotBlank()) {
                    if (isBusy) {
                        val list = lastPullWarningsBySession.getOrPut(sid) { mutableListOf() }
                        synchronized(list) {
                            if (warn !in list) list.add(warn)
                        }
                    } else {
                        _state.update { st ->
                            st.copy(
                                dockerPostUpdateWarningBySession = st.dockerPostUpdateWarningBySession +
                                    (sid to mergePostUpdateWarning(st.dockerPostUpdateWarningBySession[sid], warn))
                            )
                        }
                        if (opsCompletedNoWarnSessions.remove(sid)) {
                            toaster.show(warn)
                        }
                    }
                }
            }
            _state.update { it.copy(proxyPullStatusBySession = it.proxyPullStatusBySession - sid) }
        } else {
            val label = progress.message.ifBlank {
                if (progress.percent > 0) "拉取镜像 ${progress.percent}%" else "拉取中..."
            }
            _state.update { it.copy(proxyPullStatusBySession = it.proxyPullStatusBySession + (sid to label)) }
        }
    }

    override fun onVaultUnlocked() {}

    override fun onVaultLocked() {
        epoch.incrementAndGet()
        lastPullDoneMessageBySession.clear()
        lastPullWarningsBySession.clear()
        opsCompletedNoWarnSessions.clear()
        _state.value = OpsUiState()
    }

    fun dismissDockerWarning(sessionId: String) {
        if (sessionId.isBlank()) return
        opsCompletedNoWarnSessions.remove(sessionId)
        _state.update { it.copy(dockerPostUpdateWarningBySession = it.dockerPostUpdateWarningBySession - sessionId) }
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

    // ---- v2.3.0: Docker Proxy Pull & Native setip ----

    fun checkDockerUpdates(sessionId: String, force: Boolean = false) {
        if (sessionId.isBlank()) return
        if (!force && sessionId in _state.value.checkingDockerUpdatesSessions) return
        val ticket = epoch.get()
        _state.update { it.copy(checkingDockerUpdatesSessions = it.checkingDockerUpdatesSessions + sessionId) }
        scope.launch {
            val res = core.checkDockerUpdates(sessionId)
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(checkingDockerUpdatesSessions = it.checkingDockerUpdatesSessions - sessionId) }
            res.onSuccess { summary ->
                _state.update { it.copy(dockerUpdatesBySession = it.dockerUpdatesBySession + (sessionId to summary)) }
            }.onFailure { err ->
                if (force) {
                    toaster.show("检查镜像更新失败: ${err.message}")
                }
            }
        }
    }

    fun proxyPullImage(sessionId: String, image: String, composeDir: String = "", onDone: (Boolean) -> Unit = {}) {
        pullImage(mode = "proxy", sessionId = sessionId, image = image, composeDir = composeDir, onDone = onDone)
    }

    fun directPullImage(sessionId: String, image: String, composeDir: String = "", onDone: (Boolean) -> Unit = {}) {
        pullImage(mode = "direct", sessionId = sessionId, image = image, composeDir = composeDir, onDone = onDone)
    }

    private fun pullImage(mode: String, sessionId: String, image: String, composeDir: String = "", onDone: (Boolean) -> Unit = {}) {
        val cleanImg = image.trim()
        val cleanDir = composeDir.trim()
        if (sessionId.isBlank() || (cleanImg.isEmpty() && cleanDir.isEmpty()) || sessionId in _state.value.proxyPullBusySessions) return
        val isDirect = mode == "direct"
        val initialStatus = if (cleanDir.isNotEmpty()) {
            if (isDirect) "直接更新..." else "代理更新..."
        } else {
            if (isDirect) "直接拉取镜像..." else "代理拉取镜像..."
        }
        val ticket = epoch.get()
        lastPullDoneMessageBySession.remove(sessionId)
        lastPullWarningsBySession.remove(sessionId)
        opsCompletedNoWarnSessions.remove(sessionId)
        _state.update {
            it.copy(
                proxyPullBusySessions = it.proxyPullBusySessions + sessionId,
                proxyPullStatusBySession = it.proxyPullStatusBySession + (sessionId to initialStatus),
                dockerPostUpdateWarningBySession = it.dockerPostUpdateWarningBySession - sessionId
            )
        }
        scope.launch {
            val res = if (cleanDir.isNotEmpty()) {
                core.callUnit(
                    "composeRunUpdate",
                    rpc(
                        "sessionId" to sessionId,
                        "dir" to cleanDir,
                        "mode" to (if (isDirect) "direct" else "proxy"),
                        "images" to emptyList<String>()
                    )
                )
            } else {
                val rpcMethod = if (isDirect) "dockerDirectPullImage" else "dockerProxyPullImage"
                core.callUnit(
                    rpcMethod,
                    rpc("sessionId" to sessionId, "image" to cleanImg)
                )
            }
            if (ticket != epoch.get()) return@launch
            val warnText = lastPullWarningsBySession.remove(sessionId)?.let { list ->
                synchronized(list) { list.joinToString("；") }
            }.orEmpty()
            _state.update { st ->
                val nextWarns = if (res.isSuccess && warnText.isNotBlank()) {
                    st.dockerPostUpdateWarningBySession + (sessionId to warnText)
                } else {
                    st.dockerPostUpdateWarningBySession
                }
                st.copy(
                    proxyPullBusySessions = st.proxyPullBusySessions - sessionId,
                    proxyPullStatusBySession = st.proxyPullStatusBySession - sessionId,
                    dockerPostUpdateWarningBySession = nextWarns
                )
            }
            res.onSuccess {
                if (warnText.isBlank()) {
                    opsCompletedNoWarnSessions.add(sessionId)
                }
                val fallbackMsg = if (cleanDir.isNotEmpty()) "更新完成" else "镜像已更新"
                val msg = lastPullDoneMessageBySession.remove(sessionId).orEmpty().ifBlank { fallbackMsg }
                toaster.show(warnText.ifBlank { msg })
                inspect(sessionId, "docker")
                checkDockerUpdates(sessionId, force = false)
            }.onFailure { err ->
                lastPullDoneMessageBySession.remove(sessionId)
                toaster.show("拉取失败: ${err.message}")
            }
            onDone(res.isSuccess)
        }
    }

    fun updateAllDockerImages(sessionId: String, mode: String = "proxy") {
        if (sessionId.isBlank()) return
        if (sessionId in _state.value.proxyPullBusySessions) return
        val summary = _state.value.dockerUpdatesBySession[sessionId] ?: return
        val outdated = summary.items.filter { it.hasUpdate || it.localTagNewer }
        val composeDirs = outdated.map { it.composeDir.trim() }.filter { it.isNotEmpty() }.distinct()
        val standaloneImages = outdated
            .filter { it.composeDir.trim().isEmpty() }
            .map { it.image.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val totalTargets = composeDirs.size + standaloneImages.size
        if (totalTargets == 0) return

        val isDirect = mode == "direct"
        val rpcMode = if (isDirect) "direct" else "proxy"
        val rpcMethod = if (isDirect) "dockerDirectPullImage" else "dockerProxyPullImage"
        val initialStatus = if (isDirect) "直接批量更新中..." else "代理批量更新中..."
        val ticket = epoch.get()
        lastPullDoneMessageBySession.remove(sessionId)
        lastPullWarningsBySession.remove(sessionId)
        opsCompletedNoWarnSessions.remove(sessionId)
        _state.update {
            it.copy(
                proxyPullBusySessions = it.proxyPullBusySessions + sessionId,
                proxyPullStatusBySession = it.proxyPullStatusBySession + (sessionId to initialStatus),
                dockerPostUpdateWarningBySession = it.dockerPostUpdateWarningBySession - sessionId
            )
        }
        scope.launch {
            var failedErr: Throwable? = null
            for (dir in composeDirs) {
                if (ticket != epoch.get()) return@launch
                val res = core.callUnit(
                    "composeRunUpdate",
                    rpc("sessionId" to sessionId, "dir" to dir, "mode" to rpcMode, "images" to emptyList<String>())
                )
                if (res.isFailure) {
                    failedErr = res.exceptionOrNull()
                    break
                }
            }
            if (failedErr == null) {
                for (img in standaloneImages) {
                    if (ticket != epoch.get()) return@launch
                    val res = core.callUnit(
                        rpcMethod,
                        rpc("sessionId" to sessionId, "image" to img)
                    )
                    if (res.isFailure) {
                        failedErr = res.exceptionOrNull()
                        break
                    }
                }
            }
            if (ticket != epoch.get()) return@launch
            lastPullDoneMessageBySession.remove(sessionId)
            val warnText = lastPullWarningsBySession.remove(sessionId)?.let { list ->
                synchronized(list) { list.joinToString("；") }
            }.orEmpty()
            _state.update { st ->
                val nextWarns = if (failedErr == null && warnText.isNotBlank()) {
                    st.dockerPostUpdateWarningBySession + (sessionId to warnText)
                } else {
                    st.dockerPostUpdateWarningBySession
                }
                st.copy(
                    proxyPullBusySessions = st.proxyPullBusySessions - sessionId,
                    proxyPullStatusBySession = st.proxyPullStatusBySession - sessionId,
                    dockerPostUpdateWarningBySession = nextWarns
                )
            }
            if (failedErr != null) {
                toaster.show("更新失败: ${failedErr.message}")
            } else if (warnText.isNotBlank()) {
                toaster.show(warnText)
            } else {
                opsCompletedNoWarnSessions.add(sessionId)
                toaster.show(if (composeDirs.isNotEmpty() && standaloneImages.isEmpty()) "更新完成" else "已更新 $totalTargets 项")
            }
            inspect(sessionId, "docker")
            checkDockerUpdates(sessionId, force = false)
        }
    }

    fun loadSetipState(sessionId: String, serverId: String = "") {
        if (sessionId.isBlank()) return
        val ticket = epoch.get()
        _state.update { it.copy(setipLoadingSessions = it.setipLoadingSessions + sessionId) }
        scope.launch {
            val cacheRes = core.call<SetipListCacheStatus>("setipGetCacheStatus")
            val inspectRes = core.call<SetipInspectResult>(
                "setipInspect",
                rpc("sessionId" to sessionId, "serverId" to serverId)
            )
            if (ticket != epoch.get()) return@launch

            cacheRes.onSuccess { cache ->
                val normalized = if (cache.provinces.isEmpty()) cache.copy(provinces = DEFAULT_SETIP_PROVINCES) else cache
                _state.update { it.copy(setipCacheStatus = normalized) }
            }

            inspectRes.onSuccess { insp ->
                val draft = SetipServerConfig(
                    serverId = insp.serverId.ifBlank { serverId },
                    mode = insp.mode.ifBlank { SetipRunMode.LOCAL },
                    mirror = insp.mirror,
                    rules = insp.rules,
                    forwards = insp.forwards,
                    whitelistV4 = insp.whitelistV4,
                    whitelistV6 = insp.whitelistV6,
                    enableNpm = insp.enableNpm,
                    npmGroups = insp.npmGroups,
                    npmCfRealIp = insp.npmCfRealIp,
                    lastPushedListAt = insp.serverListUpdatedAt
                )
                _state.update { st ->
                    st.copy(
                        setipInspectBySession = st.setipInspectBySession + (sessionId to insp),
                        setipDraftBySession = st.setipDraftBySession + (sessionId to draft),
                        setipLoadingSessions = st.setipLoadingSessions - sessionId
                    )
                }
            }.onFailure { err ->
                val fallbackCfg = if (serverId.isNotBlank()) {
                    core.call<SetipServerConfig>("setipGetServerConfig", rpc("serverId" to serverId)).getOrNull()
                } else {
                    null
                }
                _state.update { st ->
                    val nextDrafts = if (fallbackCfg != null && sessionId !in st.setipDraftBySession) {
                        st.setipDraftBySession + (sessionId to fallbackCfg)
                    } else if (sessionId !in st.setipDraftBySession) {
                        st.setipDraftBySession + (sessionId to SetipServerConfig(serverId = serverId))
                    } else {
                        st.setipDraftBySession
                    }
                    st.copy(
                        setipDraftBySession = nextDrafts,
                        setipLoadingSessions = st.setipLoadingSessions - sessionId
                    )
                }
                toaster.show("读取区域限制失败: ${err.message}")
            }
        }
    }

    fun updateSetipDraft(sessionId: String, serverId: String = "", transform: (SetipServerConfig) -> SetipServerConfig) {
        if (sessionId.isBlank()) return
        _state.update { st ->
            val current = st.setipDraftBySession[sessionId] ?: SetipServerConfig(serverId = serverId)
            st.copy(setipDraftBySession = st.setipDraftBySession + (sessionId to transform(current)))
        }
    }

    fun addSetipRule(sessionId: String, serverId: String = "", ports: String, regions: String): Boolean {
        val cleanPorts = ports.trim()
        val cleanRegions = regions.trim()
        if (cleanPorts.isEmpty() || cleanRegions.isEmpty()) return false
        updateSetipDraft(sessionId, serverId) { cur ->
            cur.copy(rules = cur.rules + SetipRuleSpec(ports = cleanPorts, regions = cleanRegions, enabled = true))
        }
        return true
    }

    fun toggleSetipRule(sessionId: String, index: Int, enabled: Boolean) {
        updateSetipDraft(sessionId) { cur ->
            if (index !in cur.rules.indices) cur
            else cur.copy(rules = cur.rules.mapIndexed { idx, r -> if (idx == index) r.copy(enabled = enabled) else r })
        }
    }

    fun removeSetipRule(sessionId: String, index: Int) {
        updateSetipDraft(sessionId) { cur ->
            if (index !in cur.rules.indices) cur
            else cur.copy(rules = cur.rules.filterIndexed { idx, _ -> idx != index })
        }
    }

    fun refreshSetipLists(onDone: (Boolean) -> Unit = {}) {
        val ticket = epoch.get()
        _state.update { it.copy(setipBusy = true) }
        scope.launch {
            val res = core.call<SetipListCacheStatus>("setipRefreshLists")
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(setipBusy = false) }
            res.onSuccess { status ->
                val normalized = if (status.provinces.isEmpty()) status.copy(provinces = DEFAULT_SETIP_PROVINCES) else status
                _state.update { it.copy(setipCacheStatus = normalized) }
                toaster.show("已缓存 ${normalized.fileCount} 项")
            }.onFailure { err ->
                toaster.show("更新失败: ${err.message}")
            }
            onDone(res.isSuccess)
        }
    }

    fun pushSetipLists(sessionId: String, serverId: String = "", onDone: (Boolean) -> Unit = {}) {
        if (sessionId.isBlank()) return
        val ticket = epoch.get()
        _state.update { it.copy(setipBusy = true) }
        scope.launch {
            val res = core.call<SetipServerConfig>(
                "setipPushLists",
                rpc("sessionId" to sessionId, "serverId" to serverId)
            )
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(setipBusy = false) }
            res.onSuccess { updated ->
                _state.update { st ->
                    val prevInsp = st.setipInspectBySession[sessionId]
                    val nextInspMap = if (prevInsp != null) {
                        val upgradedVer = updated.lastPushedScriptVersion
                            .ifBlank { prevInsp.localScriptVersion }
                            .ifBlank { prevInsp.version }
                        st.setipInspectBySession + (
                            sessionId to prevInsp.copy(
                                installed = true,
                                version = upgradedVer,
                                needsScriptUpgrade = false,
                                serverListUpdatedAt = updated.lastPushedListAt,
                                needsListPush = false
                            )
                            )
                    } else {
                        st.setipInspectBySession
                    }
                    st.copy(
                        setipDraftBySession = st.setipDraftBySession + (sessionId to updated),
                        setipInspectBySession = nextInspMap
                    )
                }
                val cacheRes = core.call<SetipListCacheStatus>("setipGetCacheStatus")
                cacheRes.onSuccess { c ->
                    val normalized = if (c.provinces.isEmpty()) c.copy(provinces = DEFAULT_SETIP_PROVINCES) else c
                    _state.update { it.copy(setipCacheStatus = normalized) }
                }
                toaster.show("已更新并推送")
            }.onFailure { err ->
                toaster.show("推送失败: ${err.message}")
            }
            onDone(res.isSuccess)
        }
    }

    fun saveSetipCombo(name: String, regions: List<String>, onDone: (SetipComboPreset?) -> Unit = {}) {
        val cleanRegions = regions.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        if (cleanRegions.isEmpty()) return
        val cleanName = name.trim().ifBlank {
            cleanRegions.joinToString("+") { SHORT_TO_NAME[it] ?: it }
        }
        val ticket = epoch.get()
        _state.update { it.copy(setipBusy = true) }
        scope.launch {
            val res = core.call<SetipComboPreset>(
                "setipSaveCombo",
                payloadOf(SetipComboPreset(name = cleanName, regions = cleanRegions))
            )
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(setipBusy = false) }
            res.onSuccess { saved ->
                _state.update { st ->
                    val existing = st.setipCacheStatus.combos.filterNot { it.id == saved.id || it.comboKey == saved.comboKey }
                    val combos = existing + saved
                    st.copy(
                        setipCacheStatus = st.setipCacheStatus.copy(
                            combos = combos,
                            comboCount = combos.size
                        )
                    )
                }
                toaster.show("已保存组合")
            }.onFailure { err ->
                toaster.show("保存失败: ${err.message}")
            }
            onDone(res.getOrNull())
        }
    }

    fun deleteSetipCombo(comboId: String, onDone: (Boolean) -> Unit = {}) {
        if (comboId.isBlank()) return
        val ticket = epoch.get()
        _state.update { it.copy(setipBusy = true) }
        scope.launch {
            val res = core.callUnit("setipDeleteCombo", rpc("id" to comboId))
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(setipBusy = false) }
            res.onSuccess {
                _state.update { st ->
                    val combos = st.setipCacheStatus.combos.filterNot { it.id == comboId }
                    st.copy(
                        setipCacheStatus = st.setipCacheStatus.copy(
                            combos = combos,
                            comboCount = combos.size
                        )
                    )
                }
            }.onFailure { err ->
                toaster.show("删除失败: ${err.message}")
            }
            onDone(res.isSuccess)
        }
    }

    fun applySetipConfig(sessionId: String, serverId: String = "", onDone: (Boolean) -> Unit = {}) {
        if (sessionId.isBlank()) return
        val draft = (_state.value.setipDraftBySession[sessionId] ?: SetipServerConfig(serverId = serverId)).let {
            if (it.serverId.isBlank() && serverId.isNotBlank()) it.copy(serverId = serverId) else it
        }
        val ticket = epoch.get()
        _state.update { it.copy(setipBusy = true) }
        scope.launch {
            val res = core.call<SetipServerConfig>(
                "setipApply",
                rpc("sessionId" to sessionId, "config" to payloadOf(draft))
            )
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(setipBusy = false) }
            res.onSuccess { saved ->
                _state.update { st ->
                    val prevInsp = st.setipInspectBySession[sessionId]
                    val upgradedVer = saved.lastPushedScriptVersion
                        .ifBlank { prevInsp?.localScriptVersion.orEmpty() }
                        .ifBlank { prevInsp?.version.orEmpty() }
                    val nextInsp = (prevInsp ?: SetipInspectResult(serverId = saved.serverId)).copy(
                        installed = true,
                        version = upgradedVer,
                        needsScriptUpgrade = false,
                        mode = saved.mode,
                        rules = saved.rules,
                        whitelistV4 = saved.whitelistV4,
                        whitelistV6 = saved.whitelistV6,
                        enableNpm = saved.enableNpm,
                        npmGroups = saved.npmGroups,
                        npmCfRealIp = saved.npmCfRealIp,
                        needsListPush = false
                    )
                    st.copy(
                        setipDraftBySession = st.setipDraftBySession + (sessionId to saved),
                        setipInspectBySession = st.setipInspectBySession + (sessionId to nextInsp)
                    )
                }
                toaster.show("配置已应用")
            }.onFailure { err ->
                toaster.show("应用失败: ${err.message}")
            }
            onDone(res.isSuccess)
        }
    }

    fun toggleSetipPause(sessionId: String, pause: Boolean, onDone: (Boolean) -> Unit = {}) {
        if (sessionId.isBlank()) return
        val ticket = epoch.get()
        _state.update { it.copy(setipBusy = true) }
        scope.launch {
            val res = core.callUnit(
                "setipTogglePause",
                rpc("sessionId" to sessionId, "pause" to pause)
            )
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(setipBusy = false) }
            res.onSuccess {
                _state.update { st ->
                    val prev = st.setipInspectBySession[sessionId]
                    if (prev == null) st
                    else st.copy(setipInspectBySession = st.setipInspectBySession + (sessionId to prev.copy(paused = pause)))
                }
                toaster.show(if (pause) "已暂停" else "已恢复")
            }.onFailure { err ->
                toaster.show("切换失败: ${err.message}")
            }
            onDone(res.isSuccess)
        }
    }

    // ---- v2.5.0: Session Reverse Proxy, System Update & Proxy Download ----

    fun loadSessionProxyStatus(sessionId: String) {
        if (sessionId.isBlank()) return
        val ticket = epoch.get()
        _state.update { it.copy(proxyLoadingSessions = it.proxyLoadingSessions + sessionId) }
        scope.launch {
            val res = core.sessionProxyGetStatus(sessionId)
            if (ticket != epoch.get()) return@launch
            res.onSuccess { status ->
                val normalized = if (status.sessionId.isBlank()) status.copy(sessionId = sessionId) else status
                _state.update { st ->
                    st.copy(
                        remoteProxyBySession = st.remoteProxyBySession + (sessionId to normalized),
                        proxyLoadingSessions = st.proxyLoadingSessions - sessionId
                    )
                }
            }.onFailure {
                _state.update { it.copy(proxyLoadingSessions = it.proxyLoadingSessions - sessionId) }
            }
        }
    }

    fun setSessionProxyEnabled(
        sessionId: String,
        enabled: Boolean,
        injectEnv: Boolean = true,
        onDone: (RemoteProxyStatus?) -> Unit = {}
    ) {
        if (sessionId.isBlank()) return
        val ticket = epoch.get()
        _state.update { it.copy(proxyBusySessions = it.proxyBusySessions + sessionId) }
        scope.launch {
            val res = core.sessionProxySetEnabled(sessionId, enabled, injectEnv)
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(proxyBusySessions = it.proxyBusySessions - sessionId) }
            res.onSuccess { status ->
                val normalized = if (status.sessionId.isBlank()) status.copy(sessionId = sessionId) else status
                _state.update { st ->
                    st.copy(remoteProxyBySession = st.remoteProxyBySession + (sessionId to normalized))
                }
            }.onFailure { err ->
                toaster.show("代理切换失败: ${err.message}")
            }
            onDone(res.getOrNull())
        }
    }

    fun runSessionProxySystemUpdate(
        sessionId: String,
        mode: String,
        onDone: (Boolean) -> Unit = {}
    ) {
        if (sessionId.isBlank()) return
        val ticket = epoch.get()
        _state.update { it.copy(proxyBusySessions = it.proxyBusySessions + sessionId) }
        scope.launch {
            val res = core.sessionProxySystemUpdate(sessionId, mode)
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(proxyBusySessions = it.proxyBusySessions - sessionId) }
            res.onSuccess { status ->
                val normalized = if (status.sessionId.isBlank()) status.copy(sessionId = sessionId) else status
                _state.update { st ->
                    st.copy(remoteProxyBySession = st.remoteProxyBySession + (sessionId to normalized))
                }
                toaster.show(if (mode == "refresh") "已发送刷新软件源命令" else "已开始系统更新")
            }.onFailure { err ->
                toaster.show("执行失败: ${err.message}")
            }
            onDone(res.isSuccess)
        }
    }

    fun downloadViaSessionProxy(
        sessionId: String,
        url: String,
        destPath: String = "",
        executeInTerminal: Boolean = false,
        scriptArgs: String = "",
        onDone: (ProxyDownloadResult?) -> Unit = {}
    ) {
        val cleanUrl = url.trim()
        if (sessionId.isBlank() || cleanUrl.isEmpty()) return
        val req = ProxyDownloadRequest(
            sessionId = sessionId,
            url = cleanUrl,
            destPath = destPath.trim(),
            executeInTerminal = executeInTerminal,
            scriptArgs = scriptArgs.trim()
        )
        val ticket = epoch.get()
        _state.update {
            it.copy(
                proxyDownloadBusySessions = it.proxyDownloadBusySessions + sessionId,
                proxyDownloadProgressBySession = it.proxyDownloadProgressBySession + (
                    sessionId to ProxyDownloadProgressEvent(
                        sessionId = sessionId,
                        url = cleanUrl,
                        destPath = req.destPath,
                        percent = 0,
                        message = "正在连接...",
                        done = false
                    )
                    )
            )
        }
        scope.launch {
            val res = core.sessionProxyDownload(req)
            if (ticket != epoch.get()) return@launch
            _state.update {
                it.copy(
                    proxyDownloadBusySessions = it.proxyDownloadBusySessions - sessionId,
                    proxyDownloadProgressBySession = it.proxyDownloadProgressBySession - sessionId
                )
            }
            res.onSuccess { result ->
                if (result.executed) {
                    toaster.show("已拉取并执行")
                } else {
                    toaster.show("已保存 ${result.savedPath}")
                }
            }.onFailure { err ->
                toaster.show("拉取失败: ${err.message}")
            }
            onDone(res.getOrNull())
        }
    }

    private fun onHealthActionProgress(progress: HealthActionProgressEvent) {
        val sid = progress.sessionId
        if (sid.isBlank()) return
        _state.update { st ->
            val current = st.healthProgressBySession[sid].orEmpty()
            val idx = current.indexOfFirst { it.actionId == progress.actionId }
            val updated = if (idx >= 0) {
                current.toMutableList().apply { set(idx, progress) }
            } else {
                current + progress
            }
            st.copy(healthProgressBySession = st.healthProgressBySession + (sid to updated))
        }
    }

    fun loadHealthReport(
        sessionId: String,
        deep: Boolean = true,
        refreshIndex: Boolean = false
    ) {
        if (sessionId.isBlank()) return
        val ticket = epoch.get()
        _state.update {
            it.copy(
                healthLoadingSessions = it.healthLoadingSessions + sessionId,
                healthRefreshingIndexSessions = if (refreshIndex) it.healthRefreshingIndexSessions + sessionId else it.healthRefreshingIndexSessions,
                healthErrorBySession = it.healthErrorBySession - sessionId
            )
        }
        scope.launch {
            val res = core.opsHealthCheck(sessionId, deep = deep, refreshIndex = refreshIndex)
            if (ticket != epoch.get()) return@launch
            res.onSuccess { report ->
                val normalized = if (report.sessionId.isBlank()) report.copy(sessionId = sessionId) else report
                _state.update { st ->
                    st.copy(
                        healthReportsBySession = st.healthReportsBySession + (sessionId to normalized),
                        healthLoadingSessions = st.healthLoadingSessions - sessionId,
                        healthRefreshingIndexSessions = st.healthRefreshingIndexSessions - sessionId,
                        healthErrorBySession = st.healthErrorBySession - sessionId,
                        healthUpdatePreviewBySession = st.healthUpdatePreviewBySession - sessionId
                    )
                }
                if (refreshIndex) {
                    toaster.show("软件源索引已刷新")
                }
            }.onFailure { err ->
                val msg = err.message?.ifBlank { null } ?: "自检失败"
                _state.update { st ->
                    st.copy(
                        healthLoadingSessions = st.healthLoadingSessions - sessionId,
                        healthRefreshingIndexSessions = st.healthRefreshingIndexSessions - sessionId,
                        healthErrorBySession = st.healthErrorBySession + (sessionId to msg)
                    )
                }
                toaster.show("自检失败: $msg")
            }
        }
    }

    fun loadHealthUpdatePreview(sessionId: String, securityOnly: Boolean = false) {
        if (sessionId.isBlank()) return
        val ticket = epoch.get()
        _state.update { it.copy(healthPreviewLoadingSessions = it.healthPreviewLoadingSessions + sessionId) }
        scope.launch {
            val res = core.opsHealthPreviewUpdates(sessionId, securityOnly = securityOnly)
            if (ticket != epoch.get()) return@launch
            res.onSuccess { preview ->
                _state.update { st ->
                    st.copy(
                        healthUpdatePreviewBySession = st.healthUpdatePreviewBySession + (sessionId to preview),
                        healthPreviewLoadingSessions = st.healthPreviewLoadingSessions - sessionId
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(healthPreviewLoadingSessions = it.healthPreviewLoadingSessions - sessionId) }
                toaster.show("预览更新包失败: ${err.message}")
            }
        }
    }

    fun inspectHealthIssueLogs(
        sessionId: String,
        itemId: String,
        detail: String = "",
        onLoaded: (String) -> Unit
    ) {
        if (sessionId.isBlank() || itemId.isBlank()) return
        val ticket = epoch.get()
        _state.update { it.copy(healthCopyingLogItemBySession = it.healthCopyingLogItemBySession + (sessionId to itemId)) }
        scope.launch {
            val res = core.opsHealthInspectIssueLogs(sessionId, itemId, detail)
            if (ticket != epoch.get()) return@launch
            _state.update { it.copy(healthCopyingLogItemBySession = it.healthCopyingLogItemBySession - sessionId) }
            res.onSuccess { logs ->
                val clean = logs.trim()
                if (clean.isEmpty()) {
                    toaster.show("未采集到相关日志")
                } else {
                    onLoaded(clean)
                    toaster.show("已复制异常日志")
                }
            }.onFailure { err ->
                toaster.show("采集日志失败: ${err.message}")
            }
        }
    }

    fun runSafeHealthCleanup(
        sessionId: String,
        actionIds: Collection<String>,
        onDone: (Boolean) -> Unit = {}
    ) {
        val safeIds = filterMobileSafeCleanupActions(actionIds)
        if (sessionId.isBlank() || safeIds.isEmpty() || sessionId in _state.value.healthBusyActionBySession) {
            onDone(false)
            return
        }
        val ticket = epoch.get()
        _state.update {
            it.copy(
                healthBusyActionBySession = it.healthBusyActionBySession + (sessionId to "cleanup"),
                healthProgressBySession = it.healthProgressBySession + (sessionId to emptyList()),
                healthLastResultsBySession = it.healthLastResultsBySession - sessionId
            )
        }
        scope.launch {
            val res = core.opsHealthOptimize(sessionId, safeIds)
            if (ticket != epoch.get()) return@launch
            res.onSuccess { opt ->
                val okCount = opt.results.count { it.ok }
                val failCount = opt.results.size - okCount
                _state.update { st ->
                    val nextReports = if (opt.report.supported) {
                        val norm = if (opt.report.sessionId.isBlank()) opt.report.copy(sessionId = sessionId) else opt.report
                        st.healthReportsBySession + (sessionId to norm)
                    } else {
                        st.healthReportsBySession
                    }
                    st.copy(
                        healthReportsBySession = nextReports,
                        healthBusyActionBySession = st.healthBusyActionBySession - sessionId,
                        healthLastResultsBySession = st.healthLastResultsBySession + (sessionId to opt.results)
                    )
                }
                if (failCount == 0) {
                    toaster.show("清理完成（$okCount 项）")
                } else {
                    toaster.show("清理结束：成功 $okCount 项，失败 $failCount 项")
                }
                onDone(failCount == 0)
            }.onFailure { err ->
                _state.update { it.copy(healthBusyActionBySession = it.healthBusyActionBySession - sessionId) }
                toaster.show("清理失败: ${err.message}")
                onDone(false)
            }
        }
    }

    fun runStandaloneHealthAction(
        sessionId: String,
        actionId: String,
        onDone: (Boolean) -> Unit = {}
    ) {
        val cleanId = actionId.trim()
        if (sessionId.isBlank() || !isMobileStandaloneActionAllowed(cleanId) || sessionId in _state.value.healthBusyActionBySession) {
            onDone(false)
            return
        }
        val title = healthActionTitle(cleanId)
        val ticket = epoch.get()
        _state.update {
            it.copy(
                healthBusyActionBySession = it.healthBusyActionBySession + (sessionId to cleanId),
                healthProgressBySession = it.healthProgressBySession + (sessionId to emptyList()),
                healthLastResultsBySession = it.healthLastResultsBySession - sessionId
            )
        }
        scope.launch {
            val res = core.opsHealthOptimize(sessionId, listOf(cleanId))
            if (ticket != epoch.get()) return@launch
            res.onSuccess { opt ->
                val ok = opt.results.isNotEmpty() && opt.results.all { it.ok }
                _state.update { st ->
                    val nextReports = if (opt.report.supported) {
                        val norm = if (opt.report.sessionId.isBlank()) opt.report.copy(sessionId = sessionId) else opt.report
                        st.healthReportsBySession + (sessionId to norm)
                    } else {
                        st.healthReportsBySession
                    }
                    st.copy(
                        healthReportsBySession = nextReports,
                        healthBusyActionBySession = st.healthBusyActionBySession - sessionId,
                        healthLastResultsBySession = st.healthLastResultsBySession + (sessionId to opt.results),
                        healthUpdatePreviewBySession = st.healthUpdatePreviewBySession - sessionId
                    )
                }
                if (ok) {
                    toaster.show(if (cleanId == "reboot_server") "已发送重启指令" else "${title}完成")
                } else {
                    val err = opt.results.firstOrNull { !it.ok }?.error?.ifBlank { null }
                    toaster.show(err ?: "${title}失败")
                }
                onDone(ok)
            }.onFailure { err ->
                _state.update { it.copy(healthBusyActionBySession = it.healthBusyActionBySession - sessionId) }
                toaster.show("${title}失败: ${err.message}")
                onDone(false)
            }
        }
    }

    fun toast(message: String) = toaster.show(message)
}
