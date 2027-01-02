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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.ssh1001.app.core.HealthActionProgressEvent
import com.ssh1001.app.core.HealthActionResult
import com.ssh1001.app.core.HealthCheckItem
import com.ssh1001.app.core.ServerHealthReport
import com.ssh1001.app.shared.components.AgBadge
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OpsHealthTab(
    ops: OpsStore,
    sessionId: String,
    report: ServerHealthReport?,
    loading: Boolean,
    error: String,
    cleaning: Boolean,
    progressList: List<HealthActionProgressEvent>,
    lastResults: List<HealthActionResult>,
    copyingLogItemId: String?,
    onOpenContainers: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var selectedCleanupIds by remember(sessionId) { mutableStateOf<Set<String>>(emptySet()) }
    var showOkItems by remember(sessionId) { mutableStateOf(false) }
    var expandedResultActionId by remember(sessionId) { mutableStateOf<String?>(null) }

    LaunchedEffect(report?.checkedAt, report?.items) {
        if (report != null && report.supported) {
            selectedCleanupIds = defaultMobileCleanupSelection(report)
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
            cleaning = cleaning,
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
                copyingLogItemId = copyingLogItemId,
                onCopyLogs = { item ->
                    ops.inspectHealthIssueLogs(sessionId, item.id, item.detail) { logs ->
                        clipboard.setText(AnnotatedString(logs))
                    }
                },
                onOpenContainers = onOpenContainers
            )
        }

        if (hasUpdates) {
            HealthUpdatesReadOnlyCard(report = report)
        }

        if (cleanupItems.isNotEmpty() || cleaning || lastResults.isNotEmpty()) {
            HealthDiskCleanupCard(
                items = cleanupItems,
                selectedIds = selectedCleanupIds,
                canMutate = canMutate,
                cleaning = cleaning,
                progressList = progressList,
                lastResults = lastResults,
                expandedResultActionId = expandedResultActionId,
                onToggleSelect = { actionId ->
                    selectedCleanupIds = if (actionId in selectedCleanupIds) {
                        selectedCleanupIds - actionId
                    } else {
                        selectedCleanupIds + actionId
                    }
                },
                onRunCleanup = {
                    val chosen = filterMobileSafeCleanupActions(selectedCleanupIds)
                    ops.runSafeHealthCleanup(sessionId, chosen)
                },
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
            Text(
                text = message,
                color = AgMuted,
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedButton(
                onClick = onRetry,
                enabled = !loading
            ) {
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
    cleaning: Boolean,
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
                enabled = !loading && !cleaning,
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
    copyingLogItemId: String?,
    onCopyLogs: (HealthCheckItem) -> Unit,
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
            Text(
                text = "异常与提醒 (${items.size})",
                style = MaterialTheme.typography.titleSmall,
                color = AgText
            )
            items.forEachIndexed { idx, item ->
                if (idx > 0) HorizontalDivider(color = AgBorder.copy(alpha = 0.6f))
                HealthAlertRow(
                    item = item,
                    copying = copyingLogItemId == item.id,
                    onCopyLogs = { onCopyLogs(item) },
                    onOpenContainers = onOpenContainers
                )
            }
        }
    }
}

@Composable
private fun HealthAlertRow(
    item: HealthCheckItem,
    copying: Boolean,
    onCopyLogs: () -> Unit,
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
            if (supportsIssueLogCopy(item)) {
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
private fun HealthUpdatesReadOnlyCard(report: ServerHealthReport) {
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
            Text(
                text = "系统更新",
                style = MaterialTheme.typography.titleSmall,
                color = AgText
            )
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
            }
        }
    }
}

@Composable
private fun HealthDiskCleanupCard(
    items: List<HealthCheckItem>,
    selectedIds: Set<String>,
    canMutate: Boolean,
    cleaning: Boolean,
    progressList: List<HealthActionProgressEvent>,
    lastResults: List<HealthActionResult>,
    expandedResultActionId: String?,
    onToggleSelect: (String) -> Unit,
    onRunCleanup: () -> Unit,
    onToggleResultExpand: (String) -> Unit,
    onCopyOutput: (String) -> Unit
) {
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
                        .clickable(enabled = canMutate && !cleaning) { onToggleSelect(item.actionId) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = checked,
                        enabled = canMutate && !cleaning,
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

            if (items.isNotEmpty()) {
                Button(
                    onClick = onRunCleanup,
                    enabled = canMutate && !cleaning && validSelectedCount > 0,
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

            if (cleaning && progressList.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                }
            }

            if (!cleaning && lastResults.isNotEmpty()) {
                HorizontalDivider(color = AgBorder.copy(alpha = 0.6f))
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
                                Text(
                                    text = if (expanded) "收起" else "详情",
                                    color = AgMuted,
                                    fontSize = 11.sp
                                )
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
