package com.ssh1001.app.features.keys

import com.ssh1001.app.core.CoreBridgeClient
import com.ssh1001.app.core.KeyDeployResult
import com.ssh1001.app.core.SSHKeyMeta
import com.ssh1001.app.core.VaultAware
import com.ssh1001.app.core.call
import com.ssh1001.app.core.callUnit
import com.ssh1001.app.core.rpc
import com.ssh1001.app.shared.Toaster
import com.ssh1001.app.shared.runCatchingNonCancel
import com.ssh1001.app.shared.userMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

data class KeysUiState(
    val keys: List<SSHKeyMeta> = emptyList(),
    val loading: Boolean = false,
    val deploying: Boolean = false
)

class KeysStore(
    private val core: CoreBridgeClient,
    private val scope: CoroutineScope,
    private val toaster: Toaster
) : VaultAware {

    private val _state = MutableStateFlow(KeysUiState())
    val state: StateFlow<KeysUiState> = _state.asStateFlow()

    /** Bumped on lock and each load so stale listSSHKeys responses cannot overwrite newer state. */
    private val epoch = AtomicInteger(0)
    private val loadSeq = AtomicInteger(0)

    var onMutated: (() -> Unit)? = null

    override fun onVaultUnlocked() {
        refresh()
    }

    override fun onVaultLocked() {
        epoch.incrementAndGet()
        loadSeq.incrementAndGet()
        _state.value = KeysUiState()
    }

    fun refresh() {
        scope.launch { reload(silent = false) }
    }

    private suspend fun reload(silent: Boolean) {
        val ticket = epoch.get()
        val seq = loadSeq.incrementAndGet()
        _state.update { it.copy(loading = true) }
        val res = runCatchingNonCancel { core.call<List<SSHKeyMeta>>("listSSHKeys").getOrThrow() }
        if (ticket != epoch.get() || seq != loadSeq.get()) return
        res.onSuccess { list -> _state.update { it.copy(keys = list, loading = false) } }
            .onFailure { err ->
                _state.update { it.copy(loading = false) }
                if (!silent) toaster.show("加载密钥失败: ${err.userMessage()}")
            }
    }

    fun generate(
        name: String,
        algorithm: String,
        passphrase: String,
        comment: String,
        onResult: (Boolean) -> Unit = {}
    ) {
        scope.launch {
            val payload = rpc(
                "name" to sanitizeSshKeyName(name),
                "algorithm" to algorithm,
                "passphrase" to passphrase,
                "comment" to comment
            )
            val res = runCatchingNonCancel { core.call<SSHKeyMeta>("generateSSHKey", payload).getOrThrow() }
            res.onSuccess { meta ->
                upsert(meta)
                toaster.show("已生成密钥 ${meta.name}")
            }.onFailure { toaster.show("生成密钥失败: ${it.userMessage()}") }
            onResult(res.isSuccess)
        }
    }

    fun import(
        name: String,
        pem: String,
        passphrase: String,
        comment: String,
        onResult: (Boolean) -> Unit = {}
    ) {
        scope.launch {
            val payload = rpc(
                "name" to sanitizeSshKeyName(name),
                "pemContent" to pem,
                "passphrase" to passphrase,
                "comment" to comment
            )
            val res = runCatchingNonCancel { core.call<SSHKeyMeta>("importSSHKey", payload).getOrThrow() }
            res.onSuccess { meta ->
                upsert(meta)
                toaster.show("已导入密钥 ${meta.name}")
            }.onFailure { toaster.show("导入失败: ${it.userMessage()}") }
            onResult(res.isSuccess)
        }
    }

    fun rename(id: String, newName: String, onResult: (Boolean) -> Unit = {}) {
        scope.launch {
            val payload = rpc("id" to id, "name" to newName)
            val res = runCatchingNonCancel { core.call<SSHKeyMeta>("renameSSHKey", payload).getOrThrow() }
            res.onSuccess { meta ->
                upsert(meta)
                toaster.show("已重命名")
            }.onFailure { toaster.show(it.userMessage("重命名失败")) }
            onResult(res.isSuccess)
        }
    }

    fun delete(id: String) {
        scope.launch {
            val res = runCatchingNonCancel { core.callUnit("deleteSSHKey", rpc("id" to id)).getOrThrow() }
            res.onSuccess {
                _state.update { s -> s.copy(keys = s.keys.filterNot { it.id == id }) }
                toaster.show("已删除密钥")
                onMutated?.invoke()
            }.onFailure { toaster.show("删除失败: ${it.userMessage()}") }
        }
    }

    suspend fun deploy(
        keyId: String,
        serverIds: List<String>,
        newPort: Int = 0,
        clearOldKeys: Boolean = false
    ): Result<List<KeyDeployResult>> {
        _state.update { it.copy(deploying = true) }
        try {
            val payload = rpc(
                "keyId" to keyId,
                "serverIds" to serverIds,
                "newPort" to newPort,
                "clearOldKeys" to clearOldKeys
            )
            val res = runCatchingNonCancel {
                core.call<List<KeyDeployResult>>("deploySSHKey", payload).getOrThrow()
            }
            if (res.isSuccess) {
                reload(silent = true)
                onMutated?.invoke()
            }
            return res
        } finally {
            _state.update { it.copy(deploying = false) }
        }
    }

    suspend fun unlockToPassword(
        keyId: String,
        serverIds: List<String>,
        password: String
    ): Result<List<KeyDeployResult>> {
        _state.update { it.copy(deploying = true) }
        try {
            val payload = rpc(
                "keyId" to keyId,
                "serverIds" to serverIds,
                "password" to password
            )
            val res = runCatchingNonCancel {
                core.call<List<KeyDeployResult>>("unlockSSHKeyToPassword", payload).getOrThrow()
            }
            if (res.isSuccess) {
                reload(silent = true)
                onMutated?.invoke()
            }
            return res
        } finally {
            _state.update { it.copy(deploying = false) }
        }
    }

    fun showToast(message: String) {
        toaster.show(message)
    }

    private fun upsert(meta: SSHKeyMeta) {
        _state.update { s ->
            val exists = s.keys.any { it.id == meta.id }
            val next = if (exists) s.keys.map { if (it.id == meta.id) meta else it } else s.keys + meta
            s.copy(keys = next)
        }
    }
}
