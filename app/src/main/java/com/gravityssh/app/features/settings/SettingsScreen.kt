package com.gravityssh.app.features.settings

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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.core.ProxyConfig
import com.gravityssh.app.core.ProxyType
import com.gravityssh.app.features.diagnostics.DiagnosticsCard
import com.gravityssh.app.features.diagnostics.DiagnosticsStore
import com.gravityssh.app.features.hosts.HostsStore
import com.gravityssh.app.features.lock.LockStore
import com.gravityssh.app.features.snapshots.SnapshotsCard
import com.gravityssh.app.features.snapshots.SnapshotsStore
import com.gravityssh.app.shared.components.AgBadge
import com.gravityssh.app.shared.components.AgCard
import com.gravityssh.app.shared.components.AgFilterChip
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.components.AgPasswordField
import com.gravityssh.app.shared.components.AgSwitchRow
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.components.agLiquidGelCapsule
import com.gravityssh.app.shared.components.agLiquidGlassBar
import com.gravityssh.app.shared.components.agLiquidGlassLens
import com.gravityssh.app.shared.theme.*
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.roundToInt

internal fun formatSettingsRelaySubtitle(mode: String): String = when (mode) {
    "custom" -> "自定义中继"
    "default" -> "官方默认中继"
    else -> "未配置中继"
}

internal fun formatSettingsTunnelSubtitle(total: Int, running: Int): String? = when {
    running > 0 -> "$running 运行中 · 共 $total"
    total > 0 -> "$total 条"
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: SettingsStore,
    lock: LockStore,
    diagnostics: DiagnosticsStore,
    hosts: HostsStore,
    snapshots: SnapshotsStore,
    navSummary: StateFlow<SettingsNavSummary>,
    onOpenSync: () -> Unit,
    onOpenKeys: () -> Unit,
    onOpenTools: () -> Unit,
    onOpenTunnels: () -> Unit
) {
    val appSettings by settings.appSettings.collectAsStateWithLifecycle()
    val summary by navSummary.collectAsStateWithLifecycle()

    var fontSizeSlider by remember(appSettings.terminalFontSize) {
        mutableFloatStateOf(appSettings.terminalFontSize.toFloat())
    }

    val relaySubtitle = remember(summary.relayMode) {
        formatSettingsRelaySubtitle(summary.relayMode)
    }

    val isGlass = AgThemeState.currentSkin.isGlass

    Scaffold(
        containerColor = if (isGlass) Color.Transparent else AgBg,
        topBar = {
            TopAppBar(
                modifier = if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = false, bottomEdgeHighlight = true) else Modifier,
                title = { Text("设置", style = MaterialTheme.typography.titleLarge, color = AgText) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (isGlass) Color.Transparent else AgSurface
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsSkinSelectorCard(settings = settings)
            SettingsNavCard(
                icon = AgIcons.QrCode2,
                tint = AgCyan,
                borderColor = AgCyan.copy(alpha = 0.5f),
                title = "多端同步",
                subtitle = relaySubtitle,
                badgeText = if (summary.inboxCount > 0) "${summary.inboxCount}" else null,
                onClick = onOpenSync
            )
            SettingsNavCard(
                icon = AgIcons.Key,
                tint = AgAccent,
                title = "密钥",
                subtitle = null,
                onClick = onOpenKeys
            )
            SettingsNavCard(
                icon = AgIcons.SwapHoriz,
                tint = AgCyan,
                title = "隧道",
                subtitle = formatSettingsTunnelSubtitle(summary.tunnelCount, summary.runningTunnelCount),
                badgeText = if (summary.runningTunnelCount > 0) "${summary.runningTunnelCount}" else null,
                onClick = onOpenTunnels
            )
            SettingsNavCard(
                icon = AgIcons.Bolt,
                tint = AgCyan,
                title = "快捷",
                subtitle = "${summary.shortcutCount} 快捷命令 · ${summary.templateCount} 模板 · ${summary.historyCount} 历史",
                onClick = onOpenTools
            )

            AgCard {
                Text("终端", style = MaterialTheme.typography.titleMedium, color = AgText)
                Spacer(Modifier.height(6.dp))
                AgSwitchRow("自动补全", appSettings.autocompleteEnabled) { v -> settings.update { it.copy(autocompleteEnabled = v) } }
                AgSwitchRow("历史命令补全", appSettings.autocompleteFromHistory) { v -> settings.update { it.copy(autocompleteFromHistory = v) } }
                AgSwitchRow("默认英文输入", appSettings.autoSwitchEnglishIme) { v -> settings.update { it.copy(autoSwitchEnglishIme = v) } }
                AgSwitchRow("SFTP 跟随终端目录", appSettings.sftpFollowTerminal) { v -> settings.update { it.copy(sftpFollowTerminal = v) } }
                AgSwitchRow("主机监控", appSettings.monitorBarEnabled) { v -> settings.update { it.copy(monitorBarEnabled = v) } }
                AgSwitchRow("粘贴拦截", appSettings.pasteGuardEnabled) { v -> settings.update { it.copy(pasteGuardEnabled = v) } }
                AgSwitchRow("关键字高亮", appSettings.keywordHighlightEnabled) { v -> settings.update { it.copy(keywordHighlightEnabled = v) } }
                AgSwitchRow("记录命令历史", appSettings.recordCommands) { v -> settings.update { it.copy(recordCommands = v) } }
                AgSwitchRow("自动检查更新", appSettings.checkUpdatesOnStartup) { v -> settings.update { it.copy(checkUpdatesOnStartup = v) } }
                Spacer(Modifier.height(8.dp))
                Text("终端字号：${fontSizeSlider.roundToInt()} sp", style = MaterialTheme.typography.bodyMedium, color = AgText)
                Slider(
                    value = fontSizeSlider,
                    onValueChange = { fontSizeSlider = it },
                    onValueChangeFinished = {
                        val target = fontSizeSlider.roundToInt().coerceIn(10, 22)
                        if (target != appSettings.terminalFontSize) {
                            settings.update { it.copy(terminalFontSize = target) }
                        }
                    },
                    valueRange = 10f..22f,
                    steps = 11,
                    colors = SliderDefaults.colors(thumbColor = AgAccent, activeTrackColor = AgAccent)
                )
            }

            SettingsAppProxyCard(settings = settings)
            SettingsTouchCursorCard(settings = settings)
            SettingsSecuritySection(settings = settings, lock = lock, hosts = hosts)
            SnapshotsCard(store = snapshots)
            SettingsUpdateCard(settings = settings)
            DiagnosticsCard(store = diagnostics)
            Spacer(Modifier.height(20.dp))
        }
    }
}

@Composable
private fun SettingsSkinSelectorCard(settings: SettingsStore) {
    val activeSkin = AgThemeState.currentSkin
    val haptic = LocalHapticFeedback.current
    val skins = AgSkin.entries

    AgCard {
        Text("外观皮肤", style = MaterialTheme.typography.titleMedium, color = AgText)
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SkinOptionChip(
                    skin = skins[0],
                    selected = activeSkin == skins[0],
                    onSelect = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        settings.selectSkin(skins[0])
                    },
                    modifier = Modifier.weight(1f)
                )
                SkinOptionChip(
                    skin = skins[1],
                    selected = activeSkin == skins[1],
                    onSelect = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        settings.selectSkin(skins[1])
                    },
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SkinOptionChip(
                    skin = skins[2],
                    selected = activeSkin == skins[2],
                    onSelect = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        settings.selectSkin(skins[2])
                    },
                    modifier = Modifier.weight(1f)
                )
                SkinOptionChip(
                    skin = skins[3],
                    selected = activeSkin == skins[3],
                    onSelect = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        settings.selectSkin(skins[3])
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun SkinOptionChip(
    skin: AgSkin,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val preview = skin.palette()
    val currentSkin = AgThemeState.currentSkin
    val isLightTheme = currentSkin.isLight
    val isGlassTheme = currentSkin.isGlass
    val chipShape = RoundedCornerShape(if (isGlassTheme) 12.dp else 10.dp)
    val chipBg = when {
        isGlassTheme && selected -> AgAccent.copy(alpha = 0.88f)
        isGlassTheme -> Color(0x78FFFFFF)
        selected -> AgAccent.copy(alpha = if (isLightTheme) 0.12f else 0.22f)
        else -> AgElevated
    }
    val chipBorder = if (selected) AgAccent else AgBorder
    val labelColor = if (isGlassTheme && selected) Color.White else AgText

    Surface(
        onClick = onSelect,
        shape = chipShape,
        color = chipBg,
        border = if (isGlassTheme) null else BorderStroke(if (selected) 1.5.dp else 1.dp, chipBorder),
        modifier = modifier
            .height(44.dp)
            .then(
                when {
                    !isGlassTheme -> Modifier
                    selected -> Modifier.agLiquidGelCapsule(cornerRadius = 12.dp, gelColor = AgAccent)
                    else -> Modifier.agLiquidGlassLens(cornerRadius = 12.dp, shape = chipShape, elevatedShadow = false)
                }
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (skin.isGlass) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(
                                    Color(0xFFFFFFFF),
                                    Color(0xFFD6EEFF),
                                    Color(0xFF9AD2FF)
                                )
                            )
                        )
                        .border(1.2.dp, Color(0xF0FFFFFF), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color(0xFF3AA4FF), Color(0xFF007AFF))
                                )
                            )
                            .border(0.6.dp, Color(0xCCFFFFFF), CircleShape)
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(preview.bg)
                        .border(1.dp, preview.borderLight, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(preview.accent)
                    )
                }
            }
            Text(
                text = skin.label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SettingsAppProxyCard(settings: SettingsStore) {
    val appSettings by settings.appSettings.collectAsStateWithLifecycle()
    val testing by settings.testingProxy.collectAsStateWithLifecycle()
    val testStatus by settings.proxyTestStatus.collectAsStateWithLifecycle()

    var host by remember(appSettings.appProxyHost) { mutableStateOf(appSettings.appProxyHost) }
    var portText by remember(appSettings.appProxyPort) {
        mutableStateOf(if (appSettings.appProxyPort > 0) appSettings.appProxyPort.toString() else "")
    }
    var username by remember(appSettings.appProxyUsername) { mutableStateOf(appSettings.appProxyUsername) }
    var password by remember(appSettings.appProxyPassword) { mutableStateOf(appSettings.appProxyPassword) }
    val proxyType = if (appSettings.appProxyType.equals(ProxyType.SOCKS5, ignoreCase = true)) {
        ProxyType.SOCKS5
    } else {
        ProxyType.HTTP
    }

    val parsedPort = portText.trim().toIntOrNull() ?: 0
    val dirty = host.trim() != appSettings.appProxyHost ||
        parsedPort != appSettings.appProxyPort ||
        username.trim() != appSettings.appProxyUsername ||
        password != appSettings.appProxyPassword

    val commitProxyFields: () -> Unit = {
        settings.update {
            it.copy(
                appProxyType = proxyType,
                appProxyHost = host.trim(),
                appProxyPort = parsedPort.coerceIn(0, 65535),
                appProxyUsername = username.trim(),
                appProxyPassword = password
            )
        }
    }

    AgCard {
        Text("全局代理", style = MaterialTheme.typography.titleMedium, color = AgText)
        Spacer(Modifier.height(6.dp))
        AgSwitchRow("启用代理", appSettings.appProxyEnabled) { enabled ->
            settings.clearProxyTestStatus()
            settings.update {
                it.copy(
                    appProxyEnabled = enabled,
                    appProxyType = proxyType,
                    appProxyHost = host.trim(),
                    appProxyPort = parsedPort.coerceIn(0, 65535),
                    appProxyUsername = username.trim(),
                    appProxyPassword = password
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AgFilterChip(
                selected = proxyType == ProxyType.HTTP,
                onClick = {
                    settings.clearProxyTestStatus()
                    settings.update {
                        it.copy(
                            appProxyType = ProxyType.HTTP,
                            appProxyHost = host.trim(),
                            appProxyPort = parsedPort.coerceIn(0, 65535),
                            appProxyUsername = username.trim(),
                            appProxyPassword = password
                        )
                    }
                },
                label = "HTTP"
            )
            AgFilterChip(
                selected = proxyType == ProxyType.SOCKS5,
                onClick = {
                    settings.clearProxyTestStatus()
                    settings.update {
                        it.copy(
                            appProxyType = ProxyType.SOCKS5,
                            appProxyHost = host.trim(),
                            appProxyPort = parsedPort.coerceIn(0, 65535),
                            appProxyUsername = username.trim(),
                            appProxyPassword = password
                        )
                    }
                },
                label = "SOCKS5"
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AgTextField(
                value = host,
                onValueChange = {
                    host = it
                    settings.clearProxyTestStatus()
                },
                label = "地址",
                placeholder = "127.0.0.1",
                mono = true,
                modifier = Modifier.weight(2f)
            )
            AgTextField(
                value = portText,
                onValueChange = {
                    portText = it.filter { ch -> ch.isDigit() }.take(5)
                    settings.clearProxyTestStatus()
                },
                label = "端口",
                placeholder = "7890",
                mono = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AgTextField(
                value = username,
                onValueChange = {
                    username = it
                    settings.clearProxyTestStatus()
                },
                label = "账号",
                mono = true,
                modifier = Modifier.weight(1f)
            )
            AgPasswordField(
                value = password,
                onValueChange = {
                    password = it
                    settings.clearProxyTestStatus()
                },
                label = "密码",
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = {
                        if (dirty) commitProxyFields()
                        settings.testAppProxy(
                            ProxyConfig(
                                type = proxyType,
                                host = host.trim(),
                                port = parsedPort.coerceIn(0, 65535),
                                username = username.trim(),
                                password = password
                            )
                        )
                    },
                    enabled = !testing
                ) {
                    if (testing) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = AgCyan)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("测试连通", color = AgCyan)
                }
                if (dirty) {
                    Button(
                        onClick = commitProxyFields,
                        colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
                    ) {
                        Text("保存", color = Color.White)
                    }
                }
            }
            testStatus?.let { st ->
                val statusLabel = if (st.ok) {
                    "已连通 ${st.latencyMs}ms"
                } else {
                    st.message.ifBlank { "连接失败" }
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (st.ok) AgSuccess else AgDanger
                )
            }
        }
    }
}

@Composable
private fun SettingsNavCard(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String? = null,
    borderColor: Color = AgBorder,
    badgeText: String? = null,
    onClick: () -> Unit
) {
    AgCard(borderColor = borderColor, modifier = Modifier.clickable(onClick = onClick)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(28.dp))
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(title, style = MaterialTheme.typography.titleMedium, color = AgText)
                        if (!badgeText.isNullOrBlank()) {
                            AgBadge(text = badgeText, color = AgCyan)
                        }
                    }
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = AgMuted)
                    }
                }
            }
            Icon(AgIcons.ChevronRight, null, tint = AgMuted)
        }
    }
}
