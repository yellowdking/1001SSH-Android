package com.gravityssh.app.features.ops

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gravityssh.app.core.ProxyDownloadProgressEvent
import com.gravityssh.app.core.RemoteProxyStatus
import com.gravityssh.app.shared.components.AgBadge
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgAccentLight
import com.gravityssh.app.shared.theme.AgBorder
import com.gravityssh.app.shared.theme.AgCyan
import com.gravityssh.app.shared.theme.AgElevated
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgSuccess
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.MonoFontFamily

internal fun formatRemoteProxyRouteLabel(viaAppProxy: Boolean): String =
    if (viaAppProxy) "全局代理" else "本机直连"

internal fun formatRemoteProxyPortRouteSummary(status: RemoteProxyStatus?): String? {
    val st = status ?: return null
    if (!st.enabled || st.listenPort <= 0) return null
    return "127.0.0.1:${st.listenPort} · ${formatRemoteProxyRouteLabel(st.viaAppProxy)}"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OpsProxyTab(
    ops: OpsStore,
    sessionId: String,
    proxyStatus: RemoteProxyStatus?,
    loading: Boolean,
    proxyBusy: Boolean,
    downloadBusy: Boolean,
    downloadProgress: ProxyDownloadProgressEvent?,
    onDismissSheet: () -> Unit
) {
    var downloadUrl by remember(sessionId) { mutableStateOf("") }
    var destPathInput by remember(sessionId) { mutableStateOf("") }
    var scriptArgsInput by remember(sessionId) { mutableStateOf("") }

    if (loading && proxyStatus == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = AgAccent)
        }
        return
    }

    val enabled = proxyStatus?.enabled == true
    val routeLabel = formatRemoteProxyRouteLabel(proxyStatus?.viaAppProxy == true)
    val portBadge = if (enabled && (proxyStatus?.listenPort ?: 0) > 0) {
        "127.0.0.1:${proxyStatus!!.listenPort}"
    } else {
        null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. 会话代理
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = AgElevated,
            border = BorderStroke(1.dp, AgBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "会话代理",
                        style = MaterialTheme.typography.titleSmall,
                        color = AgText
                    )
                    Switch(
                        checked = enabled,
                        enabled = !proxyBusy,
                        onCheckedChange = { on ->
                            ops.setSessionProxyEnabled(sessionId, on, injectEnv = true)
                        }
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (portBadge != null) {
                        AgBadge(text = portBadge, color = AgSuccess)
                    } else {
                        AgBadge(text = "未启用", color = AgMuted)
                    }
                    AgBadge(
                        text = routeLabel,
                        color = if (proxyStatus?.viaAppProxy == true) AgCyan else AgMuted
                    )
                }
            }
        }

        // 2. 系统更新
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = AgElevated,
            border = BorderStroke(1.dp, AgBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "系统更新",
                    style = MaterialTheme.typography.titleSmall,
                    color = AgText
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            ops.runSessionProxySystemUpdate(sessionId, mode = "upgrade") { ok ->
                                if (ok) onDismissSheet()
                            }
                        },
                        enabled = !proxyBusy && !downloadBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = AgAccent),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).height(38.dp)
                    ) {
                        if (proxyBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text("更新系统", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    OutlinedButton(
                        onClick = {
                            ops.runSessionProxySystemUpdate(sessionId, mode = "refresh")
                        },
                        enabled = !proxyBusy && !downloadBusy,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).height(38.dp)
                    ) {
                        Text("刷新软件源", color = AgCyan, fontSize = 12.sp)
                    }
                }
            }
        }

        // 3. 拉取脚本 / 文件
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = AgElevated,
            border = BorderStroke(1.dp, AgBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "拉取文件",
                    style = MaterialTheme.typography.titleSmall,
                    color = AgText
                )
                AgTextField(
                    value = downloadUrl,
                    onValueChange = { downloadUrl = it },
                    label = "URL",
                    placeholder = "https://raw.githubusercontent.com/...",
                    mono = true,
                    enabled = !downloadBusy
                )
                AgTextField(
                    value = destPathInput,
                    onValueChange = { destPathInput = it },
                    label = "保存路径",
                    placeholder = "留空保存至当前目录 / 临时脚本",
                    mono = true,
                    enabled = !downloadBusy
                )
                AgTextField(
                    value = scriptArgsInput,
                    onValueChange = { scriptArgsInput = it },
                    label = "执行参数",
                    placeholder = "执行参数（可选）",
                    mono = true,
                    enabled = !downloadBusy
                )

                val activeProgress = downloadProgress?.takeIf { !it.done }
                if (downloadBusy || activeProgress != null) {
                    val pct = activeProgress?.percent ?: 0
                    val statusMsg = activeProgress?.message?.takeIf { it.isNotBlank() } ?: "正在拉取..."
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (pct in 1..100) {
                            LinearProgressIndicator(
                                progress = { (pct / 100f).coerceIn(0f, 1f) },
                                color = AgCyan,
                                trackColor = AgBorder,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(
                                color = AgCyan,
                                trackColor = AgBorder,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = statusMsg,
                                color = AgCyan,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (pct > 0) {
                                Text(
                                    text = "$pct%",
                                    color = AgCyan,
                                    fontFamily = MonoFontFamily,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }

                val urlReady = downloadUrl.trim().isNotEmpty()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            ops.downloadViaSessionProxy(
                                sessionId = sessionId,
                                url = downloadUrl,
                                destPath = destPathInput,
                                executeInTerminal = false,
                                scriptArgs = ""
                            )
                        },
                        enabled = !downloadBusy && !proxyBusy && urlReady,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).height(38.dp)
                    ) {
                        Text("拉取到服务器", color = AgAccentLight, fontSize = 12.sp, maxLines = 1)
                    }
                    Button(
                        onClick = {
                            ops.downloadViaSessionProxy(
                                sessionId = sessionId,
                                url = downloadUrl,
                                destPath = destPathInput,
                                executeInTerminal = true,
                                scriptArgs = scriptArgsInput
                            ) { res ->
                                if (res != null && res.executed) {
                                    onDismissSheet()
                                }
                            }
                        },
                        enabled = !downloadBusy && !proxyBusy && urlReady,
                        colors = ButtonDefaults.buttonColors(containerColor = AgAccent),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).height(38.dp)
                    ) {
                        Text("拉取并执行", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                    }
                }
            }
        }
    }
}
