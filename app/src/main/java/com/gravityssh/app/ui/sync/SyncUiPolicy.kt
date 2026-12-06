package com.gravityssh.app.ui.sync

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SHORT_EPOCH_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US)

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
