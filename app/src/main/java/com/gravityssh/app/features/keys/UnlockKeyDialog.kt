package com.gravityssh.app.features.keys

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.gravityssh.app.core.AuthType
import com.gravityssh.app.core.JumpMode
import com.gravityssh.app.core.KeyDeployResult
import com.gravityssh.app.core.SSHKeyMeta
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.shared.components.AgPasswordField
import com.gravityssh.app.shared.components.AgStatusBanner
import com.gravityssh.app.shared.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun UnlockKeyDialog(
    key: SSHKeyMeta,
    servers: List<ServerView>,
    onUnlock: suspend (List<ServerView>, String) -> List<KeyDeployResult>,
    onDismiss: () -> Unit
) {
    val boundServers = remember(key.id, servers) {
        servers.filter { it.authType != AuthType.PASSWORD && it.sshKeyId == key.id }
    }
    val jumpOnlyServers = remember(key.id, servers) {
        servers.filter {
            !(it.authType != AuthType.PASSWORD && it.sshKeyId == key.id) &&
                it.jumpHost.mode == JumpMode.CUSTOM &&
                it.jumpHost.authType != AuthType.PASSWORD &&
                it.jumpHost.sshKeyId == key.id
        }
    }
    val selectedIds = remember(key.id, boundServers) {
        mutableStateListOf<String>().apply { addAll(boundServers.map { it.id }) }
    }
    var password by rememberSaveable(key.id) { mutableStateOf("") }
    var confirmPassword by rememberSaveable(key.id) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var results by remember(key.id) { mutableStateOf<List<KeyDeployResult>>(emptyList()) }
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()

    val hasControlChar = password.any { it == '\n' || it == '\r' || it == '\u0000' }
    val mismatch = confirmPassword.isNotEmpty() && password != confirmPassword
    val passwordValid = password.isNotEmpty() && password == confirmPassword && !hasControlChar

    LaunchedEffect(results) {
        if (results.isNotEmpty()) {
            scrollState.animateScrollTo(0)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = AgPanel,
        title = { Text("解锁密钥 · ${key.name}", color = AgText) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 400.dp).verticalScroll(scrollState),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (results.isNotEmpty()) {
                    results.forEach { res ->
                        AgStatusBanner(
                            message = "${res.serverName}: ${res.message}",
                            color = if (res.ok) AgSuccess else AgDanger
                        )
                    }
                    HorizontalDivider(color = AgBorder, modifier = Modifier.padding(vertical = 4.dp))
                }
                if (boundServers.isEmpty()) {
                    Text("暂无可恢复的关联主机", color = AgMuted)
                } else {
                    boundServers.forEach { srv ->
                        val checked = srv.id in selectedIds
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable(enabled = !busy) {
                                if (checked) selectedIds.remove(srv.id) else selectedIds.add(srv.id)
                            },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                enabled = !busy,
                                onCheckedChange = {
                                    if (it) selectedIds.add(srv.id) else selectedIds.remove(srv.id)
                                }
                            )
                            Text("${srv.name} (${srv.host})", style = MaterialTheme.typography.bodyMedium, color = AgText)
                        }
                    }
                    HorizontalDivider(color = AgBorder, modifier = Modifier.padding(vertical = 4.dp))
                    AgPasswordField(
                        value = password,
                        onValueChange = { password = it },
                        label = "新密码",
                        placeholder = "输入新登录密码",
                        enabled = !busy
                    )
                    AgPasswordField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it },
                        label = "确认密码",
                        placeholder = "再次输入密码",
                        enabled = !busy
                    )
                    if (mismatch) {
                        Text("两次密码不一致", style = MaterialTheme.typography.labelSmall, color = AgDanger)
                    }
                    if (hasControlChar) {
                        Text("密码不能包含换行或空字符", style = MaterialTheme.typography.labelSmall, color = AgDanger)
                    }
                }
                if (jumpOnlyServers.isNotEmpty()) {
                    AgStatusBanner(
                        message = "跳板机关联：${jumpOnlyServers.joinToString("、") { it.name }}（请在编辑服务器中修改）",
                        color = AgWarning
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val targets = boundServers.filter { it.id in selectedIds }
                    if (targets.isEmpty() || !passwordValid) return@Button
                    val nextPw = password
                    busy = true
                    results = emptyList()
                    scope.launch {
                        try {
                            val res = onUnlock(targets, nextPw)
                            results = res
                            if (res.isNotEmpty() && res.all { it.ok } && res.size >= boundServers.size && jumpOnlyServers.isEmpty()) {
                                onDismiss()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            results = targets.map {
                                KeyDeployResult(it.id, it.name, ok = false, message = e.message ?: "恢复失败")
                            }
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && selectedIds.isNotEmpty() && passwordValid,
                colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (busy) "处理中..." else "恢复密码登录", color = Color.White)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("关闭", color = AgMuted) } }
    )
}
