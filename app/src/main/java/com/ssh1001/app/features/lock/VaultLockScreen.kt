package com.ssh1001.app.features.lock

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.ssh1001.app.shared.components.AgBrandIcon
import com.ssh1001.app.shared.components.AgCard
import com.ssh1001.app.shared.components.AgConfirmDialog
import com.ssh1001.app.shared.components.AgPasswordField
import com.ssh1001.app.shared.components.AgStatusBanner
import com.ssh1001.app.shared.theme.*

@Composable
fun VaultLockScreen(
    lockState: LockUiState,
    onUnlockPassword: (String, (Result<Unit>) -> Unit) -> Unit,
    onResetCorruptedVault: ((Result<Unit>) -> Unit) -> Unit
) {
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    val needsPassword = lockState.hasPassword || lockState.pendingLegacyPassword
    val hasStartupOrKeyError = !lockState.startupError.isNullOrBlank()

    val submitPassword: () -> Unit = submitPassword@{
        if (busy) return@submitPassword
        if (password.isEmpty()) {
            errorMsg = "请输入密码"
            return@submitPassword
        }
        busy = true
        errorMsg = null
        onUnlockPassword(password) { res ->
            busy = false
            res.onSuccess { password = "" }
                .onFailure { errorMsg = it.message ?: "密码错误" }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AgBg)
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
                    AgBrandIcon(size = 56.dp, showTile = true)
                    Text("1001SSH 已锁定", style = MaterialTheme.typography.titleLarge, color = AgText)

                    if (needsPassword && !hasStartupOrKeyError) {
                        AgPasswordField(
                            value = password,
                            onValueChange = { password = it; errorMsg = null },
                            label = "锁定密码",
                            enabled = !busy,
                            imeAction = ImeAction.Done,
                            onDone = submitPassword
                        )
                        Button(
                            onClick = submitPassword,
                            enabled = !busy,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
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

                    val displayedError = lockState.startupError ?: errorMsg
                    if (!displayedError.isNullOrBlank()) {
                        AgStatusBanner(message = displayedError, color = AgDanger)
                    }

                    if (hasStartupOrKeyError) {
                        OutlinedButton(
                            onClick = { confirmReset = true },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, AgDanger)
                        ) {
                            Text("重置", color = AgDanger)
                        }
                    } else if (needsPassword) {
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
