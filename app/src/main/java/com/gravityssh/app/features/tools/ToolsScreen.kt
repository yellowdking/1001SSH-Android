package com.gravityssh.app.features.tools

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.core.BuiltinTemplate
import com.gravityssh.app.core.CommandShortcut
import com.gravityssh.app.features.batch.BatchExecSheet
import com.gravityssh.app.features.batch.BatchStore
import com.gravityssh.app.features.hosts.HostsStore
import com.gravityssh.app.features.terminal.TerminalStore
import com.gravityssh.app.shared.components.AgCommandConfirmDialog
import com.gravityssh.app.shared.components.AgConfirmDialog
import com.gravityssh.app.shared.components.AgEmptyState
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.components.AgTextField
import com.gravityssh.app.shared.components.agLiquidGlassBar
import com.gravityssh.app.shared.theme.*
import kotlinx.coroutines.flow.StateFlow

private data class PendingToolCommand(
    val title: String,
    val command: String,
    val safetyNote: String = "",
    val requiresSshPort: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
    tools: ToolsStore,
    hosts: HostsStore,
    batch: BatchStore,
    terminal: TerminalStore,
    activeSessionId: StateFlow<String?>,
    onJumpToTerminal: () -> Unit,
    onOpenTunnels: () -> Unit,
    onBack: () -> Unit
) {
    var tabIndex by rememberSaveable { mutableIntStateOf(0) }
    var search by rememberSaveable { mutableStateOf("") }
    var showBatchSheet by remember { mutableStateOf(false) }

    val toolsState by tools.state.collectAsStateWithLifecycle()
    val hostsState by hosts.state.collectAsStateWithLifecycle()
    val shortcuts = toolsState.shortcuts
    val templates = toolsState.templates
    val history = toolsState.history
    val historyCount = history.size
    var editingShortcutOpen by rememberSaveable { mutableStateOf(false) }
    var editingShortcutId by rememberSaveable { mutableStateOf<String?>(null) }
    var editingShortcutInitName by rememberSaveable { mutableStateOf("") }
    var editingShortcutInitCommand by rememberSaveable { mutableStateOf("") }
    var editingShortcutInitAutoExec by rememberSaveable { mutableStateOf(false) }

    var editingTemplateOpen by rememberSaveable { mutableStateOf(false) }
    var editingTemplateId by rememberSaveable { mutableStateOf<String?>(null) }

    var deletingShortcut by remember { mutableStateOf<CommandShortcut?>(null) }
    var deletingTemplate by remember { mutableStateOf<BuiltinTemplate?>(null) }
    var confirmClearHistory by remember { mutableStateOf(false) }
    var pendingCommand by remember { mutableStateOf<PendingToolCommand?>(null) }

    val editingShortcut = if (!editingShortcutOpen) {
        null
    } else {
        val id = editingShortcutId
        if (id.isNullOrBlank()) {
            CommandShortcut(
                name = editingShortcutInitName,
                command = editingShortcutInitCommand,
                autoExecute = editingShortcutInitAutoExec
            )
        } else {
            shortcuts.find { it.id == id }
        }
    }
    val editingTemplate = if (!editingTemplateOpen) {
        null
    } else {
        val id = editingTemplateId
        if (id.isNullOrBlank()) BuiltinTemplate() else templates.find { it.id == id }
    }

    LaunchedEffect(editingShortcutOpen, editingShortcutId, shortcuts) {
        if (editingShortcutOpen && !editingShortcutId.isNullOrBlank() && shortcuts.none { it.id == editingShortcutId }) {
            editingShortcutOpen = false
            editingShortcutId = null
        }
    }
    LaunchedEffect(editingTemplateOpen, editingTemplateId, templates) {
        if (editingTemplateOpen && !editingTemplateId.isNullOrBlank() && templates.none { it.id == editingTemplateId }) {
            editingTemplateOpen = false
            editingTemplateId = null
        }
    }

    val openShortcutEditor: (CommandShortcut) -> Unit = { sc ->
        editingShortcutId = sc.id.ifBlank { null }
        editingShortcutInitName = if (sc.id.isBlank()) sc.name else ""
        editingShortcutInitCommand = if (sc.id.isBlank()) sc.command else ""
        editingShortcutInitAutoExec = if (sc.id.isBlank()) sc.autoExecute else false
        editingShortcutOpen = true
    }

    val closeShortcutEditor: () -> Unit = {
        editingShortcutOpen = false
        editingShortcutId = null
        editingShortcutInitName = ""
        editingShortcutInitCommand = ""
        editingShortcutInitAutoExec = false
    }

    val openTemplateEditor: (BuiltinTemplate) -> Unit = { tpl ->
        editingTemplateId = tpl.id.ifBlank { null }
        editingTemplateOpen = true
    }

    val closeTemplateEditor: () -> Unit = {
        editingTemplateOpen = false
        editingTemplateId = null
    }

    val q = remember(search) { search.trim().lowercase() }
    val filteredShortcuts = remember(shortcuts, q) {
        shortcuts.filter {
            q.isEmpty() ||
                it.name.lowercase().contains(q) ||
                it.command.lowercase().contains(q) ||
                it.category.lowercase().contains(q)
        }.sortedByDescending { it.pinned }
    }
    val filteredTemplates = remember(templates, q) {
        templates.filter {
            q.isEmpty() ||
                it.name.lowercase().contains(q) ||
                it.description.lowercase().contains(q) ||
                it.command.lowercase().contains(q) ||
                it.category.lowercase().contains(q)
        }
    }
    val filteredHistory = remember(history, q) {
        history.filter {
            q.isEmpty() ||
                it.command.lowercase().contains(q) ||
                it.serverName.lowercase().contains(q)
        }.take(200)
    }

    val execOrWarn: (String, Boolean) -> Unit = { cmd, autoExec ->
        val sid = activeSessionId.value.orEmpty()
        if (terminal.runScript(sid, cmd, autoExec)) {
            onJumpToTerminal()
        }
    }

    val requestConfirmRun: (PendingToolCommand) -> Unit = requestConfirmRun@{ pending ->
        val activeSess = terminal.state.value.activeSession
        if (activeSess == null || !activeSess.isConnected) {
            tools.showToast("请先连接 SSH 终端")
            return@requestConfirmRun
        }
        pendingCommand = pending
    }

    val isGlass = AgThemeState.currentSkin.isGlass

    Scaffold(
        containerColor = if (isGlass) Color.Transparent else AgBg,
        topBar = {
            TopAppBar(
                modifier = if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = false, bottomEdgeHighlight = false) else Modifier,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = AgText)
                    }
                },
                title = { Text("快捷中心", style = MaterialTheme.typography.titleLarge, color = AgText) },
                actions = {
                    TextButton(onClick = onOpenTunnels) {
                        Text("隧道", color = AgCyan)
                    }
                    TextButton(onClick = { showBatchSheet = true }) {
                        Text("批量", color = AgAccent)
                    }
                    when (tabIndex) {
                        0 -> IconButton(onClick = { openShortcutEditor(CommandShortcut()) }) { Icon(Icons.Rounded.Add, "新建", tint = AgAccent) }
                        1 -> {
                            IconButton(onClick = { tools.loadPresetTemplates() }) { Icon(AgIcons.Download, "预置", tint = AgCyan) }
                            IconButton(onClick = { openTemplateEditor(BuiltinTemplate()) }) { Icon(Icons.Rounded.Add, "新建", tint = AgAccent) }
                        }
                        2 -> IconButton(onClick = { confirmClearHistory = true }, enabled = historyCount > 0) {
                            Icon(AgIcons.DeleteSweep, "清空", tint = if (historyCount > 0) AgDanger else AgMuted)
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (isGlass) Color.Transparent else AgSurface
                )
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
            TabRow(
                selectedTabIndex = tabIndex,
                modifier = if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = false, bottomEdgeHighlight = true) else Modifier,
                containerColor = if (isGlass) Color.Transparent else AgSurface,
                contentColor = AgAccent
            ) {
                listOf("快捷命令(${shortcuts.size})", "运维模板(${templates.size})", "历史($historyCount)").forEachIndexed { idx, t ->
                    Tab(
                        selected = tabIndex == idx,
                        onClick = { tabIndex = idx },
                        text = {
                            Text(
                                t,
                                color = if (tabIndex == idx) AgText else AgMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    )
                }
            }
            Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                AgTextField(search, { search = it }, "筛选关键字", placeholder = "名称 / 命令 / 分类")
            }

            val isEmptyTab = when (tabIndex) {
                0 -> filteredShortcuts.isEmpty()
                1 -> filteredTemplates.isEmpty()
                else -> filteredHistory.isEmpty()
            }
            if (isEmptyTab) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    when (tabIndex) {
                        0 -> AgEmptyState(
                            icon = AgIcons.Bolt,
                            title = if (shortcuts.isEmpty()) "暂无快捷命令" else "无匹配结果",
                            subtitle = "",
                            actionLabel = if (shortcuts.isEmpty()) "新建快捷命令" else null,
                            onAction = if (shortcuts.isEmpty()) { { openShortcutEditor(CommandShortcut()) } } else null
                        )
                        1 -> AgEmptyState(
                            icon = AgIcons.Terminal,
                            title = if (templates.isEmpty()) "暂无运维模板" else "无匹配结果",
                            subtitle = "",
                            actionLabel = if (templates.isEmpty()) "加载预置模板" else null,
                            onAction = if (templates.isEmpty()) { { tools.loadPresetTemplates() } } else null
                        )
                        else -> AgEmptyState(
                            icon = AgIcons.History,
                            title = if (historyCount == 0) "暂无历史记录" else "无匹配结果",
                            subtitle = ""
                        )
                    }
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (tabIndex) {
                        0 -> items(filteredShortcuts, key = { it.id }) { sc ->
                            ShortcutItemCard(sc, { tools.saveShortcut(sc.copy(pinned = !sc.pinned)) }, {
                                val sid = activeSessionId.value.orEmpty()
                                if (terminal.runShortcut(sid, sc.id, sc.autoExecute, onSuccess = { tools.refreshShortcuts() })) {
                                    onJumpToTerminal()
                                }
                            }, { openShortcutEditor(sc) }, { deletingShortcut = sc })
                        }
                        1 -> items(filteredTemplates, key = { it.id }) { tpl ->
                            TemplateItemCard(
                                tpl = tpl,
                                onRun = {
                                    requestConfirmRun(
                                        PendingToolCommand(
                                            title = "确认执行模板：${tpl.name}",
                                            command = tpl.command,
                                            safetyNote = tpl.safetyNote,
                                            requiresSshPort = isSshPortTemplate(tpl)
                                        )
                                    )
                                },
                                onEdit = { openTemplateEditor(tpl) },
                                onDelete = { deletingTemplate = tpl }
                            )
                        }
                        else -> items(filteredHistory, key = { it.id }) { rec ->
                            HistoryItemCard(
                                rec = rec,
                                onStar = { openShortcutEditor(CommandShortcut(name = rec.command.take(24), command = rec.command, autoExecute = true)) },
                                onRun = {
                                    requestConfirmRun(
                                        PendingToolCommand(
                                            title = "确认执行历史命令",
                                            command = rec.command
                                        )
                                    )
                                },
                                onDelete = { tools.deleteHistory(rec.id) }
                            )
                        }
                    }
                }
            }
        }
    }

    pendingCommand?.let { pending ->
        AgCommandConfirmDialog(
            title = pending.title,
            command = pending.command,
            safetyNote = pending.safetyNote,
            requiresSshPort = pending.requiresSshPort,
            onConfirm = { resolved ->
                pendingCommand = null
                execOrWarn(resolved, true)
            },
            onDismiss = { pendingCommand = null }
        )
    }

    editingShortcut?.let {
        ShortcutEditorDialog(
            initial = it,
            onSave = { s -> tools.saveShortcut(s); closeShortcutEditor() },
            onDismiss = closeShortcutEditor
        )
    }
    editingTemplate?.let {
        TemplateEditorDialog(
            initial = it,
            onSave = { t -> tools.saveTemplate(t); closeTemplateEditor() },
            onDismiss = closeTemplateEditor
        )
    }
    deletingShortcut?.let { sc ->
        AgConfirmDialog(
            title = "删除快捷命令",
            message = "确定删除快捷命令「${sc.name}」？",
            confirmLabel = "删除",
            dangerous = true,
            onConfirm = { tools.deleteShortcut(sc.id); deletingShortcut = null },
            onDismiss = { deletingShortcut = null }
        )
    }
    deletingTemplate?.let { tpl ->
        AgConfirmDialog(
            title = "删除运维模板",
            message = "确定删除运维模板「${tpl.name}」？",
            confirmLabel = "删除",
            dangerous = true,
            onConfirm = { tools.deleteTemplate(tpl.id); deletingTemplate = null },
            onDismiss = { deletingTemplate = null }
        )
    }
    if (confirmClearHistory) {
        AgConfirmDialog("清空命令历史", "确定清空所有本地命令历史？", "清空", dangerous = true, onConfirm = { tools.clearHistory(); confirmClearHistory = false }, onDismiss = { confirmClearHistory = false })
    }
    if (showBatchSheet) {
        BatchExecSheet(
            batch = batch,
            servers = hostsState.servers,
            shortcuts = shortcuts,
            templates = templates,
            onDismiss = { showBatchSheet = false }
        )
    }
}
