package com.gravityssh.app.ui.keys

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.gravityssh.app.model.SSHKeyRecord
import com.gravityssh.app.ui.components.AgFilterChip
import com.gravityssh.app.ui.components.AgPasswordField
import com.gravityssh.app.ui.components.AgTextField
import com.gravityssh.app.ui.theme.*
import com.gravityssh.app.vault.VaultCrudOps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private const val MAX_KEY_FILE_BYTES = 256 * 1024

private fun readKeyFileAndSuggestName(context: Context, uri: Uri): Pair<String, String> {
    var rawDisplayName: String? = null
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && !cursor.isNull(idx)) {
                    rawDisplayName = cursor.getString(idx)
                }
            }
        }
    }
    val suggestedName = VaultCrudOps.suggestImportedKeyName(rawDisplayName ?: uri.lastPathSegment)
    val stream = context.contentResolver.openInputStream(uri)
        ?: throw IllegalStateException("无法打开所选私钥文件")
    val pemText = stream.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > MAX_KEY_FILE_BYTES) {
                throw IllegalArgumentException("私钥文件过大（上限 256 KB）")
            }
            out.write(buf, 0, n)
        }
        out.toString(Charsets.UTF_8.name())
    }
    return pemText to suggestedName
}

@Composable
fun RenameKeyDialog(
    key: SSHKeyRecord,
    onRename: (newName: String, onResult: (Boolean) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var name by rememberSaveable(key.id) { mutableStateOf(key.name) }
    var busy by remember { mutableStateOf(false) }
    val cleanName = VaultCrudOps.sanitizeSshKeyName(name)

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = AgPanel,
        title = { Text("重命名密钥", color = AgText) },
        text = {
            AgTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = "密钥名称",
                enabled = !busy
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    if (busy || cleanName.isEmpty()) return@Button
                    busy = true
                    onRename(cleanName) { ok ->
                        busy = false
                        if (ok) onDismiss()
                    }
                },
                enabled = !busy && cleanName.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (busy) "保存中..." else "保存", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) { Text("取消", color = AgMuted) }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GenerateKeyDialog(
    onGenerate: (type: String, name: String, comment: String, onResult: (Boolean) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var keyType by rememberSaveable { mutableStateOf("ed25519") }
    var name by rememberSaveable { mutableStateOf("") }
    var comment by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = AgPanel,
        title = { Text("生成密钥", color = AgText) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AgTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = "密钥名称",
                    placeholder = "输入名称（留空自动命名）",
                    enabled = !busy
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    AgFilterChip(
                        selected = keyType == "ed25519",
                        onClick = { if (!busy) keyType = "ed25519" },
                        label = "Ed25519",
                        enabled = !busy
                    )
                    AgFilterChip(
                        selected = keyType == "rsa",
                        onClick = { if (!busy) keyType = "rsa" },
                        label = "RSA-4096",
                        enabled = !busy
                    )
                }
                AgTextField(comment, { comment = it }, "公钥注释（可选）", mono = true, enabled = !busy)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (busy) return@Button
                    busy = true
                    onGenerate(keyType, name.trim(), comment) { ok ->
                        busy = false
                        if (ok) onDismiss()
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (busy) "生成中..." else "生成", color = Color.White)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消", color = AgMuted) } }
    )
}

@Composable
fun ImportKeyDialog(
    onImport: (name: String, pem: String, passphrase: String, comment: String, onResult: (Boolean) -> Unit) -> Unit,
    onToast: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    // Keep private key PEM and passphrase in-memory only (never persisted to SavedInstanceState Bundle).
    var pem by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var comment by rememberSaveable { mutableStateOf("") }
    var readingFile by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null || readingFile || busy) return@rememberLauncherForActivityResult
        readingFile = true
        scope.launch {
            try {
                val (text, suggestedName) = withContext(Dispatchers.IO) {
                    readKeyFileAndSuggestName(context, uri)
                }
                pem = text
                if (name.isBlank() && suggestedName.isNotEmpty()) {
                    name = suggestedName
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                onToast("读取私钥文件失败: ${err.message ?: "未知错误"}")
            } finally {
                readingFile = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy && !readingFile) onDismiss() },
        containerColor = AgPanel,
        title = { Text("导入密钥", color = AgText) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { filePicker.launch(arrayOf("*/*")) },
                    enabled = !busy && !readingFile,
                    border = BorderStroke(1.dp, AgCyan.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (readingFile) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = AgCyan)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(if (readingFile) "读取中..." else "选择私钥文件", color = AgCyan)
                }
                AgTextField(name, { name = it }, "密钥名称", placeholder = "输入名称（留空自动命名）", enabled = !busy)
                AgTextField(pem, { pem = it }, "私钥内容", mono = true, singleLine = false, maxLines = 6, enabled = !busy)
                AgPasswordField(passphrase, { passphrase = it }, "私钥口令（可选）", enabled = !busy)
                AgTextField(comment, { comment = it }, "备注（可选）", mono = true, enabled = !busy)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (busy || readingFile) return@Button
                    busy = true
                    onImport(name.trim(), pem, passphrase, comment) { ok ->
                        busy = false
                        if (ok) onDismiss()
                    }
                },
                enabled = pem.isNotBlank() && !busy && !readingFile,
                colors = ButtonDefaults.buttonColors(containerColor = AgAccent)
            ) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = Color.White)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (busy) "导入中..." else "导入", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy && !readingFile) { Text("取消", color = AgMuted) }
        }
    )
}
