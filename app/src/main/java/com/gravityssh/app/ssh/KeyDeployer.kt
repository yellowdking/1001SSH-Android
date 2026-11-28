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
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.security.PublicKey

class KeyDeployer(
    private val connector: SshConnector,
    private val vaultRepository: VaultRepository,
    private val knownHostsManager: KnownHostsManager
) {
    suspend fun deployToServers(
        key: SSHKeyRecord,
        targets: List<ServerConfig>,
        allServers: List<ServerConfig>,
        allKeys: List<SSHKeyRecord>,
        newPort: Int = 0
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
                                newPort = newPort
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
        newPort: Int
    ): KeyDeployResult {
        val oldPort = server.port.takeIf { it in 1..65535 } ?: 22
        val effectiveNewPort = if (newPort in 1..65535) newPort else 0
        val finalPort = if (effectiveNewPort > 0) effectiveNewPort else oldPort
        val portChanged = effectiveNewPort > 0 && effectiveNewPort != oldPort
        val token = SshHardeningScripts.generateBackupToken()
        val targetUser = server.username.trim().ifBlank { "root" }
        val installCmd = SshHardeningScripts.buildInstallAuthorizedKeyCommand(cleanPubKey)

        return try {
            connector.connect(server.copy(port = oldPort), allServers, allKeys).use { conn1 ->
                // Step A: Install authorized_keys atomically while keeping conn1 open
                val stepA = SshExecHelper.execCommand(conn1.client, installCmd, timeoutSec = 15L)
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
                        SshExecHelper.execCommand(
                            client = conn1.client,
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

                // Step E: Mandatory post-hardening live probe on finalPort + automatic NonCancellable rollback
                val probe2Cfg = server.copy(
                    port = finalPort,
                    authType = AuthType.KEY,
                    sshKeyId = key.id,
                    password = "",
                    timeoutSeconds = 8
                )
                val probe2Err = runPostHardeningProbeWithRetry(probe2Cfg, allServers, allKeys, peerHostKey)
                if (probe2Err != null) {
                    val rollbackErr = withContext(NonCancellable) {
                        try {
                            val rb = execRootScript(SshHardeningScripts.ROLLBACK_HARDENING_SCRIPT, timeoutSec = 25L)
                            if (rb.exitCode == 0) {
                                null
                            } else {
                                rb.stderr.trim().ifEmpty { rb.stdout.trim() }.ifEmpty { "退出码 ${rb.exitCode}" }
                            }
                        } catch (t: Throwable) {
                            t.message ?: t.javaClass.simpleName
                        }
                    }
                    if (probe2Err is CancellationException) {
                        throw probe2Err
                    }
                    val failMsg = formatPostProbeFailureMessage(portChanged, finalPort, rollbackErr)
                    return KeyDeployResult(server.id, server.name, false, failMsg)
                }

                // Cleanup backup directory best-effort over conn1 before closing
                runCatching { execRootScript(SshHardeningScripts.CLEANUP_HARDENING_SCRIPT, timeoutSec = 10L) }
            }

            // Step F: Sync known_hosts port & Vault ServerConfig (key-only + wipe password + new port)
            if (portChanged) {
                runCatching { knownHostsManager.migrateHostPort(server.host, oldPort, finalPort) }
            }
            vaultRepository.applyHardenedKeyDeploy(server.id, key.id, effectiveNewPort)
            val okMsg = if (effectiveNewPort > 0) "已部署 · 端口 $finalPort" else "已部署"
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
        connector.connect(probeCfg, allServers, allKeys, expectedTargetHostKey = expectedHostKey).use { probeConn ->
            val res = SshExecHelper.execCommand(probeConn.client, "true", timeoutSec = 5L)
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
