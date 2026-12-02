package com.gravityssh.app.ui.keys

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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gravityssh.app.model.SSHKeyRecord
import com.gravityssh.app.model.ServerConfig
import com.gravityssh.app.ui.*
import com.gravityssh.app.ui.components.AgConfirmDialog
import com.gravityssh.app.ui.components.AgEmptyState
import com.gravityssh.app.ui.components.AgIcons
import com.gravityssh.app.ui.theme.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private data class KeysVaultSlice(
    val keys: List<SSHKeyRecord>,
    val servers: List<ServerConfig>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyVaultScreen(viewModel: AppViewModel, onBack: () -> Unit) {
    val slice by remember(viewModel) {
        viewModel.vaultState
            .map { KeysVaultSlice(it.data.sshKeys, it.data.servers) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = viewModel.vaultState.value.data.let { KeysVaultSlice(it.sshKeys, it.servers) }
    )
    val keys = slice.keys
    val servers = slice.servers
    val clipboard = LocalClipboardManager.current

    var showGenerate by rememberSaveable { mutableStateOf(false) }
    var showImport by rememberSaveable { mutableStateOf(false) }
    var renamingKeyId by rememberSaveable { mutableStateOf<String?>(null) }
    var deployingKeyId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingKeyId by rememberSaveable { mutableStateOf<String?>(null) }

    val renamingKey = remember(keys, renamingKeyId) {
        renamingKeyId?.let { id -> keys.find { it.id == id } }
    }
    val deployingKey = remember(keys, deployingKeyId) {
        deployingKeyId?.let { id -> keys.find { it.id == id } }
    }
    val deletingKey = remember(keys, deletingKeyId) {
        deletingKeyId?.let { id -> keys.find { it.id == id } }
    }

    Scaffold(
        containerColor = AgBg,
        topBar = {
            TopAppBar(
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
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AgSurface)
            )
        }
    ) { padding ->
        if (keys.isEmpty()) {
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
                items(keys, key = { it.id }) { key ->
                    KeyCardItem(
                        key = key,
                        onRename = { renamingKeyId = key.id },
                        onCopy = {
                            clipboard.setText(AnnotatedString(key.publicKey))
                            viewModel.showToast("已复制公钥")
                        },
                        onDeploy = { deployingKeyId = key.id },
                        onDelete = { deletingKeyId = key.id }
                    )
                }
            }
        }
    }

    if (showGenerate) {
        GenerateKeyDialog(
            onGenerate = { t, n, c, done -> viewModel.generateKey(t, n, c, done) },
            onDismiss = { showGenerate = false }
        )
    }
    if (showImport) {
        ImportKeyDialog(
            onImport = { n, p, pass, c, done -> viewModel.importKey(n, p, pass, c, done) },
            onToast = { msg -> viewModel.showToast(msg) },
            onDismiss = { showImport = false }
        )
    }
    renamingKey?.let { key ->
        RenameKeyDialog(
            key = key,
            onRename = { newName, done -> viewModel.renameKey(key.id, newName, done) },
            onDismiss = { renamingKeyId = null }
        )
    }
    deployingKey?.let { key ->
        DeployKeyDialog(
            key = key,
            servers = servers,
            onDeploy = { targets, newPort, clearOldKeys -> viewModel.deployKey(key, targets, newPort, clearOldKeys) },
            onDismiss = { deployingKeyId = null }
        )
    }
    deletingKey?.let { key ->
        AgConfirmDialog(
            title = "删除密钥",
            message = "确定删除密钥「${key.name}」？",
            confirmLabel = "删除",
            dangerous = true,
            onConfirm = { viewModel.deleteKey(key.id); deletingKeyId = null },
            onDismiss = { deletingKeyId = null }
        )
    }
}
