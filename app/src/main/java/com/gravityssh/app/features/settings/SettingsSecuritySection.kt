package com.gravityssh.app.features.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.features.hosts.HostsStore
import com.gravityssh.app.features.lock.BiometricHelper
import com.gravityssh.app.features.lock.LockStore
import com.gravityssh.app.shared.Toaster
import com.gravityssh.app.shared.components.AgCard
import com.gravityssh.app.shared.components.AgConfirmDialog
import com.gravityssh.app.shared.components.AgFilterChip
import com.gravityssh.app.shared.components.AgSwitchRow
import com.gravityssh.app.shared.theme.*

private val AUTO_LOCK_OPTIONS = listOf(
    0 to "关闭",
    1 to "1分钟",
    5 to "5分钟",
    15 to "15分钟",
    30 to "30分钟"
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsSecuritySection(settings: SettingsStore, lock: LockStore, hosts: HostsStore) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val lockState by lock.state.collectAsStateWithLifecycle()
    val local by settings.localSettings.collectAsStateWithLifecycle()
    val hostsState by hosts.state.collectAsStateWithLifecycle()
    val knownHosts = hostsState.sshCache?.entries.orEmpty()
    val biometricLockEnabled = local.biometricLockEnabled
    val autoLockMinutes = local.autoLockMinutes
    val lockActive = lockState.hasPassword || biometricLockEnabled
    var canBiometric by remember(context) { mutableStateOf(BiometricHelper.canAuthenticate(context)) }
    var biometricBusy by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canBiometric = BiometricHelper.canAuthenticate(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(hosts) { hosts.loadSshCache() }

    var showPwDialog by remember { mutableStateOf(false) }
    var confirmClearKnown by remember { mutableStateOf(false) }
    val toaster = remember(settings) { settingsToaster(settings) }

    AgCard {
        Text("安全锁定", style = MaterialTheme.typography.titleMedium, color = AgText)
        Spacer(Modifier.height(8.dp))
        AgSwitchRow(
            label = "生物识别",
            checked = !lockState.hasPassword && biometricLockEnabled,
            enabled = !biometricBusy && !lockState.hasPassword && (canBiometric || biometricLockEnabled)
        ) { enabled ->
            if (biometricBusy) return@AgSwitchRow
            if (enabled) {
                if (!canBiometric) {
                    toaster.show("未开启生物识别或锁屏密码")
                    return@AgSwitchRow
                }
                BiometricHelper.authenticate(
                    context = context,
                    title = "身份验证",
                    subtitle = "",
                    negativeButtonText = "取消",
                    cryptoProvider = null,
                    allowDeviceCredentialFallback = true,
                    onSuccess = {
                        biometricBusy = true
                        lock.setBiometricLockEnabled(true) { res ->
                            biometricBusy = false
                            res.onSuccess { toaster.show("已开启生物识别") }
                                .onFailure { toaster.show(it.message ?: "开启失败") }
                        }
                    },
                    onError = { err -> toaster.show("验证失败: $err") }
                )
            } else {
                biometricBusy = true
                lock.setBiometricLockEnabled(false) { res ->
                    biometricBusy = false
                    res.onSuccess { toaster.show("已关闭生物识别") }
                        .onFailure { toaster.show(it.message ?: "关闭失败") }
                }
            }
        }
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
            ) { Text(if (lockState.hasPassword) "修改主密码" else "设置主密码", color = AgCyan) }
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

/** Settings-local toast helper bound to the store's Toaster. */
private fun settingsToaster(settings: SettingsStore): Toaster = settings.toaster
