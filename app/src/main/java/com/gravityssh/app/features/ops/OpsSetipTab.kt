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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.gravityssh.app.core.SetipComboPreset
import com.gravityssh.app.core.SetipInspectResult
import com.gravityssh.app.core.SetipListCacheStatus
import com.gravityssh.app.core.SetipRuleSpec
import com.gravityssh.app.core.SetipRunMode
import com.gravityssh.app.core.SetipServerConfig
import com.gravityssh.app.shared.components.AgBadge
import com.gravityssh.app.shared.components.AgFilterChip
import com.gravityssh.app.shared.components.AgSwitchRow
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgAccentLight
import com.gravityssh.app.shared.theme.AgBorder
import com.gravityssh.app.shared.theme.AgCyan
import com.gravityssh.app.shared.theme.AgDanger
import com.gravityssh.app.shared.theme.AgElevated
import com.gravityssh.app.shared.theme.AgInputBg
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgSuccess
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.AgThemeState
import com.gravityssh.app.shared.theme.AgWarning
import com.gravityssh.app.shared.theme.MonoFontFamily

internal fun formatSetipVersionBadges(inspect: SetipInspectResult?): Pair<String?, String?> {
    if (inspect == null) return null to null
    val curVer = inspect.version.trim().removePrefix("v").removePrefix("V")
    val currentBadge = if (curVer.isNotEmpty()) "v$curVer" else null
    val targetVer = inspect.localScriptVersion.trim().removePrefix("v").removePrefix("V")
    val upgradeBadge = if (inspect.needsScriptUpgrade) {
        if (targetVer.isNotEmpty()) "可更新 v$targetVer" else "可更新"
    } else {
        null
    }
    return currentBadge to upgradeBadge
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OpsSetipTab(
    ops: OpsStore,
    sessionId: String,
    serverId: String,
    cacheStatus: SetipListCacheStatus,
    inspectResult: SetipInspectResult?,
    draft: SetipServerConfig,
    loading: Boolean,
    busy: Boolean
) {
    val provinces = remember(cacheStatus.provinces) {
        cacheStatus.provinces.ifEmpty { DEFAULT_SETIP_PROVINCES }
    }
    var selectedRegions by remember(sessionId) { mutableStateOf(listOf("china")) }
    var portsInput by remember(sessionId) { mutableStateOf("") }
    var comboNameInput by remember(sessionId) { mutableStateOf("") }
    var showComboNameField by remember(sessionId) { mutableStateOf(false) }

    val selectedRegionCsv = remember(selectedRegions) {
        selectedRegions.joinToString(",")
    }

    if (loading && inspectResult == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = AgAccent)
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Mode & Status card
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
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AgFilterChip(
                            selected = draft.mode != SetipRunMode.SERVER,
                            onClick = {
                                ops.updateSetipDraft(sessionId, serverId) { it.copy(mode = SetipRunMode.LOCAL) }
                            },
                            label = "本地拉取"
                        )
                        AgFilterChip(
                            selected = draft.mode == SetipRunMode.SERVER,
                            onClick = {
                                ops.updateSetipDraft(sessionId, serverId) { it.copy(mode = SetipRunMode.SERVER) }
                            },
                            label = "服务器运行"
                        )
                    }
                    if (inspectResult?.installed == true) {
                        val paused = inspectResult.paused
                        TextButton(
                            onClick = { ops.toggleSetipPause(sessionId, !paused) },
                            enabled = !busy,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = if (paused) "恢复" else "暂停",
                                color = if (paused) AgSuccess else AgWarning,
                                fontSize = 12.sp
                            )
                        }
                    }
                }

                val (versionBadge, upgradeBadge) = remember(inspectResult) {
                    formatSetipVersionBadges(inspectResult)
                }

                if (draft.mode != SetipRunMode.SERVER) {
                    val cacheLabel = if (cacheStatus.fileCount > 0) {
                        "已缓存 ${cacheStatus.fileCount} 项"
                    } else {
                        "未拉取"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f).padding(end = 6.dp)
                        ) {
                            AgBadge(
                                text = cacheLabel,
                                color = if (cacheStatus.fileCount > 0) AgSuccess else AgMuted
                            )
                            if (versionBadge != null) {
                                AgBadge(text = versionBadge, color = AgCyan)
                            }
                            if (upgradeBadge != null) {
                                AgBadge(text = upgradeBadge, color = AgWarning)
                            }
                            if (inspectResult?.paused == true) {
                                AgBadge(text = "已暂停", color = AgWarning)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = { ops.refreshSetipLists() },
                                enabled = !busy,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("更新列表", color = AgCyan, fontSize = 12.sp)
                            }
                            OutlinedButton(
                                onClick = { ops.pushSetipLists(sessionId, serverId) },
                                enabled = !busy,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text("更新并推送", color = AgAccentLight, fontSize = 12.sp)
                            }
                        }
                    }
                } else if (versionBadge != null || upgradeBadge != null || inspectResult?.paused == true) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (versionBadge != null) {
                            AgBadge(text = versionBadge, color = AgCyan)
                        }
                        if (upgradeBadge != null) {
                            AgBadge(text = upgradeBadge, color = AgWarning)
                        }
                        if (inspectResult?.paused == true) {
                            AgBadge(text = "已暂停", color = AgWarning)
                        }
                    }
                }
            }
        }

        // 2. Region Selector (china, cn, Saved Combos, 34 Provinces)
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
                    Text("允许区域", style = MaterialTheme.typography.titleSmall, color = AgText)
                    val isMultiProvince = selectedRegions.size >= 2 &&
                        "china" !in selectedRegions &&
                        "cn" !in selectedRegions
                    if (isMultiProvince) {
                        TextButton(
                            onClick = { showComboNameField = !showComboNameField },
                            enabled = !busy,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                        ) {
                            Text("保存组合", color = AgCyan, fontSize = 12.sp)
                        }
                    }
                }

                // Builtin country presets
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RegionSmallChip(
                        label = "全国除港澳台",
                        selected = selectedRegions == listOf("china"),
                        selectedColor = AgCyan,
                        onClick = { selectedRegions = listOf("china") }
                    )
                    RegionSmallChip(
                        label = "全国",
                        selected = selectedRegions == listOf("cn"),
                        selectedColor = AgCyan,
                        onClick = { selectedRegions = listOf("cn") }
                    )
                }

                // Saved combo chips
                if (cacheStatus.combos.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        cacheStatus.combos.forEach { combo ->
                            SavedComboChip(
                                combo = combo,
                                selected = selectedRegions == combo.regions,
                                enabled = !busy,
                                onSelect = {
                                    if (combo.regions.isNotEmpty()) {
                                        selectedRegions = combo.regions
                                    }
                                },
                                onDelete = { ops.deleteSetipCombo(combo.id) }
                            )
                        }
                    }
                }

                if (showComboNameField) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AgTextField(
                            value = comboNameInput,
                            onValueChange = { comboNameInput = it },
                            label = "组合名称",
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                ops.saveSetipCombo(comboNameInput, selectedRegions) { saved ->
                                    if (saved != null) {
                                        comboNameInput = ""
                                        showComboNameField = false
                                    }
                                }
                            },
                            enabled = !busy && selectedRegions.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
                        ) {
                            Text("保存", color = Color.White, fontSize = 12.sp)
                        }
                    }
                }

                // 34 Provinces Grid (FlowRow)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    provinces.forEach { prov ->
                        val active = prov.short in selectedRegions
                        RegionSmallChip(
                            label = prov.name,
                            selected = active,
                            selectedColor = AgAccent,
                            onClick = {
                                val base = selectedRegions.filterNot { it == "china" || it == "cn" }
                                val next = if (active) base - prov.short else base + prov.short
                                selectedRegions = next.ifEmpty { listOf("china") }
                            }
                        )
                    }
                }
            }
        }

        // 3. Port Restriction Rules List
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
                    Text("端口规则", style = MaterialTheme.typography.titleSmall, color = AgText)
                    Text(
                        text = formatSetipRegionsDisplay(selectedRegionCsv),
                        style = MaterialTheme.typography.bodySmall,
                        color = AgCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AgTextField(
                        value = portsInput,
                        onValueChange = { portsInput = it },
                        label = "端口",
                        placeholder = "80,443",
                        mono = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (ops.addSetipRule(sessionId, serverId, portsInput, selectedRegionCsv)) {
                                portsInput = ""
                            }
                        },
                        enabled = !busy && portsInput.isNotBlank() && selectedRegionCsv.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
                    ) {
                        Text("+ 添加", color = Color.White, fontSize = 12.sp)
                    }
                }

                draft.rules.forEachIndexed { idx, rule ->
                    SetipRuleRow(
                        rule = rule,
                        enabled = !busy,
                        onToggle = { on -> ops.toggleSetipRule(sessionId, idx, on) },
                        onDelete = { ops.removeSetipRule(sessionId, idx) }
                    )
                }
            }
        }

        // 4. Optional Whitelist & NPM Rules
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = AgElevated,
            border = BorderStroke(1.dp, AgBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                AgTextField(
                    value = draft.whitelistV4,
                    onValueChange = { v ->
                        ops.updateSetipDraft(sessionId, serverId) { it.copy(whitelistV4 = v) }
                    },
                    label = "白名单",
                    placeholder = "1.2.3.4 10.0.0.0/8",
                    mono = true
                )
                AgSwitchRow(
                    label = "NPM 规则",
                    checked = draft.enableNpm,
                    enabled = !busy
                ) { on ->
                    ops.updateSetipDraft(sessionId, serverId) { it.copy(enableNpm = on) }
                }
                if (draft.enableNpm) {
                    AgSwitchRow(
                        label = "Cloudflare 真实 IP",
                        checked = draft.npmCfRealIp,
                        enabled = !busy
                    ) { on ->
                        ops.updateSetipDraft(sessionId, serverId) { it.copy(npmCfRealIp = on) }
                    }
                }
            }
        }

        // 5. Apply Button
        Button(
            onClick = { ops.applySetipConfig(sessionId, serverId) },
            enabled = !busy,
            colors = ButtonDefaults.buttonColors(containerColor = AgAccent),
            modifier = Modifier.fillMaxWidth().height(42.dp)
        ) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.White)
                Spacer(Modifier.width(8.dp))
            }
            Text("应用配置", color = Color.White, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun RegionSmallChip(
    label: String,
    selected: Boolean,
    selectedColor: Color,
    onClick: () -> Unit
) {
    val isLight = AgThemeState.currentSkin.isLight
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(7.dp),
        color = if (selected) selectedColor.copy(alpha = if (isLight) 0.14f else 0.22f) else Color.Transparent,
        border = BorderStroke(1.dp, if (selected) selectedColor else AgBorder)
    ) {
        Text(
            text = label,
            color = if (selected) AgText else AgMuted,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun SavedComboChip(
    combo: SetipComboPreset,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    val isLight = AgThemeState.currentSkin.isLight
    Surface(
        onClick = onSelect,
        enabled = enabled,
        shape = RoundedCornerShape(7.dp),
        color = if (selected) AgCyan.copy(alpha = if (isLight) 0.14f else 0.22f) else Color.Transparent,
        border = BorderStroke(1.dp, if (selected) AgCyan else AgBorder)
    ) {
        Row(
            modifier = Modifier.padding(start = 9.dp, end = 3.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = combo.name.ifBlank { combo.comboKey },
                color = AgText,
                fontSize = 11.sp,
                maxLines = 1
            )
            IconButton(
                onClick = onDelete,
                enabled = enabled,
                modifier = Modifier.size(20.dp)
            ) {
                Icon(Icons.Rounded.Close, "删除", tint = AgMuted, modifier = Modifier.size(12.dp))
            }
        }
    }
}

@Composable
private fun SetipRuleRow(
    rule: SetipRuleSpec,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = AgInputBg,
        border = BorderStroke(1.dp, AgBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = rule.ports,
                    fontFamily = MonoFontFamily,
                    fontSize = 12.sp,
                    color = AgText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formatSetipRegionsDisplay(rule.regions),
                    fontSize = 11.sp,
                    color = AgCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(
                    checked = rule.enabled,
                    onCheckedChange = onToggle,
                    enabled = enabled
                )
                IconButton(onClick = onDelete, enabled = enabled, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.Close, "删除", tint = AgDanger, modifier = Modifier.size(15.dp))
                }
            }
        }
    }
}
