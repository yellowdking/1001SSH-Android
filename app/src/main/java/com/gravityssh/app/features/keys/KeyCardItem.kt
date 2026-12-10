package com.gravityssh.app.features.keys

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gravityssh.app.core.SSHKeyMeta
import com.gravityssh.app.shared.components.AgBadge
import com.gravityssh.app.shared.components.AgCard
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.theme.*

@Composable
fun KeyCardItem(
    key: SSHKeyMeta,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onDeploy: () -> Unit,
    onUnlock: () -> Unit = {},
    onDelete: () -> Unit
) {
    val isLocked = key.usageCount > 0
    AgCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                key.name,
                style = MaterialTheme.typography.titleMedium,
                color = AgText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row {
                IconButton(onClick = onRename, enabled = !isLocked, modifier = Modifier.size(34.dp)) {
                    Icon(
                        AgIcons.Edit,
                        if (isLocked) "已锁定" else "重命名",
                        tint = if (isLocked) AgMuted.copy(alpha = 0.35f) else AgMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(onClick = onCopy, modifier = Modifier.size(34.dp)) {
                    Icon(AgIcons.ContentCopy, "复制公钥", tint = AgCyan, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onDeploy, modifier = Modifier.size(34.dp)) {
                    Icon(AgIcons.RocketLaunch, "部署", tint = AgAccent, modifier = Modifier.size(18.dp))
                }
                if (isLocked) {
                    IconButton(onClick = onUnlock, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.Lock,
                            "解锁密钥",
                            tint = AgWarning,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.Delete,
                            "删除",
                            tint = AgDanger.copy(alpha = 0.85f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AgBadge(key.keyType.uppercase(), AgAccent)
            if (isLocked) {
                AgBadge(
                    "已锁定",
                    AgWarning,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onUnlock)
                )
            }
        }
        if (key.usageCount > 0) {
            Spacer(Modifier.height(6.dp))
            Text("关联 ${key.usageCount} 台服务器", style = MaterialTheme.typography.labelSmall, color = AgMuted)
        }
        if (key.comment.isNotBlank()) {
            Text(key.comment, style = MaterialTheme.typography.labelSmall, color = AgMuted)
        }
    }
}
