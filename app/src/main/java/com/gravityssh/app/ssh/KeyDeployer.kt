package com.gravityssh.app.ssh

import com.gravityssh.app.model.AuthType
import com.gravityssh.app.model.KeyDeployResult
import com.gravityssh.app.model.SSHKeyRecord
import com.gravityssh.app.model.ServerConfig
import com.gravityssh.app.vault.CryptoUtils
import com.gravityssh.app.vault.KnownHostsManager
import com.gravityssh.app.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.security.PublicKey

internal interface DeployRemoteSession : Closeable {
    val peerHostKey: PublicKey?
    suspend fun exec(cmd: String, timeoutSec: Long, stdinBytes: ByteArray? = null): ExecResult
}

internal interface DeployTransport {
    suspend fun openSession(
        server: ServerConfig,
        allServers: List<ServerConfig>,
        allKeys: List<SSHKeyRecord>,
        expectedTargetHostKey: PublicKey? = null
    ): DeployRemoteSession
}

private class SshConnectorDeployTransport(
    private val connector: SshConnector
) : DeployTransport {
    override suspend fun openSession(
        server: ServerConfig,
        allServers: List<ServerConfig>,
        allKeys: List<SSHKeyRecord>,
        expectedTargetHostKey: PublicKey?
    ): DeployRemoteSession {
        val conn = connector.connect(
            server = server,
            allServers = allServers,
            allKeys = allKeys,
            expectedTargetHostKey = expectedTargetHostKey
        )
        return object : DeployRemoteSession {
            override val peerHostKey: PublicKey?
                get() = conn.peerHostKey

            override suspend fun exec(cmd: String, timeoutSec: Long, stdinBytes: ByteArray?): ExecResult =
                SshExecHelper.execCommand(
                    client = conn.client,
                    cmd = cmd,
                    timeoutSec = timeoutSec,
                    stdinBytes = stdinBytes
                )

            override fun close() {
                conn.close()
            }
        }
    }
}

class KeyDeployer internal constructor(
    private val transport: DeployTransport,
    private val vaultRepository: VaultRepository,
    private val knownHostsManager: KnownHostsManager
) {
    constructor(
        connector: SshConnector,
        vaultRepository: VaultRepository,
        knownHostsManager: KnownHostsManager
    ) : this(
        transport = SshConnectorDeployTransport(connector),
        vaultRepository = vaultRepository,
        knownHostsManager = knownHostsManager
    )

    suspend fun deployToServers(
        key: SSHKeyRecord,
        targets: List<ServerConfig>,
        allServers: List<ServerConfig>,
        allKeys: List<SSHKeyRecord>,
        newPort: Int = 0,
        clearOldKeys: Boolean = false
    ): List<KeyDeployResult> = withContext(Dispatchers.IO) {
        if (targets.isEmpty()) return@withContext emptyList()
        if (newPort != 0 && newPort !in 1..65535) {
            return@withContext targets.map {
                KeyDeployResult(it.id, it.name, false, "端口无效 (1-65535)")
            }
        }
        val cleanPubKey = try {
            SshHardeningScripts.sanitizeAuthorizedPublicKey(key.publicKey)
        } catch (e: IllegalArgumentException) {
            val msg = e.message ?: "公钥格式无效"
            return@withContext targets.map {
                KeyDeployResult(it.id, it.name, false, msg)
            }
        }

        val effectiveKeys = if (allKeys.any { it.id == key.id }) allKeys else allKeys + key
        val semaphore = Semaphore(MAX_CONCURRENT_DEPLOYS)
        val hostMutexes = HashMap<String, Mutex>()
        fun mutexForHost(host: String): Mutex = synchronized(hostMutexes) {
            val normalizedHost = host.trim().lowercase().removeSurrounding("[", "]")
            hostMutexes.getOrPut(normalizedHost) { Mutex() }
        }

        coroutineScope {
            targets.map { server ->
                async {
                    mutexForHost(server.host).withLock {
                        semaphore.withPermit {
                            deployToSingleServer(
                                server = server,
                                key = key,
                                cleanPubKey = cleanPubKey,
                                allServers = allServers,
                                allKeys = effectiveKeys,
                                newPort = newPort,
                                clearOldKeys = clearOldKeys
                            )
                        }
                    }
                }
            }.awaitAll()
        }
    }

    private suspend fun deployToSingleServer(
        server: ServerConfig,
        key: SSHKeyRecord,
        cleanPubKey: String,
        allServers: List<ServerConfig>,
        allKeys: List<SSHKeyRecord>,
        newPort: Int,
        clearOldKeys: Boolean
    ): KeyDeployResult {
        val oldPort = server.port.takeIf { it in 1..65535 } ?: 22
        val effectiveNewPort = if (newPort in 1..65535) newPort else 0
        val finalPort = if (effectiveNewPort > 0) effectiveNewPort else oldPort
        val portChanged = effectiveNewPort > 0 && effectiveNewPort != oldPort
        val token = SshHardeningScripts.generateBackupToken()
        val targetUser = server.username.trim().ifBlank { "root" }
        val installCmd = SshHardeningScripts.buildInstallAuthorizedKeyCommand(cleanPubKey)

        return try {
            transport.openSession(server.copy(port = oldPort), allServers, allKeys).use { conn1 ->
                // Step A: Install authorized_keys atomically while keeping conn1 open (old keys intact)
                val stepA = conn1.exec(installCmd, timeoutSec = 15L)
                if (stepA.exitCode != 0) {
                    val err = stepA.stderr.trim().ifEmpty { stepA.stdout.trim() }
                    return KeyDeployResult(server.id, server.name, false, err.ifEmpty { "写入公钥失败 (${stepA.exitCode})" })
                }

                val peerHostKey = conn1.peerHostKey
                    ?: return KeyDeployResult(server.id, server.name, false, "未能获取目标主机指纹")

                // Step B: Mandatory pre-hardening key-auth probe against oldPort with pinned host key
                val probe1Cfg = server.copy(
                    port = oldPort,
                    authType = AuthType.KEY,
                    sshKeyId = key.id,
                    password = "",
                    timeoutSeconds = 15
                )
                try {
                    verifyKeyLoginProbe(probe1Cfg, allServers, allKeys, peerHostKey)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    return KeyDeployResult(server.id, server.name, false, "密钥验证失败，未修改服务配置")
                }

                // Step C & D: Privilege escalation + safe sshd hardening & optional port migration
                suspend fun execRootScript(script: String, timeoutSec: Long): ExecResult {
                    val hasPw = server.password.isNotEmpty()
                    val wrapped = SshHardeningScripts.buildRootWrapperCommand(
                        rootScript = script,
                        token = token,
                        newPort = effectiveNewPort,
                        targetUser = targetUser,
                        hasPassword = hasPw
                    )
                    val stdinBytes = if (hasPw) "${server.password}\n".toByteArray(Charsets.UTF_8) else null
                    return try {
                        conn1.exec(
                            cmd = wrapped,
                            timeoutSec = timeoutSec,
                            stdinBytes = stdinBytes
                        )
                    } finally {
                        CryptoUtils.zero(stdinBytes)
                    }
                }

                val applyRes = try {
                    execRootScript(SshHardeningScripts.APPLY_HARDENING_SCRIPT, timeoutSec = 45L)
                } catch (e: Throwable) {
                    withContext(NonCancellable) {
                        runCatching { execRootScript(SshHardeningScripts.ROLLBACK_HARDENING_SCRIPT, timeoutSec = 25L) }
                    }
                    throw e
                }
                if (applyRes.exitCode != 0) {
                    val msg = SshHardeningScripts.mapHardeningFailureMessage(applyRes, effectiveNewPort)
                    return KeyDeployResult(server.id, server.name, false, msg)
                }

                // Step D2 (only when clearOldKeys == true): atomically back up authorized_keys(+2) & prune to cleanPubKey
                if (clearOldKeys) {
                    val pruneCmd = SshHardeningScripts.buildPruneAuthorizedKeysCommand(cleanPubKey, token)
                    val pruneRes = try {
                        conn1.exec(pruneCmd, timeoutSec = 15L)
                    } catch (e: Throwable) {
                        val rbErr = withContext(NonCancellable) {
                            rollbackHardeningAndKeys(
                                restoreKeys = true,
                                execRestoreKeys = {
                                    conn1.exec(
                                        SshHardeningScripts.buildRestoreAuthorizedKeysCommand(token),
                                        timeoutSec = 15L
                                    )
                                },
                                execRollbackSshd = {
                                    execRootScript(SshHardeningScripts.ROLLBACK_HARDENING_SCRIPT, timeoutSec = 25L)
                                }
                            )
                        }
                        if (e is CancellationException) throw e
                        return KeyDeployResult(server.id, server.name, false, formatPruneKeysFailureMessage(rbErr))
                    }
                    if (pruneRes.exitCode != 0) {
                        val rbErr = withContext(NonCancellable) {
                            rollbackHardeningAndKeys(
                                restoreKeys = true,
                                execRestoreKeys = {
                                    conn1.exec(
                                        SshHardeningScripts.buildRestoreAuthorizedKeysCommand(token),
                                        timeoutSec = 15L
                                    )
                                },
                                execRollbackSshd = {
                                    execRootScript(SshHardeningScripts.ROLLBACK_HARDENING_SCRIPT, timeoutSec = 25L)
                                }
                            )
                        }
                        return KeyDeployResult(server.id, server.name, false, formatPruneKeysFailureMessage(rbErr))
                    }
                }

                // Step E: Mandatory post-hardening live probe on finalPort + automatic NonCancellable rollback
                val probe2Cfg = server.copy(
                    port = finalPort,
                    authType = AuthType.KEY,
                    sshKeyId = key.id,
                    password = "",
                    timeoutSeconds = 8
                )
                val probe2Err = try {
                    runPostHardeningProbeWithRetry(probe2Cfg, allServers, allKeys, peerHostKey)
                } catch (t: Throwable) {
                    t
                }
                if (probe2Err != null) {
                    val rollbackErr = withContext(NonCancellable) {
                        rollbackHardeningAndKeys(
                            restoreKeys = clearOldKeys,
                            execRestoreKeys = {
                                conn1.exec(
                                    SshHardeningScripts.buildRestoreAuthorizedKeysCommand(token),
                                    timeoutSec = 15L
                                )
                            },
                            execRollbackSshd = {
                                execRootScript(SshHardeningScripts.ROLLBACK_HARDENING_SCRIPT, timeoutSec = 25L)
                            }
                        )
                    }
                    if (probe2Err is CancellationException) {
                        throw probe2Err
                    }
                    val failMsg = formatPostProbeFailureMessage(portChanged, finalPort, rollbackErr)
                    return KeyDeployResult(server.id, server.name, false, failMsg)
                }

                // Cleanup backups best-effort over conn1 before closing
                runCatching { execRootScript(SshHardeningScripts.CLEANUP_HARDENING_SCRIPT, timeoutSec = 10L) }
                if (clearOldKeys) {
                    runCatching {
                        conn1.exec(
                            SshHardeningScripts.buildCleanupAuthorizedKeysBackupCommand(token),
                            timeoutSec = 10L
                        )
                    }
                }
            }

            // Step F: Sync known_hosts port & Vault ServerConfig (key-only + wipe password + new port)
            if (portChanged) {
                runCatching { knownHostsManager.migrateHostPort(server.host, oldPort, finalPort) }
            }
            vaultRepository.applyHardenedKeyDeploy(server.id, key.id, effectiveNewPort)
            val okMsg = formatDeploySuccessMessage(effectiveNewPort, finalPort, clearOldKeys)
            KeyDeployResult(server.id, server.name, true, okMsg)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            KeyDeployResult(server.id, server.name, false, e.message ?: "部署失败")
        }
    }

    private suspend fun verifyKeyLoginProbe(
        probeCfg: ServerConfig,
        allServers: List<ServerConfig>,
        allKeys: List<SSHKeyRecord>,
        expectedHostKey: PublicKey
    ) {
        transport.openSession(probeCfg, allServers, allKeys, expectedTargetHostKey = expectedHostKey).use { probeConn ->
            val res = probeConn.exec("true", timeoutSec = 5L)
            if (res.exitCode != 0) {
                throw IOException("会话校验返回退出码 ${res.exitCode}")
            }
        }
    }

    private suspend fun runPostHardeningProbeWithRetry(
        probeCfg: ServerConfig,
        allServers: List<ServerConfig>,
        allKeys: List<SSHKeyRecord>,
        expectedHostKey: PublicKey
    ): Throwable? {
        var lastErr: Throwable? = null
        for (attempt in 0 until MAX_POST_PROBE_ATTEMPTS) {
            val startedMs = System.currentTimeMillis()
            try {
                verifyKeyLoginProbe(probeCfg, allServers, allKeys, expectedHostKey)
                return null
            } catch (ce: CancellationException) {
                return ce
            } catch (e: Throwable) {
                lastErr = e
                val elapsedMs = System.currentTimeMillis() - startedMs
                if (attempt + 1 < MAX_POST_PROBE_ATTEMPTS && isFastTransientConnectError(e, elapsedMs)) {
                    delay(POST_PROBE_RETRY_DELAY_MS)
                } else {
                    break
                }
            }
        }
        return lastErr
    }

    companion object {
        private const val MAX_CONCURRENT_DEPLOYS = 4
        private const val MAX_POST_PROBE_ATTEMPTS = 3
        private const val POST_PROBE_RETRY_DELAY_MS = 350L

        internal suspend fun rollbackHardeningAndKeys(
            restoreKeys: Boolean,
            execRestoreKeys: suspend () -> ExecResult,
            execRollbackSshd: suspend () -> ExecResult
        ): String? {
            val errs = ArrayList<String>(2)
            if (restoreKeys) {
                try {
                    val rk = execRestoreKeys()
                    if (rk.exitCode != 0) {
                        errs.add(rk.stderr.trim().ifEmpty { rk.stdout.trim() }.ifEmpty { "恢复密钥退出码 ${rk.exitCode}" })
                    }
                } catch (t: Throwable) {
                    errs.add(t.message ?: t.javaClass.simpleName)
                }
            }
            try {
                val rb = execRollbackSshd()
                if (rb.exitCode != 0) {
                    errs.add(rb.stderr.trim().ifEmpty { rb.stdout.trim() }.ifEmpty { "退出码 ${rb.exitCode}" })
                }
            } catch (t: Throwable) {
                errs.add(t.message ?: t.javaClass.simpleName)
            }
            return if (errs.isEmpty()) null else errs.joinToString("; ")
        }

        internal fun formatDeploySuccessMessage(
            effectiveNewPort: Int,
            finalPort: Int,
            clearOldKeys: Boolean
        ): String = when {
            effectiveNewPort > 0 && clearOldKeys -> "已部署 · 端口 $finalPort · 已清除旧密钥"
            effectiveNewPort > 0 -> "已部署 · 端口 $finalPort"
            clearOldKeys -> "已部署 · 已清除旧密钥"
            else -> "已部署"
        }

        internal fun formatPruneKeysFailureMessage(rollbackErr: String?): String =
            if (rollbackErr == null) "清理原有密钥失败，已回滚" else "清理原有密钥失败，回滚异常: $rollbackErr"

        internal fun isFastTransientConnectError(err: Throwable, elapsedMs: Long): Boolean {
            if (elapsedMs >= 3_500L) return false
            var cur: Throwable? = err
            while (cur != null) {
                if (cur is SocketTimeoutException) return false
                if (cur is ConnectException) return true
                val msg = cur.message.orEmpty().lowercase()
                if ("connection refused" in msg || "connection reset" in msg || "eof" in msg) {
                    return true
                }
                cur = cur.cause
            }
            return false
        }

        internal fun formatPostProbeFailureMessage(
            portChanged: Boolean,
            finalPort: Int,
            rollbackErr: String?
        ): String = if (portChanged) {
            if (rollbackErr == null) {
                "端口 $finalPort 未连通，已回滚（请先放行防火墙/安全组）"
            } else {
                "端口 $finalPort 未连通，回滚异常: $rollbackErr"
            }
        } else {
            if (rollbackErr == null) {
                "密钥复核失败，已回滚"
            } else {
                "密钥复核失败，回滚异常: $rollbackErr"
            }
        }
    }
}
