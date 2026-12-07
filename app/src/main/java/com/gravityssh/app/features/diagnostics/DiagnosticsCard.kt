package com.gravityssh.app.features.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.core.DiagnosticEntry
import com.gravityssh.app.shared.components.AgCard
import com.gravityssh.app.shared.theme.AgAccent
import com.gravityssh.app.shared.theme.AgDanger
import com.gravityssh.app.shared.theme.AgMuted
import com.gravityssh.app.shared.theme.AgText
import com.gravityssh.app.shared.theme.AgWarning
import com.gravityssh.app.shared.theme.MonoFontFamily

private const val ROWS_SHOWN = 6

internal fun diagnosticsStatusLine(total: Long, errors: Int): String = "记录 $total · 异常 $errors"

@Composable
fun DiagnosticsCard(store: DiagnosticsStore) {
    val state by store.state.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(store) { store.refresh() }

    val summary = state.summary
    val rows = summary.entries.takeLast(ROWS_SHOWN).asReversed()

    AgCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("运行诊断", style = MaterialTheme.typography.titleMedium, color = AgText)
                Text(
                    diagnosticsStatusLine(summary.totalRecorded, summary.errorCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = AgMuted
                )
            }
        }
        if (rows.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            rows.forEach { entry -> DiagnosticRow(entry) }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { store.refresh() }) { Text("刷新", color = AgAccent) }
            TextButton(onClick = { store.copy { text -> clipboard.setText(AnnotatedString(text)) } }) {
                Text("复制", color = AgAccent)
            }
            TextButton(onClick = { store.clear() }) { Text("清空", color = AgDanger) }
        }
    }
}

@Composable
private fun DiagnosticRow(entry: DiagnosticEntry) {
    val level = entry.level.lowercase()
    val tone = when (level) {
        "error" -> AgDanger
        "warn", "warning" -> AgWarning
        else -> AgMuted
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "${entry.domain}·${entry.stage}",
            fontFamily = MonoFontFamily,
            fontSize = 11.sp,
            color = tone,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.width(120.dp)
        )
        Text(
            listOf(entry.code, entry.detail).filter { it.isNotBlank() }.joinToString(" "),
            fontFamily = MonoFontFamily,
            fontSize = 11.sp,
            color = AgMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
