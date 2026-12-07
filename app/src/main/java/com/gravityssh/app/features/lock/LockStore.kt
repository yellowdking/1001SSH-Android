package com.gravityssh.app.features.lock

import com.gravityssh.app.core.CoreBridgeClient
import com.gravityssh.app.core.CoreEvent
import com.gravityssh.app.core.CoreInitConfigProvider
import com.gravityssh.app.core.LocalPrefs
import com.gravityssh.app.core.VaultLockState
import com.gravityssh.app.core.call
import com.gravityssh.app.core.callUnit
import com.gravityssh.app.core.rpc
import com.gravityssh.app.core.security.LegacyMigrationOutcome
import com.gravityssh.app.core.security.LegacyVaultMigrator
import com.gravityssh.app.core.security.MasterKeyProvider
import com.gravityssh.app.shared.Toaster
import com.gravityssh.app.shared.runCatchingNonCancel
import com.gravityssh.app.shared.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LockUiState(
    val initialized: Boolean = false,
    /** UI-level lock: core locked, or a legacy password vault still awaiting its password. */
    val locked: Boolean = false,
    val hasPassword: Boolean = false,
    val biometricEnabled: Boolean = false,
    val startupError: String? = null,
    val pendingLegacyPassword: Boolean = false
)

class LockStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster,
    private val localPrefs: LocalPrefs,
    private val migrator: LegacyVaultMigrator,
    private val configProvider: CoreInitConfigProvider,
    private val masterKeyProvider: MasterKeyProvider? = null
) {
    private val _state = MutableStateFlow(LockUiState(biometricEnabled = localPrefs.settings.value.biometricLockEnabled))
    val state: StateFlow<LockUiState> = _state.asStateFlow()

    private var coreInitialized = false

    init {
        scope.launch {
            localPrefs.settings.collect { s ->
                _state.update { it.copy(biometricEnabled = s.biometricLockEnabled) }
            }
        }
        scope.launch {
            core.events.collect { ev ->
                if (ev is CoreEvent.VaultLocked && coreInitialized) {
                    _state.update { it.copy(locked = true) }
                }
            }
        }
    }

    /** Initialises the Go core, migrates legacy data and decides the initial lock state. */
    fun start() {
        scope.launch { bootstrap() }
    }

    suspend fun bootstrap() {
        val cfg = runCatchingNonCancel { configProvider.get() }.getOrElse { e ->
            failStartup(e.userMessage("初始化失败"))
            return
        }
        val lockState = core.init(cfg).getOrElse { e ->
            failStartup(e.userMessage("初始化失败"))
            return
        }
        coreInitialized = true
        applyCoreLockState(lockState, startupError = null)
        if (lockState.locked) {
            _state.update { it.copy(initialized = true, locked = true) }
            return
        }

        var pending = false
        when (val outcome = migrator.migrateAtBootstrap(core)) {
            is LegacyMigrationOutcome.PendingPassword -> pending = true
            is LegacyMigrationOutcome.Failed -> toaster.show(outcome.message)
            else -> Unit
        }

        var coreLocked = false
        val snapshot = _state.value
        if (!pending && localPrefs.settings.value.biometricLockEnabled && !snapshot.hasPassword) {
            coreLocked = core.callUnit("lockVault").isSuccess
        }
        _state.update {
            it.copy(
                initialized = true,
                locked = coreLocked || pending,
                pendingLegacyPassword = pending
            )
        }
    }

    private fun failStartup(message: String) {
        coreInitialized = false
        _state.update { it.copy(initialized = true, locked = true, startupError = message) }
    }

    private fun applyCoreLockState(ls: VaultLockState, startupError: String?) {
        _state.update {
            it.copy(
                locked = ls.locked,
                hasPassword = ls.hasPassword,
                startupError = startupError
            )
        }
    }

    private suspend fun refreshCoreLockState() {
        core.call<VaultLockState>("getVaultLockState").onSuccess { applyCoreLockState(it, startupError = null) }
    }

    fun unlockWithPassword(password: String, onResult: (Result<Unit>) -> Unit = {}) {
        scope.launch {
            if (_state.value.pendingLegacyPassword) {
                when (val outcome = migrator.migrateWithPassword(core, password)) {
                    is LegacyMigrationOutcome.Failed -> onResult(Result.failure(IllegalStateException(outcome.message)))
                    else -> {
                        refreshCoreLockState()
                        _state.update { it.copy(locked = false, pendingLegacyPassword = false) }
                        onResult(Result.success(Unit))
                    }
                }
                return@launch
            }
            val res = core.callUnit("unlockVault", rpc("password" to password))
            res.onSuccess {
                refreshCoreLockState()
                _state.update { it.copy(locked = false) }
                runPostUnlockMigration()
            }
            onResult(res)
        }
    }

    /** Called after the OS biometric / device-credential prompt succeeded. */
    fun unlockWithBiometricVerified(onResult: (Result<Unit>) -> Unit = {}) {
        scope.launch {
            if (_state.value.hasPassword) {
                onResult(Result.failure(IllegalStateException("请输入主密码")))
                return@launch
            }
            val res = core.callUnit("unlockVault", rpc("password" to ""))
            res.onSuccess {
                refreshCoreLockState()
                _state.update { it.copy(locked = false) }
                runPostUnlockMigration()
            }
            onResult(res)
        }
    }

    private suspend fun runPostUnlockMigration() {
        if (!migrator.hasLegacyVault()) return
        when (val outcome = migrator.migrateAtBootstrap(core)) {
            is LegacyMigrationOutcome.PendingPassword -> _state.update { it.copy(locked = true, pendingLegacyPassword = true) }
            is LegacyMigrationOutcome.Failed -> toaster.show(outcome.message)
            else -> Unit
        }
    }

    /** Locks immediately (UI first, so no plaintext frame is shown); no-op without password/biometric protection. */
    fun lockNow() {
        val s = _state.value
        if (!s.initialized || s.locked || (!s.hasPassword && !s.biometricEnabled)) return
        _state.update { it.copy(locked = true) }
        scope.launch { core.callUnit("lockVault") }
    }

    fun shouldAutoLock(backgroundedAtElapsedMs: Long, nowElapsedMs: Long): Boolean {
        val s = _state.value
        val minutes = localPrefs.settings.value.autoLockMinutes
        if (!s.initialized || s.locked || minutes <= 0) return false
        if (!s.hasPassword && !s.biometricEnabled) return false
        if (backgroundedAtElapsedMs <= 0L || nowElapsedMs < backgroundedAtElapsedMs) return false
        return nowElapsedMs - backgroundedAtElapsedMs >= minutes * 60_000L
    }

    /** Backup + recreate the vault (`resetVaultWithBackup`); also the escape hatch when init failed. */
    fun resetVault(onResult: (Result<Unit>) -> Unit = {}) {
        scope.launch {
            val res: Result<Unit> = if (!coreInitialized) {
                runCatchingNonCancel {
                    masterKeyProvider?.resetMasterKey()
                    masterKeyProvider?.resetBiometricAuthKey()
                    migrator.discardLegacy()
                    localPrefs.update { it.copy(biometricLockEnabled = false) }
                    configProvider.discardLocalVault()
                    bootstrap()
                    val err = _state.value.startupError
                    if (err != null) throw IllegalStateException(err)
                }
            } else {
                core.callUnit("resetVaultWithBackup").onSuccess {
                    migrator.discardLegacy()
                    localPrefs.update { it.copy(biometricLockEnabled = false) }
                    refreshCoreLockState()
                    _state.update { it.copy(locked = false, pendingLegacyPassword = false, startupError = null) }
                }
            }
            res.onSuccess { toaster.show("已备份旧文件并重置保险库") }
                .onFailure { toaster.show("重置保险库失败: ${it.message}") }
            onResult(res)
        }
    }

    fun setMasterPassword(current: String, next: String, onResult: (Result<Unit>) -> Unit = {}) {
        scope.launch {
            val res = core.callUnit("setVaultPassword", rpc("currentPassword" to current, "newPassword" to next))
            res.onSuccess {
                if (next.isNotEmpty()) localPrefs.update { it.copy(biometricLockEnabled = false) }
                refreshCoreLockState()
                _state.update { it.copy(locked = false) }
                toaster.show(if (next.isEmpty()) "已移除主密码" else "主密码已更新")
            }.onFailure { toaster.show(it.message ?: "操作失败") }
            onResult(res)
        }
    }

    fun setBiometricLockEnabled(enabled: Boolean, onResult: (Result<Unit>) -> Unit = {}) {
        if (enabled && _state.value.hasPassword) {
            onResult(Result.failure(IllegalStateException("已设置主密码，无法同时启用生物识别锁")))
            return
        }
        localPrefs.update { it.copy(biometricLockEnabled = enabled) }
        onResult(Result.success(Unit))
    }
}
