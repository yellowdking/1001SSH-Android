package com.ssh1001.app.features.settings

import com.ssh1001.app.core.AppSettings
import com.ssh1001.app.core.CoreBridgeClient
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.LocalPrefs
import com.ssh1001.app.core.LocalSettings
import com.ssh1001.app.core.ProxyConfig
import com.ssh1001.app.core.ProxyTestResult
import com.ssh1001.app.core.ProxyType
import com.ssh1001.app.core.UpdateCheckResult
import com.ssh1001.app.core.VaultAware
import com.ssh1001.app.core.WebDAVRestoreResult
import com.ssh1001.app.core.WebDAVSyncSaveRequest
import com.ssh1001.app.core.WebDAVSyncView
import com.ssh1001.app.core.WebDAVTestResult
import com.ssh1001.app.core.call
import com.ssh1001.app.core.payloadOf
import com.ssh1001.app.core.rpc
import com.ssh1001.app.features.terminal.TouchCursorMode
import com.ssh1001.app.features.terminal.TouchSensitivity
import com.ssh1001.app.shared.Toaster
import com.ssh1001.app.shared.theme.AgSkin
import com.ssh1001.app.shared.theme.AgThemeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Counts/relay summary rendered by the Settings navigation cards (assembled in AppGraph from other slices). */
data class SettingsNavSummary(
    val shortcutCount: Int = 0,
    val templateCount: Int = 0,
    val historyCount: Int = 0,
    val tunnelCount: Int = 0,
    val runningTunnelCount: Int = 0,
    val relayMode: String = "",
    val inboxCount: Int = 0
)

data class WebdavFeedback(
    val ok: Boolean,
    val text: String
)

const val WEBDAV_REMOTE_EXISTS_PREFIX = "ERR_WEBDAV_REMOTE_EXISTS:"

/** Core [AppSettings] (vault-synced) + Android-only [LocalSettings] + WebDAV sync + update check. */
class SettingsStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    val toaster: Toaster,
    private val localPrefs: LocalPrefs
) : VaultAware {
    private val _appSettings = MutableStateFlow(AppSettings())
    val appSettings: StateFlow<AppSettings> = _appSettings.asStateFlow()

    val localSettings: StateFlow<LocalSettings> = localPrefs.settings

    private val _updateResult = MutableStateFlow<UpdateCheckResult?>(null)
    val updateResult: StateFlow<UpdateCheckResult?> = _updateResult.asStateFlow()

    private val _checkingUpdate = MutableStateFlow(false)
    val checkingUpdate: StateFlow<Boolean> = _checkingUpdate.asStateFlow()

    private val _testingProxy = MutableStateFlow(false)
    val testingProxy: StateFlow<Boolean> = _testingProxy.asStateFlow()

    private val _proxyTestStatus = MutableStateFlow<ProxyTestResult?>(null)
    val proxyTestStatus: StateFlow<ProxyTestResult?> = _proxyTestStatus.asStateFlow()

    private val _webdavView = MutableStateFlow(WebDAVSyncView())
    val webdavView: StateFlow<WebDAVSyncView> = _webdavView.asStateFlow()

    private val _webdavBusyAction = MutableStateFlow("")
    val webdavBusyAction: StateFlow<String> = _webdavBusyAction.asStateFlow()

    private val _webdavFeedback = MutableStateFlow<WebdavFeedback?>(null)
    val webdavFeedback: StateFlow<WebdavFeedback?> = _webdavFeedback.asStateFlow()

    var onWebdavRestored: (() -> Unit)? = null

    private var startupUpdateChecked = false

    init {
        val cachedSkin = AgSkin.fromId(localPrefs.settings.value.theme)
        AgThemeState.currentSkin = cachedSkin
        _appSettings.value = _appSettings.value.copy(theme = cachedSkin.id)

        scope.launch {
            core.events.collect { ev ->
                if (ev is CoreEvent.WebdavStatus) {
                    _webdavView.value = ev.view
                    if (!ev.view.syncing && ev.view.lastError.isBlank() && ev.view.lastSyncAt.isNotBlank()) {
                        _webdavFeedback.value = null
                    }
                }
            }
        }
    }

    private fun syncSkinFromSettings(rawTheme: String?) {
        val skin = AgSkin.fromId(rawTheme)
        AgThemeState.currentSkin = skin
        if (localPrefs.settings.value.theme != skin.id) {
            localPrefs.update { it.copy(theme = skin.id) }
        }
    }

    override fun onVaultUnlocked() {
        scope.launch {
            val loaded = core.call<AppSettings>("getSettings").getOrNull() ?: return@launch
            val normalized = loaded.copy(theme = AgSkin.fromId(loaded.theme).id)
            _appSettings.value = normalized
            syncSkinFromSettings(normalized.theme)
            core.call<WebDAVSyncView>("getWebDAVConfig").onSuccess { v ->
                _webdavView.value = v
            }
            if (!startupUpdateChecked) {
                startupUpdateChecked = true
                if (normalized.checkUpdatesOnStartup) checkUpdatesInternal(silent = true)
            }
        }
    }

    override fun onVaultLocked() {
        val keepTheme = AgThemeState.currentSkin.id
        _appSettings.value = AppSettings(theme = keepTheme)
        _updateResult.value = null
        _proxyTestStatus.value = null
        _webdavView.value = WebDAVSyncView()
        _webdavBusyAction.value = ""
        _webdavFeedback.value = null
    }

    fun refresh() {
        scope.launch {
            core.call<AppSettings>("getSettings").onSuccess { loaded ->
                val normalized = loaded.copy(theme = AgSkin.fromId(loaded.theme).id)
                _appSettings.value = normalized
                syncSkinFromSettings(normalized.theme)
            }
            core.call<WebDAVSyncView>("getWebDAVConfig").onSuccess { v ->
                _webdavView.value = v
            }
        }
    }

    fun selectSkin(skin: AgSkin) {
        AgThemeState.currentSkin = skin
        localPrefs.update { it.copy(theme = skin.id) }
        if (_appSettings.value.theme != skin.id) {
            _appSettings.value = _appSettings.value.copy(theme = skin.id)
        }
        update { it.copy(theme = skin.id) }
    }

    fun loadSshCache() {
        scope.launch {
            core.call<com.ssh1001.app.core.SSHCacheInfo>("getSSHCacheInfo")
        }
    }

    /** Applies [transform] to the current core settings and persists via `saveSettings`. */
    fun update(onSuccess: (() -> Unit)? = null, transform: (AppSettings) -> AppSettings) {
        val next = transform(_appSettings.value)
        val normalizedSkin = AgSkin.fromId(next.theme)
        val normalizedNext = next.copy(theme = normalizedSkin.id)
        if (normalizedNext.theme != _appSettings.value.theme || AgThemeState.currentSkin != normalizedSkin) {
            syncSkinFromSettings(normalizedSkin.id)
            _appSettings.value = normalizedNext
        }
        scope.launch {
            core.call<AppSettings>("saveSettings", payloadOf(normalizedNext))
                .onSuccess { saved ->
                    val normalizedSaved = saved.copy(theme = AgSkin.fromId(saved.theme).id)
                    _appSettings.value = normalizedSaved
                    syncSkinFromSettings(normalizedSaved.theme)
                    onSuccess?.invoke()
                }
                .onFailure { toaster.show("更新设置失败: ${it.message}") }
        }
    }

    fun updateAppSettings(transform: (AppSettings) -> AppSettings) = update(transform = transform)

    fun updateLocal(transform: (LocalSettings) -> LocalSettings) {
        localPrefs.update(transform)
    }

    fun cycleTouchCursorMode() {
        val next = TouchCursorMode.next(TouchCursorMode.fromId(localPrefs.settings.value.touchCursorMode))
        localPrefs.update { it.copy(touchCursorMode = next.id) }
        toaster.show("触控模式：${next.label}")
    }

    fun cycleTouchCursorSensitivity() {
        val next = TouchSensitivity.next(TouchSensitivity.fromId(localPrefs.settings.value.touchCursorSensitivity))
        localPrefs.update { it.copy(touchCursorSensitivity = next.id) }
        toaster.show("光标灵敏度：${next.label}")
    }

    fun clearProxyTestStatus() {
        _proxyTestStatus.value = null
    }

    fun testAppProxy(draft: ProxyConfig? = null) {
        val cur = _appSettings.value
        val cfg = draft ?: ProxyConfig(
            type = cur.appProxyType.lowercase().let { if (it == ProxyType.SOCKS5) ProxyType.SOCKS5 else ProxyType.HTTP },
            host = cur.appProxyHost.trim(),
            port = cur.appProxyPort,
            username = cur.appProxyUsername.trim(),
            password = cur.appProxyPassword
        )
        if (cfg.host.isBlank() || cfg.port !in 1..65535) {
            _proxyTestStatus.value = ProxyTestResult(ok = false, latencyMs = 0, message = "请填写地址和端口")
            return
        }
        if (!_testingProxy.compareAndSet(false, true)) return
        scope.launch {
            try {
                core.call<ProxyTestResult>("testAppProxy", payloadOf(cfg))
                    .onSuccess { res ->
                        _proxyTestStatus.value = res
                    }
                    .onFailure { err ->
                        _proxyTestStatus.value = ProxyTestResult(
                            ok = false,
                            latencyMs = 0,
                            message = err.message ?: "连接失败"
                        )
                    }
            } finally {
                _testingProxy.update { false }
            }
        }
    }

    // ---- WebDAV Encrypted Sync ----

    fun loadWebdavConfig() {
        scope.launch {
            core.call<WebDAVSyncView>("getWebDAVConfig").onSuccess { v ->
                _webdavView.value = v
            }
        }
    }

    fun clearWebdavFeedback() {
        _webdavFeedback.value = null
    }

    fun saveWebdavConfig(
        req: WebDAVSyncSaveRequest,
        showToast: Boolean = true,
        onDone: (Result<WebDAVSyncView>) -> Unit = {}
    ) {
        if (_webdavBusyAction.value.isNotEmpty()) return
        _webdavBusyAction.value = "save"
        _webdavFeedback.value = null
        scope.launch {
            try {
                val res = core.call<WebDAVSyncView>("saveWebDAVConfig", payloadOf(req))
                res.onSuccess { saved ->
                    _webdavView.value = saved
                    if (showToast) toaster.show("已保存")
                }.onFailure { err ->
                    val msg = err.message ?: "保存失败"
                    _webdavFeedback.value = WebdavFeedback(ok = false, text = msg)
                    toaster.show(msg)
                }
                onDone(res)
            } finally {
                _webdavBusyAction.value = ""
            }
        }
    }

    fun testWebdavConnection(req: WebDAVSyncSaveRequest) {
        if (_webdavBusyAction.value.isNotEmpty()) return
        if (req.url.isBlank() && !req.keepExistingUrl) {
            _webdavFeedback.value = WebdavFeedback(ok = false, text = "请输入地址")
            return
        }
        _webdavBusyAction.value = "test"
        _webdavFeedback.value = null
        scope.launch {
            try {
                core.call<WebDAVTestResult>("testWebDAVConnection", payloadOf(req))
                    .onSuccess { res ->
                        _webdavFeedback.value = if (res.ok) {
                            WebdavFeedback(ok = true, text = "已连通 ${res.latencyMs.coerceAtLeast(1L)}ms")
                        } else {
                            WebdavFeedback(ok = false, text = res.message.ifBlank { "连接失败" })
                        }
                    }
                    .onFailure { err ->
                        _webdavFeedback.value = WebdavFeedback(ok = false, text = err.message ?: "连接失败")
                    }
            } finally {
                _webdavBusyAction.value = ""
            }
        }
    }

    fun syncWebdavNow(
        req: WebDAVSyncSaveRequest,
        forceOverwriteEmpty: Boolean = false,
        onRemoteExistsGuard: () -> Unit = {},
        onDone: (Result<WebDAVSyncView>) -> Unit = {}
    ) {
        if (_webdavBusyAction.value.isNotEmpty()) return
        if (req.url.isBlank() && !req.keepExistingUrl) {
            _webdavFeedback.value = WebdavFeedback(ok = false, text = "请输入地址")
            return
        }
        if (req.syncPassword.isEmpty() && !req.keepExistingSyncPassword) {
            _webdavFeedback.value = WebdavFeedback(ok = false, text = "请设置同步密码")
            return
        }
        _webdavBusyAction.value = "sync"
        _webdavFeedback.value = null
        scope.launch {
            try {
                val payload = rpc("config" to payloadOf(req), "forceOverwriteEmpty" to forceOverwriteEmpty)
                val res = core.call<WebDAVSyncView>("syncWebDAVNow", payload)
                res.onSuccess { saved ->
                    _webdavView.value = saved
                    toaster.show("已同步")
                }.onFailure { err ->
                    val raw = err.message ?: "同步失败"
                    if (raw.contains(WEBDAV_REMOTE_EXISTS_PREFIX) && !forceOverwriteEmpty) {
                        onRemoteExistsGuard()
                    } else {
                        val clean = raw.replace(WEBDAV_REMOTE_EXISTS_PREFIX, "")
                        _webdavFeedback.value = WebdavFeedback(ok = false, text = clean)
                        toaster.show(clean)
                    }
                }
                onDone(res)
            } finally {
                _webdavBusyAction.value = ""
            }
        }
    }

    fun restoreWebdavSync(
        req: WebDAVSyncSaveRequest,
        onDone: (Result<WebDAVRestoreResult>) -> Unit = {}
    ) {
        if (_webdavBusyAction.value.isNotEmpty()) return
        if (req.url.isBlank() && !req.keepExistingUrl) {
            _webdavFeedback.value = WebdavFeedback(ok = false, text = "请输入地址")
            return
        }
        if (req.syncPassword.isEmpty() && !req.keepExistingSyncPassword) {
            _webdavFeedback.value = WebdavFeedback(ok = false, text = "请输入同步密码")
            return
        }
        _webdavBusyAction.value = "restore"
        _webdavFeedback.value = null
        scope.launch {
            try {
                val res = core.call<WebDAVRestoreResult>("restoreWebDAVSync", payloadOf(req))
                res.onSuccess {
                    core.call<WebDAVSyncView>("getWebDAVConfig").onSuccess { v ->
                        _webdavView.value = v
                    }
                    toaster.show("已恢复")
                    onWebdavRestored?.invoke()
                }.onFailure { err ->
                    val msg = err.message ?: "恢复失败"
                    _webdavFeedback.value = WebdavFeedback(ok = false, text = msg)
                    toaster.show(msg)
                }
                onDone(res)
            } finally {
                _webdavBusyAction.value = ""
            }
        }
    }

    fun clearWebdavConfig(onDone: (Result<WebDAVSyncView>) -> Unit = {}) {
        if (_webdavBusyAction.value.isNotEmpty()) return
        _webdavBusyAction.value = "clear"
        _webdavFeedback.value = null
        scope.launch {
            try {
                val res = core.call<WebDAVSyncView>("clearWebDAVConfig")
                res.onSuccess { cleared ->
                    _webdavView.value = cleared
                    toaster.show("已清除")
                }.onFailure { err ->
                    val msg = err.message ?: "清除失败"
                    _webdavFeedback.value = WebdavFeedback(ok = false, text = msg)
                    toaster.show(msg)
                }
                onDone(res)
            } finally {
                _webdavBusyAction.value = ""
            }
        }
    }

    fun checkUpdates(silent: Boolean = false) {
        scope.launch { checkUpdatesInternal(silent) }
    }

    private suspend fun checkUpdatesInternal(silent: Boolean) {
        if (!_checkingUpdate.compareAndSet(false, true)) return
        try {
            core.call<UpdateCheckResult>("checkForUpdates")
                .onSuccess { res ->
                    _updateResult.value = res
                    if (!silent) {
                        toaster.show(
                            if (res.hasUpdate) "发现新版本 v${res.latestVersion}" else "当前已是最新版本 v${res.currentVersion}"
                        )
                    }
                }
                .onFailure { if (!silent) toaster.show("检查更新失败: ${it.message}") }
        } finally {
            _checkingUpdate.update { false }
        }
    }
}
