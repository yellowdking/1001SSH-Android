package com.gravityssh.app.features.hosts

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gravityssh.app.core.AuthType
import com.gravityssh.app.core.JumpMode
import com.gravityssh.app.core.ProxyType
import com.gravityssh.app.core.ServerLatencyResult
import com.gravityssh.app.core.ServerView
import com.gravityssh.app.shared.components.AgBadge
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.components.agLiquidGlassLens
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgBorder
import com.gravityssh.app.shared.theme.AgCyan
import com.gravityssh.app.shared.theme.AgDanger
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgPanel
import com.gravityssh.app.shared.theme.AgSuccess
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.AgThemeState
import com.gravityssh.app.shared.theme.AgViolet
import com.gravityssh.app.shared.theme.AgWarning
import com.gravityssh.app.shared.theme.MonoFontFamily
import com.gravityssh.app.shared.theme.parseHexColor

internal fun formatAuthTypeLabel(authType: String): String = when (authType) {
    AuthType.KEY -> "密钥"
    AuthType.BOTH -> "密钥+密码"
    else -> "密码"
}

internal fun authTypeBadgeColor(authType: String): Color = when (authType) {
    AuthType.KEY -> AgAccent
    AuthType.BOTH -> AgViolet
    else -> AgSuccess
}

internal fun latencyBadgeColor(latency: ServerLatencyResult): Color = when {
    !latency.reachable -> AgDanger
    latency.latencyMs >= 250 -> AgDanger
    latency.latencyMs >= 100 -> AgWarning
    else -> AgSuccess
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServerCardItem(
    server: ServerView,
    onConnect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTunnels: (() -> Unit)? = null,
    latency: ServerLatencyResult? = null
) {
    val accent = remember(server.color) { parseHexColor(server.color) }
    val isGlass = AgThemeState.currentSkin.isGlass
    val radius = if (isGlass) 16.dp else 14.dp
    val cardShape = RoundedCornerShape(radius)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isGlass) Modifier.agLiquidGlassLens(cornerRadius = radius, shape = cardShape, elevatedShadow = true)
                else Modifier
            )
            .clip(cardShape)
            .clickable(onClick = onConnect),
        shape = cardShape,
        color = if (isGlass) AgPanel.copy(alpha = (AgPanel.alpha * 0.72f).coerceIn(0.32f, 0.78f)) else AgPanel,
        border = if (isGlass) null else BorderStroke(1.dp, AgBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.width(4.dp).height(42.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    server.name.ifBlank { server.host },
                    style = MaterialTheme.typography.titleMedium,
                    color = AgText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    "${server.username}@${server.host}:${server.port}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = MonoFontFamily,
                    color = AgMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                FlowRow(
                    modifier = Modifier.padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AgBadge(formatAuthTypeLabel(server.authType), authTypeBadgeColor(server.authType))
                    if (server.proxy.type != ProxyType.NONE) AgBadge(server.proxy.type.uppercase(), AgCyan)
                    if (server.jumpHost.mode != JumpMode.NONE) AgBadge("JUMP", AgViolet)
                    if (server.tmuxAutoAttach) AgBadge("TMUX", AgCyan)
                    if (latency != null) {
                        AgBadge(formatLatencyBadgeText(latency), latencyBadgeColor(latency))
                    }
                }
            }
            if (onTunnels != null) {
                IconButton(onClick = onTunnels) {
                    Icon(AgIcons.SwapHoriz, "隧道", tint = AgCyan, modifier = Modifier.size(18.dp))
                }
            }
            IconButton(onClick = onEdit) {
                Icon(Icons.Rounded.Edit, "编辑", tint = AgMuted, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Rounded.Delete, "删除", tint = AgDanger.copy(alpha = 0.85f), modifier = Modifier.size(18.dp))
            }
        }
    }
}
