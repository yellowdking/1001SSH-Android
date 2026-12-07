package com.gravityssh.app.features.snapshots

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.core.VaultSnapshotInfo
import com.gravityssh.app.shared.components.AgCard
import com.gravityssh.app.shared.components.AgConfirmDialog
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgBorder
import com.gravityssh.app.shared.theme.AgCyan
import com.gravityssh.app.shared.theme.AgDanger
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.MonoFontFamily
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SNAPSHOT_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

internal fun formatSnapshotTime(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "--"
    return runCatching {
        OffsetDateTime.parse(trimmed)
            .atZoneSameInstant(ZoneId.systemDefault())
            .format(SNAPSHOT_TIME_FMT)
    }.getOrElse { trimmed.take(16).replace('T', ' ') }
}

internal fun formatSnapshotSummary(snap: VaultSnapshotInfo): String {
    val time = formatSnapshotTime(snap.createdAt)
    return "$time · 主机 ${snap.serverCount} · 密钥 ${snap.keyCount}"
}

@Composable
fun SnapshotsCard(store: SnapshotsStore) {
    val state by store.state.collectAsStateWithLifecycle()
    var restoring by remember { mutableStateOf<VaultSnapshotInfo?>(null) }
    var deleting by remember { mutableStateOf<VaultSnapshotInfo?>(null) }

    LaunchedEffect(store) { store.refresh() }

    AgCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("本地快照", style = MaterialTheme.typography.titleMedium, color = AgText)
            TextButton(
                onClick = { store.createSnapshot() },
                enabled = !state.busy
            ) {
                Text("创建快照", color = AgAccent)
            }
        }

        if (state.snapshots.isEmpty()) {
            Spacer(Modifier.height(2.dp))
            Text("暂无快照", style = MaterialTheme.typography.bodySmall, color = AgMuted)
        } else {
            Spacer(Modifier.height(4.dp))
            state.snapshots.take(10).forEachIndexed { idx, snap ->
                if (idx > 0) {
                    HorizontalDivider(color = AgBorder)
                }
                SnapshotRow(
                    snap = snap,
                    busy = state.busy,
                    onRestore = { restoring = snap },
                    onDelete = { deleting = snap }
                )
            }
        }
    }

    restoring?.let { snap ->
        AgConfirmDialog(
            title = "恢复快照",
            message = "确定恢复至「${formatSnapshotSummary(snap)}」？",
            confirmLabel = "恢复",
            onConfirm = {
                store.restoreSnapshot(snap.id)
                restoring = null
            },
            onDismiss = { restoring = null }
        )
    }

    deleting?.let { snap ->
        AgConfirmDialog(
            title = "删除快照",
            message = "确定删除「${formatSnapshotSummary(snap)}」？",
            confirmLabel = "删除",
            dangerous = true,
            onConfirm = {
                store.deleteSnapshot(snap.id)
                deleting = null
            },
            onDismiss = { deleting = null }
        )
    }
}

@Composable
private fun SnapshotRow(
    snap: VaultSnapshotInfo,
    busy: Boolean,
    onRestore: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = formatSnapshotSummary(snap),
                fontFamily = MonoFontFamily,
                fontSize = 11.sp,
                color = AgText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (snap.reason.isNotBlank()) {
                Text(
                    text = snap.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = AgMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onRestore, enabled = !busy) {
                Text("恢复", color = AgCyan, fontSize = 12.sp)
            }
            TextButton(onClick = onDelete, enabled = !busy) {
                Text("删除", color = AgDanger, fontSize = 12.sp)
            }
        }
    }
}
