package com.ssh1001.app.features.ops

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ssh1001.app.core.DockerContainerItem
import com.ssh1001.app.core.DockerContainerUpdateStatus
import com.ssh1001.app.core.DockerUpdateSummary
import com.ssh1001.app.core.ListeningPortItem
import com.ssh1001.app.core.OpsSnapshot
import com.ssh1001.app.core.ProcessItem
import com.ssh1001.app.core.SetipServerConfig
import com.ssh1001.app.shared.components.AgBadge
import com.ssh1001.app.shared.components.AgConfirmDialog
import com.ssh1001.app.shared.components.AgEmptyState
import com.ssh1001.app.shared.components.AgIcons
import com.ssh1001.app.shared.components.AgTextField
import com.ssh1001.app.shared.theme.AgAccent
import com.ssh1001.app.shared.theme.AgBg
import com.ssh1001.app.shared.theme.AgBorder
import com.ssh1001.app.shared.theme.AgCyan
import com.ssh1001.app.shared.theme.AgDanger
import com.ssh1001.app.shared.theme.AgElevated
import com.ssh1001.app.shared.theme.AgMuted
import com.ssh1001.app.shared.theme.AgPanel
import com.ssh1001.app.shared.theme.AgSuccess
import com.ssh1001.app.shared.theme.AgText
import com.ssh1001.app.shared.theme.AgWarning
import com.ssh1001.app.shared.theme.MonoFontFamily
import java.util.Locale

const val OPS_TAB_HEALTH = 0
const val OPS_TAB_PORTS = 1
const val OPS_TAB_PROCESSES = 2
const val OPS_TAB_CONTAINERS = 3
const val OPS_TAB_SETIP = 4
const val OPS_TAB_PROXY = 5

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OpsSheet(
    ops: OpsStore,
    sessionId: String,
    serverId: String = "",
    serverName: String,
    initialTabIndex: Int = OPS_TAB_HEALTH,
    onDismiss: () -> Unit
) {
    val state by ops.state.collectAsStateWithLifecycle()
    val snap = state.snapshots[sessionId]
    val loading = sessionId in state.loadingSessions
    val healthReport = state.healthReportsBySession[sessionId]
    val healthLoading = sessionId in state.healthLoadingSessions
    val healthRefreshingIndex = sessionId in state.healthRefreshingIndexSessions
    val healthError = state.healthErrorBySession[sessionId].orEmpty()
    val healthBusyActionId = state.healthBusyActionBySession[sessionId]
    val healthProgress = state.healthProgressBySession[sessionId].orEmpty()
    val healthLastResults = state.healthLastResultsBySession[sessionId].orEmpty()
    val healthCopyingLogItemId = state.healthCopyingLogItemBySession[sessionId]
    val healthUpdatePreview = state.healthUpdatePreviewBySession[sessionId]
    val healthPreviewLoading = sessionId in state.healthPreviewLoadingSessions
    val setipLoading = sessionId in state.setipLoadingSessions
    val proxyLoading = sessionId in state.proxyLoadingSessions
    val proxyBusy = sessionId in state.proxyBusySessions
    val proxyDownloadBusy = sessionId in state.proxyDownloadBusySessions
    val proxyPullBusy = sessionId in state.proxyPullBusySessions
    val proxyPullStatus = state.proxyPullStatusBySession[sessionId]
    val dockerUpdates = state.dockerUpdatesBySession[sessionId]
    val dockerChecking = sessionId in state.checkingDockerUpdatesSessions
    val dockerPostUpdateWarning = state.dockerPostUpdateWarningBySession[sessionId].orEmpty()
    val clipboard = LocalClipboardManager.current
    var tabIndex by remember(sessionId, initialTabIndex) { mutableIntStateOf(initialTabIndex.coerceIn(OPS_TAB_HEALTH, OPS_TAB_PROXY)) }
    var searchQuery by remember(sessionId) { mutableStateOf("") }
    var pullImageInput by remember(sessionId) { mutableStateOf("") }
    var confirmKillProcess by remember(sessionId) { mutableStateOf<Pair<ProcessItem, Boolean>?>(null) }

    LaunchedEffect(ops, sessionId) {
        ops.inspect(sessionId)
    }
    LaunchedEffect(ops, sessionId, serverId, tabIndex, snap?.dockerAvailable) {
        when (tabIndex) {
            OPS_TAB_HEALTH -> if (sessionId !in state.healthReportsBySession && !healthLoading) {
                ops.loadHealthReport(sessionId)
            }
            OPS_TAB_CONTAINERS -> if (snap?.dockerAvailable == true && sessionId !in state.dockerUpdatesBySession && !dockerChecking) {
                ops.checkDockerUpdates(sessionId)
            }
            OPS_TAB_SETIP -> if (sessionId !in state.setipInspectBySession && !setipLoading) {
                ops.loadSetipState(sessionId, serverId)
            }
            OPS_TAB_PROXY -> if (!proxyLoading) {
                ops.loadSessionProxyStatus(sessionId)
            }
        }
    }

    val q = remember(searchQuery) { searchQuery.trim().lowercase() }
    val filteredSnap = remember(snap, q) {
        val base = snap ?: OpsSnapshot()
        if (q.isEmpty()) base
        else base.copy(
            ports = base.ports.filter {
                it.port.toString().contains(q) ||
                    it.localAddr.lowercase().contains(q) ||
                    it.process.lowercase().contains(q) ||
                    it.proto.lowercase().contains(q) ||
                    it.pid.toString().contains(q)
            },
            processes = base.processes.filter {
                it.command.lowercase().contains(q) ||
                    it.user.lowercase().contains(q) ||
                    it.pid.toString().contains(q)
            },
            containers = base.containers.filter {
                it.name.lowercase().contains(q) ||
                    it.image.lowercase().contains(q) ||
                    it.id.lowercase().contains(q) ||
                    it.ports.lowercase().contains(q)
            }
        )
    }

    val tabTitles = listOf(
        if (healthReport != null && healthReport.issueCount > 0) "自检(${healthReport.issueCount})" else "自检",
        if (snap != null) "端口(${filteredSnap.ports.size})" else "端口",
        if (snap != null) "进程(${filteredSnap.processes.size})" else "进程",
        if (snap != null) "容器(${filteredSnap.containers.size})" else "容器",
        "区域限制",
        "代理加速"
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = AgPanel
    ) {
        Column(modifier = Modifier.fillMaxWidth().fillMaxHeight(0.82f)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (serverName.isNotBlank()) "运维 · $serverName" else "运维",
                    style = MaterialTheme.typography.titleMedium,
                    color = AgText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        when (tabIndex) {
                            OPS_TAB_HEALTH -> ops.loadHealthReport(sessionId)
                            OPS_TAB_CONTAINERS -> {
                                ops.inspect(sessionId, "docker")
                                ops.checkDockerUpdates(sessionId, force = true)
                            }
                            OPS_TAB_SETIP -> ops.loadSetipState(sessionId, serverId)
                            OPS_TAB_PROXY -> ops.loadSessionProxyStatus(sessionId)
                            else -> ops.inspect(sessionId)
                        }
                    },
                    enabled = when (tabIndex) {
                        OPS_TAB_HEALTH -> !healthLoading && healthBusyActionId == null
                        OPS_TAB_SETIP -> !setipLoading && !state.setipBusy
                        OPS_TAB_PROXY -> !proxyLoading && !proxyBusy
                        else -> !loading
                    }
                ) {
                    val refreshing = when (tabIndex) {
                        OPS_TAB_HEALTH -> healthLoading
                        OPS_TAB_SETIP -> setipLoading
                        OPS_TAB_PROXY -> proxyLoading
                        else -> loading
                    }
                    if (refreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = AgAccent)
                    } else {
                        Icon(Icons.Rounded.Refresh, "刷新", tint = AgMuted)
                    }
                }
            }

            ScrollableTabRow(
                selectedTabIndex = tabIndex,
                containerColor = AgPanel,
                contentColor = AgAccent,
                edgePadding = 8.dp
            ) {
                tabTitles.forEachIndexed { idx, title ->
                    Tab(
                        selected = tabIndex == idx,
                        onClick = { tabIndex = idx },
                        text = {
                            Text(
                                text = title,
                                color = if (tabIndex == idx) AgText else AgMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }

            if (tabIndex in OPS_TAB_PORTS..OPS_TAB_CONTAINERS) {
                Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    AgTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = "搜索"
                    )
                }
            }

            if (tabIndex == OPS_TAB_HEALTH) {
                OpsHealthTab(
                    ops = ops,
                    sessionId = sessionId,
                    report = healthReport,
                    loading = healthLoading,
                    refreshingIndex = healthRefreshingIndex,
                    error = healthError,
                    busyActionId = healthBusyActionId,
                    progressList = healthProgress,
                    lastResults = healthLastResults,
                    copyingLogItemId = healthCopyingLogItemId,
                    updatePreview = healthUpdatePreview,
                    previewLoading = healthPreviewLoading,
                    onOpenContainers = { tabIndex = OPS_TAB_CONTAINERS }
                )
            } else if (tabIndex == OPS_TAB_SETIP) {
                OpsSetipTab(
                    ops = ops,
                    sessionId = sessionId,
                    serverId = serverId,
                    cacheStatus = state.setipCacheStatus,
                    inspectResult = state.setipInspectBySession[sessionId],
                    draft = state.setipDraftBySession[sessionId] ?: SetipServerConfig(serverId = serverId),
                    loading = setipLoading,
                    busy = state.setipBusy
                )
            } else if (tabIndex == OPS_TAB_PROXY) {
                OpsProxyTab(
                    ops = ops,
                    sessionId = sessionId,
                    proxyStatus = state.remoteProxyBySession[sessionId],
                    loading = proxyLoading,
                    proxyBusy = proxyBusy,
                    downloadBusy = proxyDownloadBusy,
                    downloadProgress = state.proxyDownloadProgressBySession[sessionId],
                    onDismissSheet = onDismiss
                )
            } else if (loading && snap == null) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = AgAccent)
                }
            } else {
                OpsTabBody(
                    tabIndex = tabIndex,
                    snapshot = filteredSnap,
                    actionBusy = state.actionBusy,
                    proxyPullBusy = proxyPullBusy,
                    proxyPullStatus = proxyPullStatus,
                    dockerUpdates = dockerUpdates,
                    dockerChecking = dockerChecking,
                    dockerPostUpdateWarning = dockerPostUpdateWarning,
                    onDismissDockerWarning = { ops.dismissDockerWarning(sessionId) },
                    pullImageInput = pullImageInput,
                    onPullImageInputChange = { pullImageInput = it },
                    onProxyPullImage = { img, dir ->
                        ops.proxyPullImage(sessionId, img, dir) { ok ->
                            if (ok && dir.isBlank() && img.trim() == pullImageInput.trim()) {
                                pullImageInput = ""
                            }
                        }
                    },
                    onDirectPullImage = { img, dir ->
                        ops.directPullImage(sessionId, img, dir) { ok ->
                            if (ok && dir.isBlank() && img.trim() == pullImageInput.trim()) {
                                pullImageInput = ""
                            }
                        }
                    },
                    onCheckDockerUpdates = { ops.checkDockerUpdates(sessionId, force = true) },
                    onUpdateAllDockerImages = { mode -> ops.updateAllDockerImages(sessionId, mode) },
                    onKillProcess = { proc, force -> confirmKillProcess = proc to force },
                    onDockerAction = { id, act -> ops.dockerAction(sessionId, id, act) },
                    onDockerLogs = { item ->
                        ops.loadDockerLogs(sessionId, item.id, item.name.ifBlank { item.id })
                    }
                )
            }
        }
    }

    confirmKillProcess?.let { (proc, force) ->
        AgConfirmDialog(
            title = if (force) "强制结束" else "结束进程",
            message = "PID ${proc.pid} (${proc.command.take(40)})",
            confirmLabel = if (force) "强制结束" else "结束",
            dangerous = true,
            onConfirm = {
                ops.killProcess(sessionId, proc.pid, force = force)
                confirmKillProcess = null
            },
            onDismiss = { confirmKillProcess = null }
        )
    }

    state.logsTitle?.let { title ->
        AlertDialog(
            onDismissRequest = { ops.dismissLogs() },
            containerColor = AgPanel,
            title = { Text("日志 · $title", color = AgText, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                if (state.logsLoading) {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = AgAccent)
                    }
                } else {
                    val logs = state.logsContent.orEmpty().ifBlank { "暂无日志" }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp)
                            .background(AgBg, RoundedCornerShape(8.dp))
                            .padding(8.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = logs,
                            fontFamily = MonoFontFamily,
                            fontSize = 11.sp,
                            color = AgText
                        )
                    }
                }
            },
            confirmButton = {
                val logs = state.logsContent.orEmpty()
                if (!state.logsLoading && logs.isNotEmpty()) {
                    Button(
                        onClick = {
                            clipboard.setText(AnnotatedString(logs))
                            ops.toast("已复制")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
                    ) {
                        Text("复制", color = Color.White)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { ops.dismissLogs() }) {
                    Text("关闭", color = AgMuted)
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OpsTabBody(
    tabIndex: Int,
    snapshot: OpsSnapshot,
    actionBusy: Boolean,
    proxyPullBusy: Boolean,
    proxyPullStatus: String?,
    dockerUpdates: DockerUpdateSummary?,
    dockerChecking: Boolean,
    dockerPostUpdateWarning: String,
    onDismissDockerWarning: () -> Unit,
    pullImageInput: String,
    onPullImageInputChange: (String) -> Unit,
    onProxyPullImage: (String, String) -> Unit,
    onDirectPullImage: (String, String) -> Unit,
    onCheckDockerUpdates: () -> Unit,
    onUpdateAllDockerImages: (String) -> Unit,
    onKillProcess: (ProcessItem, Boolean) -> Unit,
    onDockerAction: (containerId: String, action: String) -> Unit,
    onDockerLogs: (DockerContainerItem) -> Unit
) {
    when (tabIndex) {
        OPS_TAB_PORTS -> {
            if (snapshot.ports.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AgEmptyState(AgIcons.Dns, "暂无端口")
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(snapshot.ports, key = { "${it.proto}-${it.localAddr}-${it.port}-${it.pid}" }) { item ->
                        PortRow(item)
                    }
                }
            }
        }
        OPS_TAB_PROCESSES -> {
            if (snapshot.processes.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    AgEmptyState(AgIcons.Tune, "暂无进程")
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(snapshot.processes, key = { it.pid }) { proc ->
                        ProcessRow(
                            item = proc,
                            busy = actionBusy,
                            onKill = { onKillProcess(proc, false) },
                            onForceKill = { onKillProcess(proc, true) }
                        )
                    }
                }
            }
        }
        else -> {
            Column(Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AgTextField(
                        value = pullImageInput,
                        onValueChange = onPullImageInputChange,
                        label = "镜像名称",
                        placeholder = "nginx:alpine",
                        mono = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onDirectPullImage(pullImageInput, "") },
                            enabled = !proxyPullBusy && pullImageInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = AgSuccess),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (proxyPullBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text("直接拉取", color = Color.White, fontSize = 12.sp)
                        }
                        Button(
                            onClick = { onProxyPullImage(pullImageInput, "") },
                            enabled = !proxyPullBusy && pullImageInput.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = AgAccent),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (proxyPullBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                                Spacer(Modifier.width(6.dp))
                            }
                            Text("代理拉取", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }
                if (!proxyPullStatus.isNullOrBlank()) {
                    Text(
                        text = proxyPullStatus,
                        color = AgCyan,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
                    )
                }

                if (snapshot.dockerAvailable) {
                    val outdatedCount = remember(dockerUpdates) {
                        dockerUpdates?.items?.count { it.hasUpdate || it.localTagNewer } ?: 0
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = AgElevated,
                        border = BorderStroke(1.dp, AgBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = when {
                                    dockerChecking -> "正在检查镜像版本..."
                                    dockerUpdates != null && dockerUpdates.totalChecked > 0 ->
                                        if (outdatedCount > 0) "发现 $outdatedCount 个容器可更新"
                                        else "全部镜像已是最新（${dockerUpdates.totalChecked} 个容器）"
                                    else -> "镜像版本检查"
                                },
                                color = when {
                                    dockerChecking -> AgCyan
                                    dockerUpdates != null && outdatedCount > 0 -> AgWarning
                                    dockerUpdates != null && dockerUpdates.totalChecked > 0 -> AgSuccess
                                    else -> AgMuted
                                },
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                if (outdatedCount > 0) {
                                    TextButton(
                                        onClick = { onUpdateAllDockerImages("direct") },
                                        enabled = !proxyPullBusy && !dockerChecking,
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text("直接更新", color = AgSuccess, fontSize = 12.sp)
                                    }
                                    TextButton(
                                        onClick = { onUpdateAllDockerImages("proxy") },
                                        enabled = !proxyPullBusy && !dockerChecking,
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text("代理更新", color = AgWarning, fontSize = 12.sp)
                                    }
                                }
                                TextButton(
                                    onClick = onCheckDockerUpdates,
                                    enabled = !dockerChecking && !proxyPullBusy,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(if (dockerUpdates != null) "重新检查" else "检查更新", color = AgCyan, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                if (dockerPostUpdateWarning.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = AgWarning.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, AgWarning.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = dockerPostUpdateWarning,
                                color = AgWarning,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onDismissDockerWarning,
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text("关闭", color = AgWarning, fontSize = 11.sp)
                            }
                        }
                    }
                }

                if (snapshot.containers.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        AgEmptyState(
                            icon = AgIcons.Dns,
                            title = if (snapshot.dockerAvailable) "暂无容器" else "未检测到容器"
                        )
                    }
                } else {
                    val updateById = remember(dockerUpdates) {
                        dockerUpdates?.items?.associateBy { it.containerId }.orEmpty()
                    }
                    LazyColumn(
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(snapshot.containers, key = { it.id }) { item ->
                            val upd = updateById[item.id]
                            val targetImage = pickPreferredDockerImage(item.image, upd?.image)
                            val composeDir = item.composeDir.ifBlank { upd?.composeDir.orEmpty() }.trim()
                            ContainerRow(
                                item = item,
                                updateStatus = upd,
                                busy = actionBusy || proxyPullBusy,
                                onAction = { act -> onDockerAction(item.id, act) },
                                onDirectUpdate = { onDirectPullImage(targetImage, composeDir) },
                                onProxyUpdate = { onProxyPullImage(targetImage, composeDir) },
                                onLogs = { onDockerLogs(item) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PortRow(item: ListeningPortItem) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgElevated,
        border = BorderStroke(1.dp, AgBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                AgBadge(item.proto.uppercase(), AgCyan)
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${item.localAddr}:${item.port}",
                        fontFamily = MonoFontFamily,
                        fontSize = 12.sp,
                        color = AgText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.process.isNotBlank() || item.pid > 0) {
                        Text(
                            text = listOfNotNull(
                                item.process.takeIf { it.isNotBlank() },
                                item.pid.takeIf { it > 0 }?.let { "PID $it" }
                            ).joinToString(" · "),
                            fontFamily = MonoFontFamily,
                            fontSize = 11.sp,
                            color = AgMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessRow(
    item: ProcessItem,
    busy: Boolean,
    onKill: () -> Unit,
    onForceKill: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgElevated,
        border = BorderStroke(1.dp, AgBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.command.ifBlank { "PID ${item.pid}" },
                    fontFamily = MonoFontFamily,
                    fontSize = 12.sp,
                    color = AgText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "PID %d · %s · CPU %.1f%% · MEM %.1f%%",
                        item.pid,
                        item.user.ifBlank { "-" },
                        item.cpuPercent,
                        item.memPercent
                    ),
                    fontFamily = MonoFontFamily,
                    fontSize = 11.sp,
                    color = AgMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (item.pid > 1) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onKill, enabled = !busy, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                        Text("结束", color = AgWarning, fontSize = 12.sp)
                    }
                    TextButton(onClick = onForceKill, enabled = !busy, contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)) {
                        Text("强制结束", color = AgDanger, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContainerRow(
    item: DockerContainerItem,
    updateStatus: DockerContainerUpdateStatus? = null,
    busy: Boolean,
    onAction: (String) -> Unit,
    onDirectUpdate: () -> Unit,
    onProxyUpdate: () -> Unit,
    onLogs: () -> Unit
) {
    val running = item.state.equals("running", ignoreCase = true) ||
        item.status.startsWith("Up", ignoreCase = true)
    val stateColor = when {
        running -> AgSuccess
        item.state.equals("paused", ignoreCase = true) -> AgWarning
        else -> AgMuted
    }
    val preferredImage = pickPreferredDockerImage(item.image, updateStatus?.image)
    val composeDir = item.composeDir.ifBlank { updateStatus?.composeDir.orEmpty() }.trim()
    val displayImage = formatDockerImageName(preferredImage)
    val diff = formatDockerVersionDiff(
        imageStale = item.imageStale,
        localCreated = updateStatus?.localCreated?.ifBlank { item.imageCreated } ?: item.imageCreated,
        remoteCreated = updateStatus?.remoteCreated,
        hasUpdate = updateStatus?.hasUpdate ?: false,
        localTagNewer = updateStatus?.localTagNewer ?: false,
        checkError = updateStatus?.checkError,
        checked = updateStatus != null
    )
    val diffColor = when (diff.tone) {
        DockerDiffTone.AMBER -> AgWarning
        DockerDiffTone.CYAN -> AgCyan
        DockerDiffTone.EMERALD -> AgSuccess
        DockerDiffTone.NEUTRAL -> AgMuted
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgElevated,
        border = BorderStroke(1.dp, AgBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.name.ifBlank { item.id },
                    style = MaterialTheme.typography.titleSmall,
                    color = AgText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (diff.label.isNotEmpty()) {
                        AgBadge(diff.label, diffColor)
                    }
                    AgBadge(if (running) "运行中" else (item.state.ifBlank { "已停止" }), stateColor)
                }
            }
            Text(
                text = listOf(displayImage, item.status).filter { it.isNotBlank() }.joinToString(" · "),
                fontFamily = MonoFontFamily,
                fontSize = 11.sp,
                color = AgMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (diff.detail.isNotEmpty()) {
                Text(
                    text = diff.detail,
                    fontFamily = MonoFontFamily,
                    fontSize = 10.sp,
                    color = diffColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (item.ports.isNotBlank()) {
                Text(
                    text = item.ports,
                    fontFamily = MonoFontFamily,
                    fontSize = 10.sp,
                    color = AgCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                TextButton(onClick = onLogs) { Text("日志", color = AgCyan, fontSize = 12.sp) }
                if (preferredImage.isNotBlank() || composeDir.isNotBlank()) {
                    TextButton(onClick = onDirectUpdate, enabled = !busy) {
                        Text("直接更新", color = AgSuccess, fontSize = 12.sp)
                    }
                    TextButton(onClick = onProxyUpdate, enabled = !busy) {
                        Text("代理更新", color = AgCyan, fontSize = 12.sp)
                    }
                }
                if (running) {
                    TextButton(onClick = { onAction("restart") }, enabled = !busy) {
                        Text("重启", color = AgAccent, fontSize = 12.sp)
                    }
                    TextButton(onClick = { onAction("stop") }, enabled = !busy) {
                        Text("停止", color = AgDanger, fontSize = 12.sp)
                    }
                } else {
                    TextButton(onClick = { onAction("start") }, enabled = !busy) {
                        Text("启动", color = AgSuccess, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
