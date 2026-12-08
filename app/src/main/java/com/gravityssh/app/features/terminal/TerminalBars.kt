package com.gravityssh.app.features.terminal

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.gravityssh.app.core.RemoteProxyStatus
import com.gravityssh.app.core.SessionStatus
import com.gravityssh.app.features.terminal.*
import com.gravityssh.app.shared.components.AgHapticPill
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.components.agLiquidGelCapsule
import com.gravityssh.app.shared.components.agLiquidGlassBar
import com.gravityssh.app.shared.components.agLiquidGlassLens
import com.gravityssh.app.shared.theme.*

internal data class SessionTabHeader(
    val sessionId: String,
    val serverName: String,
    val status: String
)

@Composable
internal fun SessionTabsStrip(tabs: List<SessionTabHeader>, activeId: String, onSelect: (String) -> Unit, onClose: (String) -> Unit) {
    val isGlass = AgThemeState.currentSkin.isGlass
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = false, bottomEdgeHighlight = false) else Modifier.background(AgSurface))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 5.dp),
        Arrangement.spacedBy(6.dp)
    ) {
        tabs.forEach { tab ->
            val sel = tab.sessionId == activeId
            val dot = when (tab.status) {
                SessionStatus.CONNECTED -> AgSuccess
                SessionStatus.CONNECTING -> AgWarning
                SessionStatus.DISCONNECTED -> AgMuted
                else -> AgDanger
            }
            val shape = RoundedCornerShape(if (isGlass) 10.dp else 8.dp)
            Surface(
                shape = shape,
                color = when {
                    isGlass && sel -> Color(0xBDFFFFFF)
                    isGlass -> Color(0x66FFFFFF)
                    sel -> AgElevated
                    else -> AgPanel
                },
                border = if (isGlass) null else BorderStroke(1.dp, if (sel) AgAccent else AgBorder),
                modifier = Modifier
                    .height(32.dp)
                    .then(
                        when {
                            !isGlass -> Modifier
                            sel -> Modifier.agLiquidGlassLens(cornerRadius = 10.dp, shape = shape, elevatedShadow = false, tintRimColor = AgAccent)
                            else -> Modifier.agLiquidGlassLens(cornerRadius = 10.dp, shape = shape, elevatedShadow = false)
                        }
                    )
                    .clickable { onSelect(tab.sessionId) }
            ) {
                Row(Modifier.padding(start = 8.dp, end = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(dot))
                    Text(
                        tab.serverName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (isGlass && sel) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (sel) AgText else AgMuted,
                        maxLines = 1
                    )
                    IconButton(onClick = { onClose(tab.sessionId) }, modifier = Modifier.size(22.dp)) { Icon(Icons.Rounded.Close, "关闭会话", tint = AgMuted, modifier = Modifier.size(13.dp)) }
                }
            }
        }
    }
}

private fun compactViaBadge(viaSummary: String): String {
    if (viaSummary.isBlank()) return ""
    val hasJump = viaSummary.contains("跳板")
    val hasProxy = viaSummary.contains("代理") ||
        viaSummary.contains("SOCKS", ignoreCase = true) ||
        viaSummary.contains("HTTP", ignoreCase = true)
    return when {
        hasJump && hasProxy -> "代理 · 跳板"
        hasJump -> "跳板"
        hasProxy -> "代理"
        else -> ""
    }
}

@Composable
internal fun TerminalToolbarRow(
    viaSummary: String, showSearch: Boolean, touchMode: TouchCursorMode, touchSensitivity: TouchSensitivity, isAltScreen: Boolean,
    imeVisible: Boolean, onToggleKeyboard: () -> Unit,
    onCycleTouchMode: () -> Unit, onCycleTouchSensitivity: () -> Unit, onOpenSftp: () -> Unit,
    onOpenTunnels: () -> Unit, runningTunnelCount: Int = 0, onOpenOps: () -> Unit,
    onOpenShortcuts: () -> Unit,
    onOpenHistory: () -> Unit, onPaste: () -> Unit, onToggleSearch: () -> Unit, onReconnect: () -> Unit,
    remoteProxyStatus: RemoteProxyStatus? = null, proxyToggling: Boolean = false, onToggleSessionProxy: () -> Unit = {},
    canBroadcast: Boolean = false, broadcastEnabled: Boolean = false, onToggleBroadcast: () -> Unit = {},
    showMoreKeys: Boolean, ctrlActive: Boolean, altActive: Boolean,
    onToggleMoreKeys: () -> Unit, onToggleCtrl: () -> Unit, onToggleAlt: () -> Unit, onSendSequence: (String) -> Unit
) {
    val viaLabel = compactViaBadge(viaSummary)
    val proxyEnabled = remoteProxyStatus?.enabled == true
    val proxyPort = remoteProxyStatus?.listenPort ?: 0
    val proxyPillLabel = if (proxyEnabled && proxyPort > 0) "代理 :$proxyPort" else "会话代理"
    val isGlass = AgThemeState.currentSkin.isGlass
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = false, bottomEdgeHighlight = true) else Modifier.background(AgSurface))
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BarIcon(AgIcons.FolderOpen, "文件", AgCyan, onOpenSftp)
                TunnelToolbarIcon(runningTunnelCount, onOpenTunnels)
                BarIcon(AgIcons.Tune, "运维", AgAccent, onOpenOps)
                BarIcon(AgIcons.Bolt, "快捷", AgAccent, onOpenShortcuts)
                BarIcon(AgIcons.History, "历史", AgMuted, onOpenHistory)
                BarIcon(AgIcons.ContentPaste, "粘贴", AgText, onPaste, 18)
                BarIcon(Icons.Rounded.Search, "搜索", if (showSearch) AgCyan else AgMuted, onToggleSearch)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (viaLabel.isNotEmpty()) {
                    Text(viaLabel, style = MaterialTheme.typography.labelSmall, color = AgMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(4.dp))
                }
                BarIcon(Icons.Rounded.Refresh, "重连", AgMuted, onReconnect)
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 3.dp),
            Arrangement.spacedBy(6.dp), Alignment.CenterVertically
        ) {
            KeyboardTogglePill(imeVisible = imeVisible, onToggle = onToggleKeyboard)
            AgHapticPill(
                dotColor = if (proxyToggling) AgCyan else if (proxyEnabled) AgAccentLight else AgMuted,
                text = proxyPillLabel,
                textColor = if (proxyEnabled) AgAccentLight else AgMuted,
                bgColor = if (proxyEnabled) AgAccent.copy(0.22f) else AgElevated,
                borderColor = if (proxyEnabled) AgAccent.copy(0.75f) else AgBorder,
                onClick = { if (!proxyToggling) onToggleSessionProxy() }
            )
            if (canBroadcast) {
                AgHapticPill(
                    dotColor = if (broadcastEnabled) AgSuccess else AgMuted,
                    text = "广播",
                    textColor = if (broadcastEnabled) AgSuccess else AgMuted,
                    bgColor = if (broadcastEnabled) AgSuccess.copy(0.20f) else AgElevated,
                    borderColor = if (broadcastEnabled) AgSuccess.copy(0.75f) else AgBorder,
                    onClick = onToggleBroadcast
                )
            }
            TouchModeControlStrip(touchMode, touchSensitivity, isAltScreen, onCycleTouchMode, onCycleTouchSensitivity)
            FnKeysTogglePill(showMoreKeys, ctrlActive, altActive, onToggleMoreKeys)
        }
        ExpandedFunctionKeysPanel(showMoreKeys, ctrlActive, altActive, onToggleCtrl, onToggleAlt, onSendSequence)
    }
}

@Composable
private fun BarIcon(icon: ImageVector, desc: String, tint: Color, onClick: () -> Unit, sz: Int = 19) {
    IconButton(onClick = onClick, modifier = Modifier.size(34.dp)) { Icon(icon, desc, tint = tint, modifier = Modifier.size(sz.dp)) }
}

@Composable
private fun TunnelToolbarIcon(runningCount: Int, onClick: () -> Unit) {
    val active = runningCount > 0
    Box(contentAlignment = Alignment.TopEnd) {
        IconButton(onClick = onClick, modifier = Modifier.size(34.dp)) {
            Icon(
                AgIcons.SwapHoriz,
                "隧道",
                tint = if (active) AgSuccess else AgCyan,
                modifier = Modifier.size(19.dp)
            )
        }
        if (active) {
            Box(
                modifier = Modifier
                    .padding(top = 4.dp, end = 4.dp)
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(AgSuccess)
            )
        }
    }
}

@Composable
internal fun TerminalBroadcastBanner(targetCount: Int, onDisable: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AgWarning.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(AgWarning))
            Text(
                text = "广播输入 · $targetCount 台主机",
                color = AgWarning,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
        Text(
            text = "关闭",
            color = AgWarning,
            fontSize = 11.sp,
            modifier = Modifier.clickable(onClick = onDisable).padding(horizontal = 4.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun KeyboardTogglePill(imeVisible: Boolean, onToggle: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val isGlass = AgThemeState.currentSkin.isGlass
    val radius = if (isGlass) 9.dp else 7.dp
    val shape = RoundedCornerShape(radius)
    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onToggle()
        },
        modifier = Modifier
            .height(28.dp)
            .then(
                if (isGlass) {
                    Modifier.agLiquidGlassLens(
                        cornerRadius = radius,
                        shape = shape,
                        elevatedShadow = false,
                        tintRimColor = if (imeVisible) AgCyan else AgBorder
                    )
                } else {
                    Modifier
                }
            ),
        shape = shape,
        color = when {
            isGlass && imeVisible -> AgCyan.copy(0.18f)
            isGlass -> Color(0x70FFFFFF)
            imeVisible -> AgCyan.copy(0.20f)
            else -> AgElevated
        },
        border = if (isGlass) null else BorderStroke(1.dp, if (imeVisible) AgCyan.copy(0.75f) else AgBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                AgIcons.Keyboard,
                contentDescription = if (imeVisible) "隐藏键盘" else "显示键盘",
                tint = if (imeVisible) AgCyan else AgText,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = "键盘",
                color = if (imeVisible) AgCyan else AgText,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun FnKeysTogglePill(expanded: Boolean, ctrlActive: Boolean, altActive: Boolean, onToggle: () -> Unit) {
    val active = expanded || ctrlActive || altActive
    val mod = "${if (ctrlActive) "C" else ""}${if (altActive) "A" else ""}"
    val label = if (mod.isNotEmpty()) "功能键·$mod ${if (expanded) "▴" else "▾"}" else "功能键 ${if (expanded) "▴" else "▾"}"
    val dot = if (ctrlActive || altActive) AgCyan else if (expanded) AgAccentLight else AgMuted
    AgHapticPill(
        dotColor = dot,
        text = label,
        textColor = if (active) AgText else AgMuted,
        bgColor = if (active) AgAccent.copy(0.22f) else AgElevated,
        borderColor = if (active) AgAccent.copy(0.75f) else AgBorder,
        onClick = onToggle
    )
}
