package com.gravityssh.app.features.settings

import com.gravityssh.app.core.AppSettings
import com.gravityssh.app.core.CoreBridgeClient
import com.gravityssh.app.core.LocalPrefs
import com.gravityssh.app.core.LocalSettings
import com.gravityssh.app.core.ProxyConfig
import com.gravityssh.app.core.ProxyTestResult
import com.gravityssh.app.core.ProxyType
import com.gravityssh.app.core.UpdateCheckResult
import com.gravityssh.app.core.VaultAware
import com.gravityssh.app.core.call
import com.gravityssh.app.core.payloadOf
import com.gravityssh.app.features.terminal.TouchCursorMode
import com.gravityssh.app.features.terminal.TouchSensitivity
import com.gravityssh.app.shared.Toaster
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

/** Core [AppSettings] (vault-synced) + Android-only [LocalSettings] + update check. */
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

    private var startupUpdateChecked = false

    override fun onVaultUnlocked() {
        scope.launch {
            val loaded = core.call<AppSettings>("getSettings").getOrNull() ?: return@launch
            _appSettings.value = loaded
            if (!startupUpdateChecked) {
                startupUpdateChecked = true
                if (loaded.checkUpdatesOnStartup) checkUpdatesInternal(silent = true)
            }
        }
    }

    override fun onVaultLocked() {
        _appSettings.value = AppSettings()
        _updateResult.value = null
        _proxyTestStatus.value = null
    }

    fun refresh() {
        scope.launch {
            core.call<AppSettings>("getSettings").onSuccess { _appSettings.value = it }
        }
    }

    fun loadSshCache() {
        scope.launch {
            core.call<com.gravityssh.app.core.SSHCacheInfo>("getSSHCacheInfo")
        }
    }

    /** Applies [transform] to the current core settings and persists via `saveSettings`. */
    fun update(onSuccess: (() -> Unit)? = null, transform: (AppSettings) -> AppSettings) {
        val next = transform(_appSettings.value)
        scope.launch {
            core.call<AppSettings>("saveSettings", payloadOf(next))
                .onSuccess { saved ->
                    _appSettings.value = saved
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
