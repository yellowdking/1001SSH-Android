package com.gravityssh.app.ui.sync

import com.gravityssh.app.model.SyncRelayStatusUi
import com.gravityssh.app.sync.SyncConfig
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SHORT_EPOCH_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)

internal fun advanceRelayUnlockTap(
    prevCount: Int,
    prevAtMs: Long,
    nowAtMs: Long,
    windowMs: Long = 3000L,
    targetTaps: Int = 7
): Pair<Int, Boolean> {
    val required = targetTaps.coerceAtLeast(1)
    val withinWindow = prevCount > 0 && (nowAtMs - prevAtMs) in 0L..windowMs
    val nextCount = if (withinWindow) prevCount + 1 else 1
    return if (nextCount >= required) {
        0 to true
    } else {
        nextCount to false
    }
}

internal fun formatSettingsRelaySubtitle(mode: String): String = when (mode) {
    "custom" -> "自定义中继"
    "default" -> "官方默认中继"
    else -> "未配置中继"
}

internal fun formatSyncRelayCardSubtitle(relay: SyncRelayStatusUi): String = when (relay.mode) {
    "custom" -> SyncConfig.redactUri(relay.endpoint)
        .substringBefore('#')
        .ifBlank { relay.redactedUri.substringBefore('#') }
        .ifBlank { "自定义中继" }
    "default" -> "官方默认中继"
    else -> "未配置中继"
}

internal fun formatCustomRelayResetLabel(officialUnlocked: Boolean): String =
    if (officialUnlocked) "恢复官方默认中继" else "清除自定义中继"

internal fun computeQrScannerPreviewHeightDp(screenHeightDp: Int): Int =
    (screenHeightDp * 52 / 100).coerceIn(180, 300)

internal fun formatSyncRoomCode(raw: String): String {
    val clean = raw.trim().replace("-", "").replace(" ", "").uppercase(Locale.US)
    return if (clean.length == 8) "${clean.substring(0, 4)}-${clean.substring(4, 8)}" else raw.trim()
}

internal fun formatSyncBytes(bytes: Long): String = when {
    bytes <= 0L -> "0 B"
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KiB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.2f MiB", bytes / (1024.0 * 1024.0))
}

internal fun formatEpochSecShort(epochSec: Long): String {
    if (epochSec <= 0L) return "--"
    val ms = if (epochSec > 10_000_000_000L) epochSec else epochSec * 1000L
    return runCatching {
        SHORT_EPOCH_FORMATTER.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))
    }.getOrDefault("--")
}
