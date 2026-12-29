package com.ssh1001.app.features.lock

import com.ssh1001.app.core.CoreBridgeClient
import com.ssh1001.app.core.CoreEvent
import com.ssh1001.app.core.CoreInitConfigProvider
import com.ssh1001.app.core.LocalPrefs
import com.ssh1001.app.core.VaultLockState
import com.ssh1001.app.core.call
import com.ssh1001.app.core.callUnit
import com.ssh1001.app.core.rpc
import com.ssh1001.app.core.security.LegacyMigrationOutcome
import com.ssh1001.app.core.security.LegacyVaultMigrator
import com.ssh1001.app.core.security.MasterKeyProvider
import com.ssh1001.app.shared.Toaster
import com.ssh1001.app.shared.runCatchingNonCancel
import com.ssh1001.app.shared.userMessage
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
    private val _state = MutableStateFlow(LockUiState())
    val state: StateFlow<LockUiState> = _state.asStateFlow()

    @Volatile
    var lastActivityElapsedMs: Long = 0L
        private set

    private var coreInitialized = false

    init {
        scope.launch {
            core.events.collect { ev ->
                if (ev is CoreEvent.VaultLocked && coreInitialized) {
                    _state.update { it.copy(locked = true) }
                }
            }
        }
    }

    fun touchActivity(elapsedMs: Long) {
        if (elapsedMs > 0L) {
            lastActivityElapsedMs = elapsedMs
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

        _state.update {
            it.copy(
                initialized = true,
                locked = pending,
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

    private suspend fun runPostUnlockMigration() {
        if (!migrator.hasLegacyVault()) return
        when (val outcome = migrator.migrateAtBootstrap(core)) {
            is LegacyMigrationOutcome.PendingPassword -> _state.update { it.copy(locked = true, pendingLegacyPassword = true) }
            is LegacyMigrationOutcome.Failed -> toaster.show(outcome.message)
            else -> Unit
        }
    }

    /** Locks immediately (UI first, so no plaintext frame is shown); no-op without password protection. */
    fun lockNow() {
        val s = _state.value
        if (!s.initialized || s.locked || !s.hasPassword) return
        _state.update { it.copy(locked = true) }
        scope.launch {
            val res = core.callUnit("lockVault")
            if (res.isFailure) {
                _state.update { it.copy(locked = true) }
                toaster.show("核心锁定失败，请重试")
            }
        }
    }

    fun shouldAutoLock(sinceElapsedMs: Long, nowElapsedMs: Long): Boolean {
        val s = _state.value
        val minutes = localPrefs.settings.value.autoLockMinutes
        if (!s.initialized || s.locked || !s.hasPassword || minutes <= 0) return false
        if (sinceElapsedMs <= 0L || nowElapsedMs < sinceElapsedMs) return false
        return nowElapsedMs - sinceElapsedMs >= minutes * 60_000L
    }

    /** Backup + recreate the vault (`resetVaultWithBackup`); also the escape hatch when init failed. */
    fun resetVault(onResult: (Result<Unit>) -> Unit = {}) {
        scope.launch {
            val res: Result<Unit> = if (!coreInitialized) {
                runCatchingNonCancel {
                    configProvider.discardLocalVault()
                    masterKeyProvider?.resetMasterKey()
                    migrator.discardLegacy()
                    bootstrap()
                    val err = _state.value.startupError
                    if (err != null) throw IllegalStateException(err)
                }
            } else {
                core.callUnit("resetVaultWithBackup").onSuccess {
                    migrator.discardLegacy()
                    refreshCoreLockState()
                    _state.update { it.copy(locked = false, pendingLegacyPassword = false, startupError = null) }
                }
            }
            res.onSuccess { toaster.show("已备份旧文件并重置") }
                .onFailure { toaster.show("重置失败: ${it.message}") }
            onResult(res)
        }
    }

    fun setMasterPassword(current: String, next: String, onResult: (Result<Unit>) -> Unit = {}) {
        scope.launch {
            val res = core.callUnit("setVaultPassword", rpc("currentPassword" to current, "newPassword" to next))
            res.onSuccess {
                refreshCoreLockState()
                _state.update { it.copy(locked = false) }
                toaster.show(if (next.isEmpty()) "已关闭锁定" else "已更新锁定密码")
            }.onFailure { toaster.show(it.message ?: "操作失败") }
            onResult(res)
        }
    }
}
