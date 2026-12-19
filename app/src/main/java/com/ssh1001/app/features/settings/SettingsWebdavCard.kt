package com.ssh1001.app.features.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ssh1001.app.core.WebDAVSyncSaveRequest
import com.ssh1001.app.core.WebDAVSyncView
import com.ssh1001.app.shared.components.AgCard
import com.ssh1001.app.shared.components.AgConfirmDialog
import com.ssh1001.app.shared.components.AgPasswordField
import com.ssh1001.app.shared.components.AgSwitchRow
import com.ssh1001.app.shared.components.AgTextField
import com.ssh1001.app.shared.theme.AgAccent
import com.ssh1001.app.shared.theme.AgBorder
import com.ssh1001.app.shared.theme.AgCyan
import com.ssh1001.app.shared.theme.AgDanger
import com.ssh1001.app.shared.theme.AgMuted
import com.ssh1001.app.shared.theme.AgSuccess
import com.ssh1001.app.shared.theme.AgText
import com.ssh1001.app.shared.theme.MonoFontFamily
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal fun buildWebdavRequest(
    view: WebDAVSyncView,
    enabled: Boolean,
    urlInput: String,
    usernameInput: String,
    passwordInput: String,
    syncPasswordInput: String,
    insecureSkipVerify: Boolean
): WebDAVSyncSaveRequest {
    val cleanUrl = urlInput.trim()
    val cleanUser = usernameInput.trim()
    return WebDAVSyncSaveRequest(
        enabled = enabled,
        url = cleanUrl,
        keepExistingUrl = view.hasUrl && cleanUrl.isEmpty(),
        username = cleanUser,
        keepExistingUsername = view.hasUsername && cleanUser.isEmpty(),
        password = passwordInput,
        keepExistingPassword = view.hasPassword && passwordInput.isEmpty(),
        syncPassword = syncPasswordInput,
        keepExistingSyncPassword = view.hasSyncPassword && syncPasswordInput.isEmpty(),
        insecureSkipVerify = insecureSkipVerify
    )
}

internal fun formatWebdavSyncClock(iso: String): String {
    if (iso.isBlank()) return ""
    return runCatching {
        val dt = Instant.parse(iso).atZone(ZoneId.systemDefault())
        DateTimeFormatter.ofPattern("HH:mm").format(dt)
    }.getOrDefault("")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsWebdavCard(settings: SettingsStore) {
    val view by settings.webdavView.collectAsStateWithLifecycle()
    val busyAction by settings.webdavBusyAction.collectAsStateWithLifecycle()
    val feedback by settings.webdavFeedback.collectAsStateWithLifecycle()

    LaunchedEffect(settings) { settings.loadWebdavConfig() }

    // Volatile remember only — never rememberSaveable for credentials.
    var editing by remember { mutableStateOf(false) }
    var enabledDraft by remember(view.enabled, editing) { mutableStateOf(view.enabled) }
    var insecureDraft by remember(view.insecureSkipVerify, editing) { mutableStateOf(view.insecureSkipVerify) }
    var urlInput by remember { mutableStateOf("") }
    var usernameInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var syncPasswordInput by remember { mutableStateOf("") }

    var confirmRestore by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var confirmOverwriteEmpty by remember { mutableStateOf(false) }

    val resetDrafts: () -> Unit = {
        urlInput = ""
        usernameInput = ""
        passwordInput = ""
        syncPasswordInput = ""
        enabledDraft = view.enabled
        insecureDraft = view.insecureSkipVerify
    }

    val buildReq: (Boolean) -> WebDAVSyncSaveRequest = { nextEnabled ->
        buildWebdavRequest(
            view = view,
            enabled = nextEnabled,
            urlInput = urlInput,
            usernameInput = usernameInput,
            passwordInput = passwordInput,
            syncPasswordInput = syncPasswordInput,
            insecureSkipVerify = insecureDraft
        )
    }

    val busy = busyAction.isNotEmpty() || view.syncing
    val showHiddenCard = view.configured && !editing

    val statusBadge: WebdavFeedback? = when {
        view.syncing -> WebdavFeedback(ok = true, text = "同步中...")
        feedback != null -> feedback
        view.lastError.isNotBlank() -> WebdavFeedback(ok = false, text = view.lastError)
        else -> {
            val hm = formatWebdavSyncClock(view.lastSyncAt)
            if (hm.isNotEmpty()) WebdavFeedback(ok = true, text = "已同步 $hm") else null
        }
    }

    AgCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("WebDAV 同步", style = MaterialTheme.typography.titleMedium, color = AgText)
            statusBadge?.let { st ->
                Text(
                    text = st.text,
                    fontFamily = MonoFontFamily,
                    fontSize = 11.sp,
                    color = if (st.ok) AgSuccess else AgDanger,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        AgSwitchRow(
            label = "自动同步",
            checked = if (showHiddenCard) view.enabled else enabledDraft,
            enabled = !busy
        ) { nextEnabled ->
            if (showHiddenCard) {
                val req = buildWebdavRequest(
                    view = view,
                    enabled = nextEnabled,
                    urlInput = "",
                    usernameInput = "",
                    passwordInput = "",
                    syncPasswordInput = "",
                    insecureSkipVerify = view.insecureSkipVerify
                )
                settings.saveWebdavConfig(req, showToast = false)
            } else {
                enabledDraft = nextEnabled
                settings.clearWebdavFeedback()
            }
        }

        Spacer(Modifier.height(8.dp))

        if (showHiddenCard) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Rounded.Lock, contentDescription = null, tint = AgSuccess, modifier = Modifier.size(15.dp))
                Text("已加密保存", style = MaterialTheme.typography.bodySmall, color = AgSuccess)
            }
            Spacer(Modifier.height(10.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = { settings.testWebdavConnection(buildReq(view.enabled)) },
                    enabled = !busy,
                    shape = RoundedCornerShape(9.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    if (busyAction == "test") {
                        CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = AgCyan)
                        Spacer(Modifier.width(5.dp))
                    }
                    Text("测试连通", color = AgText, fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = { confirmRestore = true },
                    enabled = !busy,
                    border = BorderStroke(1.dp, AgAccent.copy(alpha = 0.6f)),
                    shape = RoundedCornerShape(9.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    if (busyAction == "restore") {
                        CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = AgAccent)
                        Spacer(Modifier.width(5.dp))
                    }
                    Text("恢复", color = AgAccent, fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = {
                        settings.syncWebdavNow(
                            req = buildReq(view.enabled),
                            forceOverwriteEmpty = false,
                            onRemoteExistsGuard = { confirmOverwriteEmpty = true }
                        )
                    },
                    enabled = !busy,
                    border = BorderStroke(1.dp, AgCyan.copy(alpha = 0.7f)),
                    shape = RoundedCornerShape(9.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    if (busyAction == "sync" || view.syncing) {
                        CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = AgCyan)
                        Spacer(Modifier.width(5.dp))
                    }
                    Text("立即同步", color = AgCyan, fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = {
                        resetDrafts()
                        settings.clearWebdavFeedback()
                        editing = true
                    },
                    enabled = !busy,
                    border = BorderStroke(1.dp, AgBorder),
                    shape = RoundedCornerShape(9.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text("修改", color = AgText, fontSize = 12.sp)
                }
            }
        } else {
            AgTextField(
                value = urlInput,
                onValueChange = { urlInput = it; settings.clearWebdavFeedback() },
                label = "地址",
                placeholder = if (view.hasUrl) "已保存" else "https://192.168.1.10:5006/1001ssh",
                mono = true,
                enabled = !busy
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgTextField(
                    value = usernameInput,
                    onValueChange = { usernameInput = it; settings.clearWebdavFeedback() },
                    label = "账号",
                    placeholder = if (view.hasUsername) "已保存" else "",
                    mono = true,
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                )
                AgPasswordField(
                    value = passwordInput,
                    onValueChange = { passwordInput = it; settings.clearWebdavFeedback() },
                    label = "密码",
                    placeholder = if (view.hasPassword) "已保存" else "",
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            AgPasswordField(
                value = syncPasswordInput,
                onValueChange = { syncPasswordInput = it; settings.clearWebdavFeedback() },
                label = "同步密码",
                placeholder = if (view.hasSyncPassword) "已保存" else "",
                enabled = !busy
            )
            Spacer(Modifier.height(4.dp))
            AgSwitchRow(
                label = "跳过证书校验",
                checked = insecureDraft,
                enabled = !busy
            ) { next ->
                insecureDraft = next
                settings.clearWebdavFeedback()
            }
            Spacer(Modifier.height(10.dp))

            val doSave: () -> Unit = saveBlock@{
                val req = buildReq(enabledDraft)
                if (req.url.isBlank() && !req.keepExistingUrl) {
                    settings.toaster.show("请输入地址")
                    return@saveBlock
                }
                if (req.syncPassword.isEmpty() && !req.keepExistingSyncPassword) {
                    settings.toaster.show("请设置同步密码")
                    return@saveBlock
                }
                settings.saveWebdavConfig(req) { res ->
                    if (res.isSuccess) {
                        urlInput = ""
                        usernameInput = ""
                        passwordInput = ""
                        syncPasswordInput = ""
                        editing = false
                    }
                }
            }

            if (view.configured) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { confirmClear = true },
                        enabled = !busy,
                        border = BorderStroke(1.dp, AgDanger.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("清除", color = AgDanger, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = {
                            resetDrafts()
                            settings.clearWebdavFeedback()
                            editing = false
                        },
                        enabled = !busy,
                        border = BorderStroke(1.dp, AgBorder),
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("取消", color = AgMuted, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { settings.testWebdavConnection(buildReq(enabledDraft)) },
                        enabled = !busy,
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        if (busyAction == "test") {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = AgCyan)
                            Spacer(Modifier.width(5.dp))
                        }
                        Text("测试连通", color = AgText, fontSize = 12.sp)
                    }
                    Button(
                        onClick = doSave,
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = AgAccent),
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        if (busyAction == "save") {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(5.dp))
                        }
                        Text("保存", color = Color.White, fontSize = 12.sp)
                    }
                }
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { settings.testWebdavConnection(buildReq(enabledDraft)) },
                        enabled = !busy,
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        if (busyAction == "test") {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = AgCyan)
                            Spacer(Modifier.width(5.dp))
                        }
                        Text("测试连通", color = AgText, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = { confirmRestore = true },
                        enabled = !busy,
                        border = BorderStroke(1.dp, AgAccent.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("恢复", color = AgAccent, fontSize = 12.sp)
                    }
                    OutlinedButton(
                        onClick = doSave,
                        enabled = !busy,
                        border = BorderStroke(1.dp, AgBorder),
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("保存", color = AgText, fontSize = 12.sp)
                    }
                    Button(
                        onClick = {
                            settings.syncWebdavNow(
                                req = buildReq(enabledDraft),
                                forceOverwriteEmpty = false,
                                onRemoteExistsGuard = { confirmOverwriteEmpty = true }
                            ) { res ->
                                if (res.isSuccess) {
                                    urlInput = ""
                                    usernameInput = ""
                                    passwordInput = ""
                                    syncPasswordInput = ""
                                    editing = false
                                }
                            }
                        },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = AgAccent),
                        shape = RoundedCornerShape(9.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        if (busyAction == "sync" || view.syncing) {
                            CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 2.dp, color = Color.White)
                            Spacer(Modifier.width(5.dp))
                        }
                        Text("立即同步", color = Color.White, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (confirmRestore) {
        AgConfirmDialog(
            title = "恢复配置",
            message = "确定从 WebDAV 恢复配置吗？",
            confirmLabel = "恢复",
            onConfirm = {
                confirmRestore = false
                settings.restoreWebdavSync(buildReq(if (showHiddenCard) view.enabled else enabledDraft)) { res ->
                    if (res.isSuccess) {
                        urlInput = ""
                        usernameInput = ""
                        passwordInput = ""
                        syncPasswordInput = ""
                        editing = false
                    }
                }
            },
            onDismiss = { confirmRestore = false }
        )
    }

    if (confirmClear) {
        AgConfirmDialog(
            title = "清除配置",
            message = "确定清除已保存的 WebDAV 配置吗？",
            confirmLabel = "清除",
            dangerous = true,
            onConfirm = {
                confirmClear = false
                settings.clearWebdavConfig { res ->
                    if (res.isSuccess) {
                        urlInput = ""
                        usernameInput = ""
                        passwordInput = ""
                        syncPasswordInput = ""
                        editing = false
                    }
                }
            },
            onDismiss = { confirmClear = false }
        )
    }

    if (confirmOverwriteEmpty) {
        AgConfirmDialog(
            title = "覆盖云端备份",
            message = "云端已有备份，本地为空，确定覆盖吗？",
            confirmLabel = "覆盖",
            dangerous = true,
            onConfirm = {
                confirmOverwriteEmpty = false
                settings.syncWebdavNow(
                    req = buildReq(if (showHiddenCard) view.enabled else enabledDraft),
                    forceOverwriteEmpty = true
                ) { res ->
                    if (res.isSuccess) {
                        urlInput = ""
                        usernameInput = ""
                        passwordInput = ""
                        syncPasswordInput = ""
                        editing = false
                    }
                }
            },
            onDismiss = { confirmOverwriteEmpty = false }
        )
    }
}
