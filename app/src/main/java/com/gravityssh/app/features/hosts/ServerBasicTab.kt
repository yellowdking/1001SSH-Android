package com.gravityssh.app.features.hosts

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.gravityssh.app.core.AuthType
import com.gravityssh.app.core.SSHKeyMeta
import com.gravityssh.app.shared.components.AgFilterChip
import com.gravityssh.app.shared.components.AgPasswordField
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.theme.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServerBasicTab(
    draft: ServerDraft,
    portText: String,
    keys: List<SSHKeyMeta>,
    onPortTextChange: (String) -> Unit,
    onChange: (ServerDraft) -> Unit
) {
    AgTextField(draft.name, { onChange(draft.copy(name = it)) }, "主机名称", placeholder = "例如 生产节点-01")
    AgTextField(draft.group, { onChange(draft.copy(group = it)) }, "分组", placeholder = "默认分组")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AgTextField(draft.host, { onChange(draft.copy(host = it)) }, "主机地址", mono = true, modifier = Modifier.weight(2.2f))
        AgTextField(
            portText,
            onPortTextChange,
            "端口",
            placeholder = "22",
            mono = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f)
        )
    }
    AgTextField(draft.username, { onChange(draft.copy(username = it)) }, "用户名", mono = true)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text("颜色标识", style = MaterialTheme.typography.labelMedium, color = AgMuted)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ServerColorOptions.forEach { hex ->
                val selected = draft.color.equals(hex, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(parseHexColor(hex))
                        .border(if (selected) 2.5.dp else 0.dp, Color.White, CircleShape)
                        .clickable { onChange(draft.copy(color = hex)) }
                )
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text("认证方式", style = MaterialTheme.typography.labelMedium, color = AgMuted)
        ServerChipRow(
            options = listOf(AuthType.PASSWORD to "密码", AuthType.KEY to "密钥", AuthType.BOTH to "密钥+密码"),
            selected = draft.authType,
            onSelect = { onChange(draft.copy(authType = it)) }
        )
    }

    if (draft.authType == AuthType.PASSWORD || draft.authType == AuthType.BOTH) {
        AgPasswordField(
            value = draft.password,
            onValueChange = { onChange(draft.copy(password = it)) },
            label = "登录密码",
            placeholder = if (draft.hasPassword && draft.password.isEmpty()) "已保存" else ""
        )
    }
    if (draft.authType == AuthType.KEY || draft.authType == AuthType.BOTH) {
        KeySelectorRow("选择密钥", keys, draft.sshKeyId) { onChange(draft.copy(sshKeyId = it)) }
    }
}

@Composable
internal fun KeySelectorRow(label: String, keys: List<SSHKeyMeta>, selectedId: String, onSelect: (String) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = AgMuted)
        if (keys.isEmpty()) {
            Text("暂无密钥", style = MaterialTheme.typography.bodySmall, color = AgMuted)
        } else {
            ServerChipRow(keys.map { it.id to it.name }, selectedId, onSelect)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ServerChipRow(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { (id, label) ->
            AgFilterChip(
                selected = selected == id,
                onClick = { onSelect(id) },
                label = label
            )
        }
    }
}
