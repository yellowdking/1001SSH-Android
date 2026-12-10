package com.gravityssh.app.features.keys

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gravityssh.app.core.KeyDeployResult
import com.gravityssh.app.core.SSHKeyMeta
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.shared.components.AgStatusBanner
import com.gravityssh.app.shared.components.AgSwitchRow
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.theme.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun DeployKeyDialog(
    key: SSHKeyMeta,
    servers: List<ServerView>,
    onDeploy: suspend (List<ServerView>, Int, Boolean) -> List<KeyDeployResult>,
    onDismiss: () -> Unit
) {
    val selectedIds = remember(key.id) { mutableStateListOf<String>() }
    var clearOldKeys by rememberSaveable(key.id) { mutableStateOf(false) }
    var changePort by rememberSaveable(key.id) { mutableStateOf(false) }
    var portText by rememberSaveable(key.id) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var results by remember(key.id) { mutableStateOf<List<KeyDeployResult>>(emptyList()) }
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()

    val parsedPort = portText.trim().toIntOrNull()
    val portValid = !changePort || (parsedPort != null && parsedPort in 1..65535)
    val effectiveNewPort = if (changePort) (parsedPort ?: 0) else 0

    LaunchedEffect(results) {
        if (results.isNotEmpty()) {
            scrollState.animateScrollTo(0)
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = AgPanel,
        title = { Text("部署密钥 · ${key.name}", color = AgText) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (results.isNotEmpty()) {
                    Column(
                        modifier = Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        results.forEach { res ->
                            AgStatusBanner(
                                message = "${res.serverName}: ${res.message}",
                                color = if (res.ok) AgSuccess else AgDanger
                            )
                        }
                    }
                    HorizontalDivider(color = AgBorder, modifier = Modifier.padding(vertical = 2.dp))
                }
                if (servers.isEmpty()) {
                    Text("暂无主机", color = AgMuted)
                } else {
                    Column(
                        modifier = Modifier.weight(1f, fill = false).verticalScroll(scrollState),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        servers.forEach { srv ->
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
                    }
                    HorizontalDivider(color = AgBorder, modifier = Modifier.padding(vertical = 2.dp))
                    AgSwitchRow(
                        label = "清除原有密钥",
                        checked = clearOldKeys,
                        enabled = !busy
                    ) { clearOldKeys = it }
                    AgSwitchRow(
                        label = "修改 SSH 端口",
                        checked = changePort,
                        enabled = !busy
                    ) { changePort = it }
                    if (changePort) {
                        AgTextField(
                            value = portText,
                            onValueChange = { raw -> portText = raw.filter(Char::isDigit).take(5) },
                            placeholder = "端口 (1-65535)",
                            mono = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            enabled = !busy
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val targets = servers.filter { it.id in selectedIds }
                    if (targets.isEmpty() || !portValid) return@Button
                    val targetPort = effectiveNewPort
                    val shouldClearOld = clearOldKeys
                    busy = true
                    results = emptyList()
                    scope.launch {
                        try {
                            results = onDeploy(targets, targetPort, shouldClearOld)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            results = targets.map {
                                KeyDeployResult(it.id, it.name, ok = false, message = e.message ?: "部署失败")
                            }
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && selectedIds.isNotEmpty() && portValid,
                colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (busy) "部署中..." else "部署", color = Color.White)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("关闭", color = AgMuted) } }
    )
}
