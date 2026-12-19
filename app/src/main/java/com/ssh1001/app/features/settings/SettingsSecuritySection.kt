package com.ssh1001.app.features.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ssh1001.app.features.hosts.HostsStore
import com.ssh1001.app.features.lock.LockStore
import com.ssh1001.app.shared.components.AgCard
import com.ssh1001.app.shared.components.AgConfirmDialog
import com.ssh1001.app.shared.components.AgFilterChip
import com.ssh1001.app.shared.theme.*

private val AUTO_LOCK_OPTIONS = listOf(
    0 to "不自动",
    1 to "1分钟",
    5 to "5分钟",
    15 to "15分钟",
    30 to "30分钟",
    60 to "60分钟"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsSecuritySection(settings: SettingsStore, lock: LockStore, hosts: HostsStore) {
    val lockState by lock.state.collectAsStateWithLifecycle()
    val local by settings.localSettings.collectAsStateWithLifecycle()
    val hostsState by hosts.state.collectAsStateWithLifecycle()
    val knownHosts = hostsState.sshCache?.entries.orEmpty()
    val autoLockMinutes = local.autoLockMinutes
    val lockActive = lockState.hasPassword

    LaunchedEffect(hosts) { hosts.loadSshCache() }

    var showPwDialog by remember { mutableStateOf(false) }
    var confirmClearKnown by remember { mutableStateOf(false) }

    AgCard {
        Text("软件锁定", style = MaterialTheme.typography.titleMedium, color = AgText)
        Spacer(Modifier.height(10.dp))
        val autoLockLabel = AUTO_LOCK_OPTIONS.firstOrNull { it.first == autoLockMinutes }?.second
            ?: "${autoLockMinutes}分钟"
        Text(
            "自动锁定：$autoLockLabel",
            style = MaterialTheme.typography.labelMedium,
            color = if (lockActive) AgText else AgMuted
        )
        Spacer(Modifier.height(4.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            AUTO_LOCK_OPTIONS.forEach { (minutes, label) ->
                AgFilterChip(
                    selected = autoLockMinutes == minutes,
                    onClick = {
                        if (lockActive && autoLockMinutes != minutes) {
                            settings.updateLocal { it.copy(autoLockMinutes = minutes) }
                        }
                    },
                    label = label,
                    enabled = lockActive,
                    selectedColor = AgCyan
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { showPwDialog = true },
                border = BorderStroke(1.dp, AgCyan),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.weight(1f)
            ) { Text(if (lockState.hasPassword) "修改密码" else "设置密码", color = AgCyan) }
            if (lockActive) {
                OutlinedButton(
                    onClick = { lock.lockNow() },
                    border = BorderStroke(1.dp, AgAccent),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(0.7f)
                ) { Text("立即锁定", color = AgAccent) }
            }
        }
    }

    AgCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("主机指纹", style = MaterialTheme.typography.titleMedium, color = AgText)
                Text("${knownHosts.size} 台主机", style = MaterialTheme.typography.bodySmall, color = AgMuted)
            }
            if (knownHosts.isNotEmpty()) {
                TextButton(onClick = { confirmClearKnown = true }) { Text("全部清除", color = AgDanger) }
            }
        }
        knownHosts.forEach { entry ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(entry.hostPort, fontFamily = MonoFontFamily, fontSize = 12.sp, color = AgText)
                    Text(entry.fingerprint, fontFamily = MonoFontFamily, fontSize = 10.sp, color = AgMuted, maxLines = 1)
                }
                IconButton(onClick = { hosts.deleteKnownHostKey(entry.hostPort) }, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.Delete, "清除", tint = AgDanger, modifier = Modifier.size(16.dp))
                }
            }
        }
    }

    if (showPwDialog) {
        MasterPasswordDialog(
            hasExisting = lockState.hasPassword,
            onSave = { cur, next, done ->
                lock.setMasterPassword(cur, next) { res ->
                    res.onSuccess { showPwDialog = false }
                    done(res)
                }
            },
            onDismiss = { showPwDialog = false }
        )
    }

    if (confirmClearKnown) {
        AgConfirmDialog(
            title = "清除主机指纹",
            message = "确定清除全部主机指纹？",
            confirmLabel = "全部清除",
            dangerous = true,
            onConfirm = { hosts.clearAllKnownHosts(); confirmClearKnown = false },
            onDismiss = { confirmClearKnown = false }
        )
    }
}
