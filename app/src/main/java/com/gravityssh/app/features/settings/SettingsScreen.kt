package com.gravityssh.app.features.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.features.diagnostics.DiagnosticsCard
import com.gravityssh.app.features.diagnostics.DiagnosticsStore
import com.gravityssh.app.features.hosts.HostsStore
import com.gravityssh.app.features.lock.LockStore
import com.gravityssh.app.features.snapshots.SnapshotsCard
import com.gravityssh.app.features.snapshots.SnapshotsStore
import com.gravityssh.app.shared.components.AgBadge
import com.gravityssh.app.shared.components.AgCard
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.components.AgSwitchRow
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

    Scaffold(
        containerColor = AgBg,
        topBar = {
            TopAppBar(
                title = { Text("设置", style = MaterialTheme.typography.titleLarge, color = AgText) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AgSurface)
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
