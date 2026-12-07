package com.gravityssh.app.features.snapshots

import com.gravityssh.app.core.VaultSnapshotInfo
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SNAPSHOT_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

internal fun formatSnapshotTime(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "--"
    return runCatching {
        OffsetDateTime.parse(trimmed)
            .atZoneSameInstant(ZoneId.systemDefault())
            .format(SNAPSHOT_TIME_FMT)
    }.getOrElse { trimmed.take(19).replace('T', ' ') }
}

internal fun formatSnapshotSummary(snap: VaultSnapshotInfo): String {
    val time = formatSnapshotTime(snap.createdAt)
    return "$time · 主机 ${snap.serverCount} · 密钥 ${snap.keyCount} · 指令 ${snap.shortcutCount} · 隧道 ${snap.tunnelCount}"
}
