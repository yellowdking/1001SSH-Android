package com.ssh1001.app.features.ops

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ssh1001.app.core.HealthActionProgressEvent
import com.ssh1001.app.core.HealthActionResult
import com.ssh1001.app.core.HealthCheckItem
import com.ssh1001.app.core.HealthUpdatePreview
import com.ssh1001.app.core.ServerHealthReport
import com.ssh1001.app.shared.components.AgBadge
import com.ssh1001.app.shared.components.AgConfirmDialog
import com.ssh1001.app.shared.components.AgFilterChip
import com.ssh1001.app.shared.components.AgIcons
import com.ssh1001.app.shared.theme.AgAccent
import com.ssh1001.app.shared.theme.AgBg
import com.ssh1001.app.shared.theme.AgBorder
import com.ssh1001.app.shared.theme.AgCyan
import com.ssh1001.app.shared.theme.AgDanger
import com.ssh1001.app.shared.theme.AgElevated
import com.ssh1001.app.shared.theme.AgMuted
import com.ssh1001.app.shared.theme.AgSuccess
import com.ssh1001.app.shared.theme.AgText
import com.ssh1001.app.shared.theme.AgViolet
import com.ssh1001.app.shared.theme.AgWarning
import com.ssh1001.app.shared.theme.MonoFontFamily

private data class PendingHealthConfirm(
    val actionId: String,
    val title: String,
    val message: String,
    val confirmLabel: String,
    val dangerous: Boolean
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OpsHealthTab(
    ops: OpsStore,
    sessionId: String,
    report: ServerHealthReport?,
    loading: Boolean,
    refreshingIndex: Boolean,
    error: String,
    busyActionId: String?,
    progressList: List<HealthActionProgressEvent>,
    lastResults: List<HealthActionResult>,
    copyingLogItemId: String?,
    updatePreview: HealthUpdatePreview?,
    previewLoading: Boolean,
    onOpenContainers: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val view = LocalView.current
    val isBusy = busyActionId != null
    val isUpgradeBusy = isMobileUpgradeAction(busyActionId)

    var selectedCleanupIds by remember(sessionId) { mutableStateOf<Set<String>>(emptySet()) }
    var showOkItems by remember(sessionId) { mutableStateOf(false) }
    var previewExpanded by remember(sessionId) { mutableStateOf(false) }
    var previewFilter by remember(sessionId) { mutableStateOf("all") }
    var expandedResultActionId by remember(sessionId) { mutableStateOf<String?>(null) }
    var pendingConfirm by remember(sessionId) { mutableStateOf<PendingHealthConfirm?>(null) }

    DisposableEffect(view, isUpgradeBusy) {
        if (isUpgradeBusy) {
            view.keepScreenOn = true
        }
        onDispose {
            if (isUpgradeBusy) {
                view.keepScreenOn = false
            }
        }
    }

    LaunchedEffect(report?.checkedAt, report?.items) {
        if (report != null && report.supported) {
            selectedCleanupIds = defaultMobileCleanupSelection(report)
        }
    }

    LaunchedEffect(lastResults) {
        val failed = lastResults.firstOrNull { !it.ok }
        if (failed != null) {
            expandedResultActionId = failed.actionId
        }
    }

    if (loading && report == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = AgAccent)
        }
        return
    }

    if (report == null) {
        HealthErrorState(
            message = error.ifBlank { "尚未获取自检结果" },
            loading = loading,
            onRetry = { ops.loadHealthReport(sessionId) }
        )
        return
    }

    if (!report.supported) {
        HealthErrorState(
            message = "当前系统暂不支持自检",
            loading = loading,
            onRetry = { ops.loadHealthReport(sessionId) }
        )
        return
    }

    val alertItems = remember(report) { selectMobileAlertItems(report) }
    val cleanupItems = remember(report) { selectMobileSafeCleanupItems(report) }
    val okItems = remember(report) { selectMobileOkItems(report) }
    val canMutate = report.isRoot || report.hasSudoNoPass
    val hasUpdates = report.totalUpdates > 0 || report.securityUpdates > 0 || report.hasKernelUpdate

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        HealthMetaCard(
            report = report,
            loading = loading,
            busy = isBusy,
            onRefresh = { ops.loadHealthReport(sessionId) }
        )

        if (error.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = AgDanger.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, AgDanger.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = error,
                    color = AgDanger,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        if (alertItems.isEmpty() && !hasUpdates && cleanupItems.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = AgElevated,
                border = BorderStroke(1.dp, AgBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(Modifier.size(8.dp).background(AgSuccess, CircleShape))
                    Text("运行正常", color = AgText, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        if (alertItems.isNotEmpty()) {
            HealthAlertsCard(
                items = alertItems,
                canMutate = canMutate,
                busy = isBusy,
                copyingLogItemId = copyingLogItemId,
                onCopyLogs = { item ->
                    ops.inspectHealthIssueLogs(sessionId, item.id, item.detail) { logs ->
                        clipboard.setText(AnnotatedString(logs))
                    }
                },
                onRequestReboot = {
                    pendingConfirm = PendingHealthConfirm(
                        actionId = "reboot_server",
                        title = "重启服务器",
                        message = "确定立即重启？当前连接将中断",
                        confirmLabel = "重启",
                        dangerous = true
                    )
                },
                onOpenContainers = onOpenContainers
            )
        }

        if (hasUpdates) {
            HealthUpdatesCard(
                report = report,
                canMutate = canMutate,
                busyActionId = busyActionId,
                refreshingIndex = refreshingIndex,
                previewExpanded = previewExpanded,
                previewFilter = previewFilter,
                updatePreview = updatePreview,
                previewLoading = previewLoading,
                onRefreshIndex = { ops.loadHealthReport(sessionId, deep = true, refreshIndex = true) },
                onTogglePreview = {
                    val next = !previewExpanded
                    previewExpanded = next
                    if (next && updatePreview == null && !previewLoading) {
                        ops.loadHealthUpdatePreview(sessionId)
                    }
                },
                onPreviewFilterChange = { previewFilter = it },
                onRequestUpgrade = { actionId ->
                    pendingConfirm = buildUpgradeConfirm(report, actionId)
                }
            )
        }

        if (cleanupItems.isNotEmpty()) {
            HealthDiskCleanupCard(
                items = cleanupItems,
                selectedIds = selectedCleanupIds,
                canMutate = canMutate,
                busyActionId = busyActionId,
                onToggleSelect = { actionId ->
                    selectedCleanupIds = if (actionId in selectedCleanupIds) {
                        selectedCleanupIds - actionId
                    } else {
                        selectedCleanupIds + actionId
                    }
                },
                onRunCleanup = {
                    ops.runSafeHealthCleanup(sessionId, filterMobileSafeCleanupActions(selectedCleanupIds))
                }
            )
        }

        if (isBusy || lastResults.isNotEmpty()) {
            HealthExecutionStatusCard(
                busyActionId = busyActionId,
                progressList = progressList,
                lastResults = lastResults,
                expandedResultActionId = expandedResultActionId,
                onToggleResultExpand = { actionId ->
                    expandedResultActionId = if (expandedResultActionId == actionId) null else actionId
                },
                onCopyOutput = { text ->
                    clipboard.setText(AnnotatedString(text))
                    ops.toast("已复制")
                }
            )
        }

        if (okItems.isNotEmpty()) {
            HealthOkItemsCard(
                items = okItems,
                expanded = showOkItems,
                onToggle = { showOkItems = !showOkItems }
            )
        }
    }

    pendingConfirm?.let { confirm ->
        AgConfirmDialog(
            title = confirm.title,
            message = confirm.message,
            confirmLabel = confirm.confirmLabel,
            dangerous = confirm.dangerous,
            onConfirm = {
                val targetId = confirm.actionId
                pendingConfirm = null
                ops.runStandaloneHealthAction(sessionId, targetId)
            },
            onDismiss = { pendingConfirm = null }
        )
    }
}

private fun buildUpgradeConfirm(report: ServerHealthReport, actionId: String): PendingHealthConfirm =
    when (actionId) {
        "upgrade_security" -> PendingHealthConfirm(
            actionId = actionId,
            title = "安全更新",
            message = "安装 ${report.securityUpdates} 项安全更新（不含内核）",
            confirmLabel = "更新",
            dangerous = false
        )
        "upgrade_kernel" -> PendingHealthConfirm(
            actionId = actionId,
            title = "内核更新",
            message = "${report.kernelUpdatePkg.ifBlank { "安装最新内核" }}，更新后需重启生效",
            confirmLabel = "更新",
            dangerous = true
        )
        else -> PendingHealthConfirm(
            actionId = "upgrade_all",
            title = "全部更新",
            message = if (report.hasKernelUpdate) {
                "更新全部 ${report.totalUpdates} 项软件包（含内核，更新后需重启）"
            } else {
                "更新全部 ${report.totalUpdates} 项软件包"
            },
            confirmLabel = "更新",
            dangerous = report.hasKernelUpdate
        )
    }

@Composable
private fun HealthErrorState(
    message: String,
    loading: Boolean,
    onRetry: () -> Unit
) {
    Box(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(text = message, color = AgMuted, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = onRetry, enabled = !loading) {
                Text(if (loading) "自检中..." else "重新自检", color = AgText)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HealthMetaCard(
    report: ServerHealthReport,
    loading: Boolean,
    busy: Boolean,
    onRefresh: () -> Unit
) {
    val permLabel = when {
        report.isRoot -> "root"
        report.hasSudoNoPass -> "sudo"
        else -> "只读权限"
    }
    val permColor = if (report.isRoot || report.hasSudoNoPass) AgSuccess else AgWarning

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgElevated,
        border = BorderStroke(1.dp, AgBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = report.osName.ifBlank { "Linux" },
                    color = AgText,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (report.kernel.isNotBlank()) {
                        AgBadge(text = report.kernel, color = AgMuted)
                    }
                    AgBadge(text = permLabel, color = permColor)
                }
            }
            OutlinedButton(
                onClick = onRefresh,
                enabled = !loading && !busy,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(if (loading) "自检中" else "重新自检", fontSize = 12.sp, color = AgText)
            }
        }
    }
}

@Composable
private fun HealthAlertsCard(
    items: List<HealthCheckItem>,
    canMutate: Boolean,
    busy: Boolean,
    copyingLogItemId: String?,
    onCopyLogs: (HealthCheckItem) -> Unit,
    onRequestReboot: () -> Unit,
    onOpenContainers: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgElevated,
        border = BorderStroke(1.dp, AgBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text = "异常与提醒 (${items.size})", style = MaterialTheme.typography.titleSmall, color = AgText)
            items.forEachIndexed { idx, item ->
                if (idx > 0) HorizontalDivider(color = AgBorder.copy(alpha = 0.6f))
                HealthAlertRow(
                    item = item,
                    canMutate = canMutate,
                    busy = busy,
                    copying = copyingLogItemId == item.id,
                    onCopyLogs = { onCopyLogs(item) },
                    onRequestReboot = onRequestReboot,
                    onOpenContainers = onOpenContainers
                )
            }
        }
    }
}

@Composable
private fun HealthAlertRow(
    item: HealthCheckItem,
    canMutate: Boolean,
    busy: Boolean,
    copying: Boolean,
    onCopyLogs: () -> Unit,
    onRequestReboot: () -> Unit,
    onOpenContainers: () -> Unit
) {
    val dotColor = severityColor(item.severity)
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(7.dp)
                .background(dotColor, CircleShape)
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(item.title, color = AgText, style = MaterialTheme.typography.bodyMedium)
            if (item.statusText.isNotBlank()) {
                Text(item.statusText, color = dotColor, style = MaterialTheme.typography.bodySmall)
            }
            if (item.detail.isNotBlank()) {
                Text(
                    text = item.detail,
                    color = AgMuted,
                    fontFamily = MonoFontFamily,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (item.id == "docker_unhealthy") {
                TextButton(
                    onClick = onOpenContainers,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("容器", fontSize = 11.sp, color = AgCyan)
                }
            }
            if (item.id == "reboot_required" && canMutate) {
                OutlinedButton(
                    onClick = onRequestReboot,
                    enabled = !busy,
                    border = BorderStroke(1.dp, AgDanger.copy(alpha = 0.6f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                ) {
                    Text("重启服务器", fontSize = 11.sp, color = AgDanger)
                }
            } else if (supportsIssueLogCopy(item)) {
                OutlinedButton(
                    onClick = onCopyLogs,
                    enabled = !copying,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    if (copying) {
                        CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp, color = AgAccent)
                    } else {
                        Icon(AgIcons.ContentCopy, contentDescription = null, tint = AgMuted, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("复制日志", fontSize = 11.sp, color = AgText)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HealthUpdatesCard(
    report: ServerHealthReport,
    canMutate: Boolean,
    busyActionId: String?,
    refreshingIndex: Boolean,
    previewExpanded: Boolean,
    previewFilter: String,
    updatePreview: HealthUpdatePreview?,
    previewLoading: Boolean,
    onRefreshIndex: () -> Unit,
    onTogglePreview: () -> Unit,
    onPreviewFilterChange: (String) -> Unit,
    onRequestUpgrade: (String) -> Unit
) {
    val busy = busyActionId != null

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgElevated,
        border = BorderStroke(1.dp, AgBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("系统更新", style = MaterialTheme.typography.titleSmall, color = AgText)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (report.pkgIndexStale && canMutate) {
                        TextButton(
                            onClick = onRefreshIndex,
                            enabled = !busy && !refreshingIndex,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(if (refreshingIndex) "刷新中" else "刷新索引", fontSize = 11.sp, color = AgCyan)
                        }
                    }
                    TextButton(
                        onClick = onTogglePreview,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(if (previewExpanded) "收起" else "预览", fontSize = 11.sp, color = AgMuted)
                        Icon(
                            imageVector = if (previewExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                            contentDescription = null,
                            tint = AgMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (report.securityUpdates > 0) {
                    AgBadge(text = "安全更新 ${report.securityUpdates}", color = AgWarning)
                }
                if (report.hasKernelUpdate) {
                    AgBadge(text = "含内核更新", color = AgViolet)
                }
                if (report.totalUpdates > 0) {
                    AgBadge(text = "可更新 ${report.totalUpdates}", color = AgCyan)
                }
                if (report.pkgIndexStale) {
                    AgBadge(text = "索引已旧", color = AgMuted)
                }
                if (!canMutate) {
                    AgBadge(text = "只读权限", color = AgWarning)
                }
            }

            if (previewExpanded) {
                HealthUpdatePreviewSection(
                    preview = updatePreview,
                    loading = previewLoading,
                    filter = previewFilter,
                    onFilterChange = onPreviewFilterChange
                )
            }

            if (canMutate) {
                val showSecurity = report.securityUpdates > 0
                val showKernel = report.hasKernelUpdate
                val showAll = report.totalUpdates > 0

                if (showSecurity) {
                    Button(
                        onClick = { onRequestUpgrade("upgrade_security") },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = AgAccent),
                        modifier = Modifier.fillMaxWidth().height(38.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        if (busyActionId == "upgrade_security") {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(6.dp))
                            Text("更新中...", color = Color.White, fontSize = 12.sp)
                        } else {
                            Text("安全更新", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }

                if (showKernel || showAll) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (showKernel) {
                            OutlinedButton(
                                onClick = { onRequestUpgrade("upgrade_kernel") },
                                enabled = !busy,
                                border = BorderStroke(1.dp, AgViolet.copy(alpha = 0.6f)),
                                modifier = Modifier.weight(1f).height(38.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = if (busyActionId == "upgrade_kernel") "更新中..." else "内核更新",
                                    color = AgViolet,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        if (showAll) {
                            OutlinedButton(
                                onClick = { onRequestUpgrade("upgrade_all") },
                                enabled = !busy,
                                modifier = Modifier.weight(1f).height(38.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = if (busyActionId == "upgrade_all") "更新中..." else "全部更新",
                                    color = AgText,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HealthUpdatePreviewSection(
    preview: HealthUpdatePreview?,
    loading: Boolean,
    filter: String,
    onFilterChange: (String) -> Unit
) {
    if (loading && preview == null) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = AgAccent)
        }
        return
    }
    val pkgs = preview?.packages.orEmpty()
    if (pkgs.isEmpty()) {
        Text("暂无可预览包列表", color = AgMuted, style = MaterialTheme.typography.bodySmall)
        return
    }
    val hasSec = pkgs.any { it.security }
    val hasKern = pkgs.any { it.kernel }
    val filtered = when (filter) {
        "security" -> pkgs.filter { it.security }
        "kernel" -> pkgs.filter { it.kernel }
        else -> pkgs
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (hasSec || hasKern) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AgFilterChip(selected = filter == "all", onClick = { onFilterChange("all") }, label = "全部 ${pkgs.size}")
                if (hasSec) {
                    AgFilterChip(
                        selected = filter == "security",
                        onClick = { onFilterChange("security") },
                        label = "安全 ${pkgs.count { it.security }}",
                        selectedColor = AgWarning
                    )
                }
                if (hasKern) {
                    AgFilterChip(
                        selected = filter == "kernel",
                        onClick = { onFilterChange("kernel") },
                        label = "内核 ${pkgs.count { it.kernel }}",
                        selectedColor = AgViolet
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 180.dp)
                .background(AgBg, RoundedCornerShape(8.dp))
                .padding(8.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                filtered.forEach { pkg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = pkg.name,
                            color = AgText,
                            fontFamily = MonoFontFamily,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (pkg.kernel) AgBadge(text = "内核", color = AgViolet)
                        if (pkg.security) AgBadge(text = "安全", color = AgWarning)
                        if (pkg.highImpact && !pkg.kernel) AgBadge(text = "关键", color = AgDanger)
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthDiskCleanupCard(
    items: List<HealthCheckItem>,
    selectedIds: Set<String>,
    canMutate: Boolean,
    busyActionId: String?,
    onToggleSelect: (String) -> Unit,
    onRunCleanup: () -> Unit
) {
    val busy = busyActionId != null
    val cleaning = busyActionId == "cleanup"
    val validSelectedCount = items.count { it.actionId in selectedIds }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgElevated,
        border = BorderStroke(1.dp, AgBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("磁盘清理", style = MaterialTheme.typography.titleSmall, color = AgText)
                if (!canMutate) {
                    AgBadge(text = "只读权限", color = AgWarning)
                }
            }

            items.forEach { item ->
                val checked = item.actionId in selectedIds
                val reclaim = formatHealthBytes(item.reclaimBytes)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = canMutate && !busy) { onToggleSelect(item.actionId) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = checked,
                        enabled = canMutate && !busy,
                        onCheckedChange = { onToggleSelect(item.actionId) },
                        colors = CheckboxDefaults.colors(checkedColor = AgAccent, uncheckedColor = AgMuted)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.title, color = AgText, style = MaterialTheme.typography.bodyMedium)
                        if (item.statusText.isNotBlank()) {
                            Text(item.statusText, color = AgMuted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (reclaim.isNotEmpty()) {
                        AgBadge(text = reclaim, color = AgCyan)
                    }
                }
            }

            Button(
                onClick = onRunCleanup,
                enabled = canMutate && !busy && validSelectedCount > 0,
                colors = ButtonDefaults.buttonColors(containerColor = AgAccent),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (cleaning) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(8.dp))
                    Text("清理中...", color = Color.White)
                } else {
                    Text("清理所选 ($validSelectedCount)", color = Color.White)
                }
            }
        }
    }
}

@Composable
private fun HealthExecutionStatusCard(
    busyActionId: String?,
    progressList: List<HealthActionProgressEvent>,
    lastResults: List<HealthActionResult>,
    expandedResultActionId: String?,
    onToggleResultExpand: (String) -> Unit,
    onCopyOutput: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgElevated,
        border = BorderStroke(1.dp, AgBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (busyActionId != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = AgCyan)
                    Text(
                        text = "${healthActionTitle(busyActionId)}进行中...",
                        color = AgCyan,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                progressList.forEach { ev ->
                    val color = when (ev.status) {
                        "done" -> AgSuccess
                        "error" -> AgDanger
                        else -> AgCyan
                    }
                    Text(
                        text = "${ev.title.ifBlank { ev.actionId }} · ${ev.message.ifBlank { ev.status }}",
                        color = color,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } else {
                lastResults.forEach { res ->
                    val expanded = expandedResultActionId == res.actionId
                    val hasLog = res.output.isNotBlank() || res.error.isNotBlank()
                    val statusColor = if (res.ok) AgSuccess else AgDanger
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = hasLog) { onToggleResultExpand(res.actionId) },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${res.title.ifBlank { res.actionId }} · ${if (res.ok) "完成" else "失败"}",
                                color = statusColor,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            if (hasLog) {
                                Text(text = if (expanded) "收起" else "详情", color = AgMuted, fontSize = 11.sp)
                            }
                        }
                        if (expanded && hasLog) {
                            val combined = listOf(res.error, res.output).filter { it.isNotBlank() }.joinToString("\n")
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(AgBg, RoundedCornerShape(8.dp))
                                    .padding(8.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = combined,
                                        color = AgText,
                                        fontFamily = MonoFontFamily,
                                        fontSize = 11.sp
                                    )
                                    TextButton(
                                        onClick = { onCopyOutput(combined) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                    ) {
                                        Text("复制", fontSize = 11.sp, color = AgCyan)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthOkItemsCard(
    items: List<HealthCheckItem>,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = AgElevated,
        border = BorderStroke(1.dp, AgBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("正常项 (${items.size})", style = MaterialTheme.typography.titleSmall, color = AgMuted)
                Icon(
                    imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = AgMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (expanded) {
                items.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(Modifier.size(6.dp).background(AgSuccess, CircleShape))
                        Text(
                            text = item.title,
                            color = AgText,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = item.statusText,
                            color = AgMuted,
                            fontFamily = MonoFontFamily,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private fun severityColor(severity: String): Color = when (severity) {
    "critical" -> AgDanger
    "warn" -> AgWarning
    "info" -> AgCyan
    else -> AgSuccess
}
