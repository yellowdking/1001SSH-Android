package com.gravityssh.app.features.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.features.terminal.TouchCursorMode
import com.gravityssh.app.features.terminal.TouchSensitivity
import com.gravityssh.app.shared.components.AgCard
import com.gravityssh.app.shared.components.AgFilterChip
import com.gravityssh.app.shared.components.AgSwitchRow
import com.gravityssh.app.shared.theme.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsTouchCursorCard(settings: SettingsStore) {
    val local by settings.localSettings.collectAsStateWithLifecycle()
    val curMode = TouchCursorMode.fromId(local.touchCursorMode)
    val curSens = TouchSensitivity.fromId(local.touchCursorSensitivity)

    AgCard {
        Text("触控光标", style = MaterialTheme.typography.titleMedium, color = AgText)
        Spacer(Modifier.height(8.dp))

        Text("触控模式", style = MaterialTheme.typography.labelMedium, color = AgMuted)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            TouchCursorMode.entries.forEach { m ->
                AgFilterChip(
                    selected = curMode == m,
                    onClick = { settings.updateLocal { it.copy(touchCursorMode = m.id) } },
                    label = m.label,
                    selectedColor = AgAccent
                )
            }
        }

        Spacer(Modifier.height(8.dp))
        Text("灵敏度", style = MaterialTheme.typography.labelMedium, color = AgMuted)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            TouchSensitivity.entries.forEach { s ->
                AgFilterChip(
                    selected = curSens == s,
                    onClick = { settings.updateLocal { it.copy(touchCursorSensitivity = s.id) } },
                    label = s.label,
                    selectedColor = AgCyan
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        AgSwitchRow("惯性滑行", local.touchCursorFling) { v ->
            settings.updateLocal { it.copy(touchCursorFling = v) }
        }
    }
}
