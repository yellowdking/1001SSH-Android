package com.gravityssh.app.features.hosts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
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
                        .border(if (selected) 2.5.dp else 0.dp, AgText, CircleShape)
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
    var expanded by remember(selectedId, keys.size) { mutableStateOf(false) }
    val selectedKey = keys.find { it.id == selectedId }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = AgMuted)
        if (keys.isEmpty()) {
            Text("暂无密钥", style = MaterialTheme.typography.bodySmall, color = AgMuted)
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = !expanded },
                shape = RoundedCornerShape(12.dp),
                color = AgSurface,
                border = BorderStroke(1.dp, AgBorder)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = selectedKey?.name ?: "请选择密钥",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (selectedKey != null) AgText else AgMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = AgMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (expanded) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = AgPanel,
                    border = BorderStroke(1.dp, AgBorder)
                ) {
                    Column(
                        modifier = Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())
                    ) {
                        keys.forEachIndexed { idx, key ->
                            val selected = key.id == selectedId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelect(key.id)
                                        expanded = false
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = key.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (selected) AgAccent else AgText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (selected) {
                                    Icon(
                                        Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = AgAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            if (idx < keys.lastIndex) {
                                HorizontalDivider(color = AgBorder.copy(alpha = 0.6f))
                            }
                        }
                    }
                }
            }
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
