package com.gravityssh.app.features.lock

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.gravityssh.app.core.security.MasterKeyProvider
import com.gravityssh.app.shared.components.AgCard
import com.gravityssh.app.shared.components.AgConfirmDialog
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.components.AgPasswordField
import com.gravityssh.app.shared.components.AgStatusBanner
import com.gravityssh.app.shared.components.agLiquidGelCapsule
import com.gravityssh.app.shared.components.agLiquidGlassLens
import com.gravityssh.app.shared.theme.*

@Composable
fun VaultLockScreen(
    lockState: LockUiState,
    masterKeyProvider: MasterKeyProvider? = null,
    onUnlockPassword: (String, (Result<Unit>) -> Unit) -> Unit,
    onUnlockBiometric: ((Result<Unit>) -> Unit) -> Unit,
    onResetCorruptedVault: ((Result<Unit>) -> Unit) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }
    var canBiometric by remember(context) { mutableStateOf(BiometricHelper.canAuthenticate(context)) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canBiometric = BiometricHelper.canAuthenticate(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val needsPassword = lockState.hasPassword || lockState.pendingLegacyPassword
    val biometricUnavailable = lockState.biometricEnabled && !lockState.hasPassword && !canBiometric
    val hasStartupOrKeyError = !lockState.startupError.isNullOrBlank()
    val showPrimaryReset = hasStartupOrKeyError || biometricUnavailable
    val biometricUnavailableHint = if (biometricUnavailable) "未开启生物识别或锁屏密码" else null

    val submitPassword: () -> Unit = submitPassword@{
        if (busy) return@submitPassword
        if (password.isEmpty()) {
            errorMsg = "请输入主密码"
            return@submitPassword
        }
        busy = true
        errorMsg = null
        onUnlockPassword(password) { res ->
            busy = false
            res.onFailure { errorMsg = it.message ?: "主密码错误" }
        }
    }

    val triggerBiometric: () -> Unit = triggerBiometric@{
        if (busy) return@triggerBiometric
        BiometricHelper.authenticate(
            context = context,
            negativeButtonText = if (lockState.hasPassword) "使用密码" else "取消",
            cryptoProvider = masterKeyProvider,
            allowDeviceCredentialFallback = true,
            onSuccess = {
                busy = true
                errorMsg = null
                onUnlockBiometric { res ->
                    busy = false
                    res.onFailure { errorMsg = it.message ?: "生物识别解锁失败" }
                }
            },
            onError = { errorMsg = it }
        )
    }

    LaunchedEffect(lockState.biometricEnabled, lockState.hasPassword, canBiometric, hasStartupOrKeyError) {
        if (lockState.biometricEnabled && !lockState.hasPassword && canBiometric && !hasStartupOrKeyError) {
            triggerBiometric()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (AgThemeState.currentSkin.isGlass) Color.Transparent else AgBg)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AgCard {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val isGlass = AgThemeState.currentSkin.isGlass
                val iconShape = RoundedCornerShape(16.dp)
                Surface(
                    shape = iconShape,
                    color = if (isGlass) Color(0x78FFFFFF) else AgElevated,
                    border = if (isGlass) null else BorderStroke(1.dp, AgBorder),
                    modifier = Modifier
                        .size(56.dp)
                        .then(
                            if (isGlass) Modifier.agLiquidGlassLens(cornerRadius = 16.dp, shape = iconShape, elevatedShadow = false)
                            else Modifier
                        )
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Lock, null, tint = AgAccent, modifier = Modifier.size(28.dp))
                    }
                }
                Text("已锁定", style = MaterialTheme.typography.titleLarge, color = AgText)

                if (needsPassword) {
                    AgPasswordField(
                        value = password,
                        onValueChange = { password = it; errorMsg = null },
                        label = "主密码",
                        enabled = !busy,
                        imeAction = ImeAction.Done,
                        onDone = submitPassword
                    )
                    Button(
                        onClick = submitPassword,
                        enabled = !busy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .then(if (isGlass && !busy) Modifier.agLiquidGelCapsule(cornerRadius = 10.dp, gelColor = AgAccent) else Modifier),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
                    ) {
                        if (busy) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(if (busy) "解锁中..." else "解锁", color = Color.White)
                    }
                }

                if (lockState.biometricEnabled && !lockState.hasPassword && canBiometric) {
                    OutlinedButton(
                        onClick = triggerBiometric,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AgCyan.copy(alpha = 0.6f))
                    ) {
                        Icon(AgIcons.Fingerprint, null, tint = AgCyan)
                        Spacer(Modifier.width(8.dp))
                        Text("生物识别解锁", color = AgCyan)
                    }
                }

                val displayedError = lockState.startupError ?: errorMsg ?: biometricUnavailableHint
                if (!displayedError.isNullOrBlank()) {
                    AgStatusBanner(message = displayedError, color = AgDanger)
                }

                if (showPrimaryReset) {
                    OutlinedButton(
                        onClick = { confirmReset = true },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, AgDanger)
                    ) {
                        Text("重置", color = AgDanger)
                    }
                } else if (needsPassword || lockState.biometricEnabled) {
                    TextButton(
                        onClick = { confirmReset = true },
                        enabled = !busy
                    ) {
                        Text(
                            "重置",
                            style = MaterialTheme.typography.bodySmall,
                            color = AgMuted
                        )
                    }
                }
            }
        }
        }
    }

    if (confirmReset) {
        AgConfirmDialog(
            title = "重置",
            message = "将备份旧数据并清空本地主机与密钥，确定继续？",
            confirmLabel = "重置",
            dangerous = true,
            onConfirm = {
                confirmReset = false
                busy = true
                errorMsg = null
                onResetCorruptedVault { res ->
                    busy = false
                    res.onFailure { errorMsg = it.message ?: "重置失败" }
                }
            },
            onDismiss = { confirmReset = false }
        )
    }
}
