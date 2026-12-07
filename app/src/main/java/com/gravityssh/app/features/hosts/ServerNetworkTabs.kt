package com.gravityssh.app.features.hosts

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gravityssh.app.core.AuthType
import com.gravityssh.app.core.JumpMode
import com.gravityssh.app.core.ProxyType
import com.gravityssh.app.core.SSHKeyMeta
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.shared.components.AgPasswordField
import com.gravityssh.app.shared.components.AgSwitchRow
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.theme.*

@Composable
fun ServerProxyTab(
    draft: ServerDraft,
    proxyPortText: String,
    onProxyPortTextChange: (String) -> Unit,
    onChange: (ServerDraft) -> Unit
) {
    val p = draft.proxy
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("代理协议", style = MaterialTheme.typography.labelMedium, color = AgMuted)
        ServerChipRow(
            listOf(ProxyType.NONE to "直连", ProxyType.SOCKS5 to "SOCKS5", ProxyType.HTTP to "HTTP"),
            p.type
        ) { onChange(draft.copy(proxy = p.copy(type = it))) }
    }
    if (p.type != ProxyType.NONE) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AgTextField(p.host, { onChange(draft.copy(proxy = p.copy(host = it))) }, "代理地址", mono = true, modifier = Modifier.weight(2f))
            AgTextField(
                proxyPortText,
                onProxyPortTextChange,
                "端口",
                placeholder = "1080",
                mono = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
        }
        AgTextField(p.username, { onChange(draft.copy(proxy = p.copy(username = it))) }, "代理用户名（可选）", mono = true)
        AgPasswordField(p.password, { onChange(draft.copy(proxy = p.copy(password = it))) }, "代理密码（可选）", placeholder = if (p.hasPassword && p.password.isEmpty()) "已保存" else "")
    }
}

@Composable
fun ServerJumpTab(
    draft: ServerDraft,
    jumpPortText: String,
    allServers: List<ServerView>,
    keys: List<SSHKeyMeta>,
    onJumpPortTextChange: (String) -> Unit,
    onChange: (ServerDraft) -> Unit
) {
    val j = draft.jumpHost
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("跳板机模式", style = MaterialTheme.typography.labelMedium, color = AgMuted)
        ServerChipRow(
            listOf(JumpMode.NONE to "不使用", JumpMode.SERVER to "已有主机", JumpMode.CUSTOM to "自定义跳板"),
            j.mode
        ) { onChange(draft.copy(jumpHost = j.copy(mode = it))) }
    }
    when (j.mode) {
        JumpMode.SERVER -> {
            val candidates = allServers.filter {
                it.id != draft.id && !ServerRules.wouldCreateJumpCycle(draft.id, it.id, allServers)
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("选择堡垒机", style = MaterialTheme.typography.labelMedium, color = AgMuted)
                if (candidates.isEmpty()) Text("暂无其他可选主机", style = MaterialTheme.typography.bodySmall, color = AgMuted)
                else ServerChipRow(candidates.map { it.id to "${it.name} (${it.host})" }, j.serverId) {
                    onChange(draft.copy(jumpHost = j.copy(serverId = it)))
                }
            }
        }
        JumpMode.CUSTOM -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgTextField(j.host, { onChange(draft.copy(jumpHost = j.copy(host = it))) }, "跳板地址", mono = true, modifier = Modifier.weight(2f))
                AgTextField(
                    jumpPortText,
                    onJumpPortTextChange,
                    "端口",
                    placeholder = "22",
                    mono = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }
            AgTextField(j.username, { onChange(draft.copy(jumpHost = j.copy(username = it))) }, "跳板用户名", mono = true)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("认证方式", style = MaterialTheme.typography.labelMedium, color = AgMuted)
                ServerChipRow(listOf(AuthType.PASSWORD to "密码", AuthType.KEY to "密钥", AuthType.BOTH to "密钥+密码"), j.authType) {
                    onChange(draft.copy(jumpHost = j.copy(authType = it)))
                }
            }
            if (j.authType != AuthType.KEY) {
                AgPasswordField(j.password, { onChange(draft.copy(jumpHost = j.copy(password = it))) }, "跳板密码", placeholder = if (j.hasPassword && j.password.isEmpty()) "已保存" else "")
            }
            if (j.authType != AuthType.PASSWORD) {
                KeySelectorRow("跳板密钥", keys, j.sshKeyId) { onChange(draft.copy(jumpHost = j.copy(sshKeyId = it))) }
            }
            AgSwitchRow("跳板机复用主代理配置", j.useMainProxy) { onChange(draft.copy(jumpHost = j.copy(useMainProxy = it))) }
        }
    }
}
