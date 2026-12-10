package com.gravityssh.app.features.keys

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.core.KeyDeployResult
import com.gravityssh.app.features.hosts.HostsStore
import com.gravityssh.app.shared.components.AgConfirmDialog
import com.gravityssh.app.shared.components.AgEmptyState
import com.gravityssh.app.shared.components.AgIcons
import com.gravityssh.app.shared.components.agLiquidGlassBar
import com.gravityssh.app.shared.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyVaultScreen(keys: KeysStore, hosts: HostsStore, onBack: () -> Unit) {
    val keysState by keys.state.collectAsStateWithLifecycle()
    val hostsState by hosts.state.collectAsStateWithLifecycle()
    val keyList = keysState.keys
    val servers = hostsState.servers
    val clipboard = LocalClipboardManager.current

    var showGenerate by rememberSaveable { mutableStateOf(false) }
    var showImport by rememberSaveable { mutableStateOf(false) }
    var renamingKeyId by rememberSaveable { mutableStateOf<String?>(null) }
    var deployingKeyId by rememberSaveable { mutableStateOf<String?>(null) }
    var unlockingKeyId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingKeyId by rememberSaveable { mutableStateOf<String?>(null) }

    val renamingKey = remember(keyList, renamingKeyId) {
        renamingKeyId?.let { id -> keyList.find { it.id == id } }
    }
    val deployingKey = remember(keyList, deployingKeyId) {
        deployingKeyId?.let { id -> keyList.find { it.id == id } }
    }
    val unlockingKey = remember(keyList, unlockingKeyId) {
        unlockingKeyId?.let { id -> keyList.find { it.id == id } }
    }
    val deletingKey = remember(keyList, deletingKeyId) {
        deletingKeyId?.let { id -> keyList.find { it.id == id } }
    }

    val isGlass = AgThemeState.currentSkin.isGlass

    Scaffold(
        containerColor = if (isGlass) Color.Transparent else AgBg,
        topBar = {
            TopAppBar(
                modifier = if (isGlass) Modifier.agLiquidGlassBar(topEdgeHighlight = false, bottomEdgeHighlight = true) else Modifier,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "返回", tint = AgText)
                    }
                },
                title = {
                    Text("密钥", style = MaterialTheme.typography.titleLarge, color = AgText)
                },
                actions = {
                    IconButton(onClick = { showImport = true }) {
                        Icon(AgIcons.FileUpload, contentDescription = "导入密钥", tint = AgCyan)
                    }
                    IconButton(onClick = { showGenerate = true }) {
                        Icon(Icons.Rounded.Add, contentDescription = "生成密钥", tint = AgAccent)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = if (isGlass) Color.Transparent else AgSurface
                )
            )
        }
    ) { padding ->
        if (keyList.isEmpty()) {
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
                AgEmptyState(
                    icon = AgIcons.Key,
                    title = "暂无密钥",
                    subtitle = "",
                    actionLabel = "生成密钥",
                    onAction = { showGenerate = true }
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(keyList, key = { it.id }) { key ->
                    KeyCardItem(
                        key = key,
                        onRename = {
                            if (key.usageCount > 0) {
                                keys.showToast("已关联服务器，已锁定")
                            } else {
                                renamingKeyId = key.id
                            }
                        },
                        onCopy = {
                            clipboard.setText(AnnotatedString(key.publicKey))
                            keys.showToast("已复制公钥")
                        },
                        onDeploy = { deployingKeyId = key.id },
                        onUnlock = { unlockingKeyId = key.id },
                        onDelete = {
                            if (key.usageCount > 0) {
                                keys.showToast("已关联服务器，已锁定")
                            } else {
                                deletingKeyId = key.id
                            }
                        }
                    )
                }
            }
        }
    }

    if (showGenerate) {
        GenerateKeyDialog(
            onGenerate = { t, n, c, done -> keys.generate(n, t, "", c, done) },
            onDismiss = { showGenerate = false }
        )
    }
    if (showImport) {
        ImportKeyDialog(
            onImport = { n, p, pass, c, done -> keys.import(n, p, pass, c, done) },
            onToast = { msg -> keys.showToast(msg) },
            onDismiss = { showImport = false }
        )
    }
    renamingKey?.let { key ->
        RenameKeyDialog(
            key = key,
            onRename = { newName, done -> keys.rename(key.id, newName, done) },
            onDismiss = { renamingKeyId = null }
        )
    }
    deployingKey?.let { key ->
        DeployKeyDialog(
            key = key,
            servers = servers,
            onDeploy = { targets, newPort, clearOldKeys ->
                keys.deploy(key.id, targets.map { it.id }, newPort, clearOldKeys)
                    .getOrElse { err ->
                        targets.map {
                            KeyDeployResult(
                                serverId = it.id,
                                serverName = it.name,
                                ok = false,
                                message = err.message ?: "部署失败"
                            )
                        }
                    }
            },
            onDismiss = { deployingKeyId = null }
        )
    }
    unlockingKey?.let { key ->
        UnlockKeyDialog(
            key = key,
            servers = servers,
            onUnlock = { targets, nextPassword ->
                val res = keys.unlockToPassword(key.id, targets.map { it.id }, nextPassword)
                    .getOrElse { err ->
                        targets.map {
                            KeyDeployResult(
                                serverId = it.id,
                                serverName = it.name,
                                ok = false,
                                message = err.message ?: "恢复失败"
                            )
                        }
                    }
                val okCount = res.count { it.ok }
                val failCount = res.size - okCount
                keys.showToast(if (failCount == 0) "已恢复密码登录" else "完成：$okCount 成功，$failCount 失败")
                res
            },
            onDismiss = { unlockingKeyId = null }
        )
    }
    deletingKey?.let { key ->
        AgConfirmDialog(
            title = "删除密钥",
            message = "确定删除密钥「${key.name}」？",
            confirmLabel = "删除",
            dangerous = true,
            onConfirm = { keys.delete(key.id); deletingKeyId = null },
            onDismiss = { deletingKeyId = null }
        )
    }
}
