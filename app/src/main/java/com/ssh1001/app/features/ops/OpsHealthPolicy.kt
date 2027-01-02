package com.ssh1001.app.features.ops

import com.ssh1001.app.core.HealthCheckItem
import com.ssh1001.app.core.ServerHealthReport
import java.util.Locale

/**
 * Mobile health scope policy:
 * Read-only self-check + AI diagnostic log copy + zero-side-effect L1 disk firefighting cleanup only.
 * Never exposes package/kernel upgrades, Swap creation, reboot, or SSH auth mutations on mobile.
 */
val MOBILE_SAFE_CLEANUP_ACTION_IDS: Set<String> = setOf(
    "clean_journal",
    "clean_pkg_cache",
    "clean_docker_dangling"
)

val ISSUE_LOG_SUPPORTED_ITEM_IDS: Set<String> = setOf(
    "failed_units",
    "oom_kills",
    "disk_usage",
    "inode_usage",
    "docker_unhealthy",
    "reboot_required",
    "ssh_auth"
)

enum class HealthPillTone {
    DANGER,
    WARNING,
    INFO
}

data class HealthPillUi(
    val label: String,
    val tone: HealthPillTone
)

fun filterMobileSafeCleanupActions(actionIds: Collection<String>): List<String> =
    actionIds.asSequence()
        .map { it.trim() }
        .filter { it in MOBILE_SAFE_CLEANUP_ACTION_IDS }
        .distinct()
        .toList()

fun selectMobileSafeCleanupItems(report: ServerHealthReport): List<HealthCheckItem> =
    report.items.filter { it.actionable && it.actionId in MOBILE_SAFE_CLEANUP_ACTION_IDS }

fun defaultMobileCleanupSelection(report: ServerHealthReport): Set<String> =
    selectMobileSafeCleanupItems(report)
        .filter { it.defaultChecked }
        .map { it.actionId }
        .toSet()

fun selectMobileAlertItems(report: ServerHealthReport): List<HealthCheckItem> =
    report.items.filter { item ->
        item.severity != "ok" &&
            item.category != "updates" &&
            item.actionId !in MOBILE_SAFE_CLEANUP_ACTION_IDS
    }

fun selectMobileOkItems(report: ServerHealthReport): List<HealthCheckItem> =
    report.items.filter { it.severity == "ok" }

fun supportsIssueLogCopy(item: HealthCheckItem): Boolean =
    item.severity != "ok" && item.id in ISSUE_LOG_SUPPORTED_ITEM_IDS

fun formatHealthPill(report: ServerHealthReport?): HealthPillUi? {
    val rep = report ?: return null
    if (!rep.supported) return null
    val safeCleanupCount = selectMobileSafeCleanupItems(rep).size
    return when {
        rep.hasCritical || rep.issueCount > 0 -> HealthPillUi(
            label = "异常 ${rep.issueCount.coerceAtLeast(1)}",
            tone = if (rep.hasCritical) HealthPillTone.DANGER else HealthPillTone.WARNING
        )
        rep.securityUpdates > 0 -> HealthPillUi(
            label = "安全更新 ${rep.securityUpdates}",
            tone = HealthPillTone.WARNING
        )
        rep.rebootRequired -> HealthPillUi(
            label = "需重启",
            tone = HealthPillTone.WARNING
        )
        safeCleanupCount > 0 -> HealthPillUi(
            label = "可清理 $safeCleanupCount",
            tone = HealthPillTone.INFO
        )
        rep.totalUpdates > 0 -> HealthPillUi(
            label = "可更新 ${rep.totalUpdates}",
            tone = HealthPillTone.INFO
        )
        else -> null
    }
}

fun formatHealthBytes(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.US, "%.1f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.0f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}
