package com.gravityssh.app.ssh

import com.gravityssh.app.InMemoryMasterKeyProvider
import com.gravityssh.app.model.AuthType
import com.gravityssh.app.model.SSHKeyRecord
import com.gravityssh.app.model.ServerConfig
import com.gravityssh.app.vault.KnownHostsManager
import com.gravityssh.app.vault.VaultCrypto
import com.gravityssh.app.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.security.KeyPairGenerator
import java.security.PublicKey
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

class SshBatch2HardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun keyDeploySanitizesPublicKeyAndBuildsHardeningScripts() {
        val edKey = SshKeyGenerator.generateEd25519("TestEd", "ops@prod")
        val cleanEd = SshHardeningScripts.sanitizeAuthorizedPublicKey("  ${edKey.publicKey}  \n")
        assertTrue(cleanEd.startsWith("ssh-ed25519 "))
        assertEquals(2, cleanEd.split(' ').size)

        // Reject empty, NUL, internal newlines, authorized_keys options, and mismatched wire header
        assertTrue(runCatching { SshHardeningScripts.sanitizeAuthorizedPublicKey("   ") }.isFailure)
        assertTrue(runCatching { SshHardeningScripts.sanitizeAuthorizedPublicKey("${edKey.publicKey}\u0000") }.isFailure)
        assertTrue(runCatching { SshHardeningScripts.sanitizeAuthorizedPublicKey("${edKey.publicKey}\nssh-ed25519 AAAA") }.isFailure)
        assertTrue(
            runCatching {
                SshHardeningScripts.sanitizeAuthorizedPublicKey("command=\"id\",no-pty ${edKey.publicKey}")
            }.isFailure
        )
        val edBlobB64 = cleanEd.substringAfter(' ')
        assertTrue(
            runCatching {
                SshHardeningScripts.sanitizeAuthorizedPublicKey("ssh-rsa $edBlobB64")
            }.isFailure
        )

        val installCmd = SshHardeningScripts.buildInstallAuthorizedKeyCommand(cleanEd)
        assertTrue(installCmd.contains("umask 077"))
        assertTrue(installCmd.contains("chmod go-w --"))
        assertTrue(installCmd.contains("flock -n 9"))
        assertTrue(installCmd.contains("grep -qxF --"))
        assertTrue(installCmd.contains("tail -c 1"))
        assertTrue(installCmd.contains("chmod 600 --"))
        assertTrue(installCmd.contains("mv -f --"))
        assertTrue(installCmd.contains("restorecon -Rv --"))

        val token = SshHardeningScripts.generateBackupToken()
        assertEquals(16, token.length)
        assertTrue(token.all { it in '0'..'9' || it in 'a'..'f' })

        val wrapped = SshHardeningScripts.buildRootWrapperCommand(
            rootScript = SshHardeningScripts.APPLY_HARDENING_SCRIPT,
            token = token,
            newPort = 22222,
            targetUser = "ubuntu",
            hasPassword = true
        )
        assertTrue(wrapped.contains("sudo -n true </dev/null"))
        assertTrue(wrapped.contains("sudo -S -p \"\" -- sh -c"))
        assertTrue(SshHardeningScripts.APPLY_HARDENING_SCRIPT.startsWith("exec </dev/null"))
        assertTrue(SshHardeningScripts.APPLY_HARDENING_SCRIPT.contains("# BEGIN GravitySSH Hardening"))
        assertTrue(SshHardeningScripts.APPLY_HARDENING_SCRIPT.contains("PasswordAuthentication no"))
        assertTrue(SshHardeningScripts.APPLY_HARDENING_SCRIPT.contains("PubkeyAuthentication yes"))
        assertTrue(SshHardeningScripts.APPLY_HARDENING_SCRIPT.contains("zz-gravityssh-port.conf"))
        assertTrue(SshHardeningScripts.ROLLBACK_HARDENING_SCRIPT.startsWith("exec </dev/null"))

        assertEquals("需要 root 或 sudo 权限", SshHardeningScripts.mapHardeningFailureMessage(ExecResult(31, "", ""), 22222))
        assertEquals("需要 sudo 密码", SshHardeningScripts.mapHardeningFailureMessage(ExecResult(32, "", ""), 22222))
        assertEquals("端口 22222 已被占用", SshHardeningScripts.mapHardeningFailureMessage(ExecResult(43, "", ""), 22222))
        assertEquals("配置校验失败，已回滚", SshHardeningScripts.mapHardeningFailureMessage(ExecResult(45, "", ""), 22222))
        assertEquals("sudo 验证失败", SshHardeningScripts.mapHardeningFailureMessage(ExecResult(1, "", "Sorry, try again."), 0))

        assertTrue(KeyDeployer.isFastTransientConnectError(ConnectException("Connection refused"), 120L))
        assertFalse(KeyDeployer.isFastTransientConnectError(SocketTimeoutException("connect timed out"), 8_000L))
        assertEquals(
            "端口 22222 未连通，已回滚（请先放行防火墙/安全组）",
            KeyDeployer.formatPostProbeFailureMessage(portChanged = true, finalPort = 22222, rollbackErr = null)
        )
        assertEquals(
            "密钥复核失败，已回滚",
            KeyDeployer.formatPostProbeFailureMessage(portChanged = false, finalPort = 22, rollbackErr = null)
        )
    }

    @Test
    fun hostKeyPinningSftpChrootGuardExtractFlagsAndAutoExecPaste() {
        val rsa1 = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val rsa2 = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertTrue(SshConnector.matchesExpectedHostKey(rsa1.public, rsa1.public))
        assertFalse(SshConnector.matchesExpectedHostKey(rsa1.public, rsa2.public))
        assertEquals(
            listOf("rsa-sha2-512", "rsa-sha2-256", "ssh-rsa"),
            SshConnector.expectedHostKeyAlgorithms(rsa1.public)
        )

        // SFTP extract uses -- option terminators
        val zipExtract = SftpArchiveOps.buildExtractCommand("/tmp/-odd.zip", "/tmp/-dest")
        assertEquals("mkdir -p -- '/tmp/-dest' && unzip -oq -- '/tmp/-odd.zip' -d '/tmp/-dest'", zipExtract)

        // SFTP vs SSH root verification catches chroot escape
        assertTrue(
            SshSessionManager.verifySshMatchesSftpProbeOutput(
                sftpHome = "/home/ops",
                sftpRootStat = "0:0:1700000000",
                sftpHomeUidGid = "1000:1000",
                rawStdout = "/home/ops\n0:0:1700000000\n1000:1000:1700000500\n"
            )
        )
        assertFalse(
            SshSessionManager.verifySshMatchesSftpProbeOutput(
                sftpHome = "/",
                sftpRootStat = "0:0:1700009999",
                sftpHomeUidGid = "1000:1000",
                rawStdout = "/home/ops\n0:0:1700000000\n1000:1000:1700000500\n"
            )
        )
        assertFalse(
            SshSessionManager.verifySshMatchesSftpProbeOutput(
                sftpHome = "/home/ops",
                sftpRootStat = "0:0:1700009999",
                sftpHomeUidGid = "1000:1000",
                rawStdout = "/home/ops\n0:0:1700000000\n1000:1000:1700000500\n"
            )
        )

        // Auto-exec script formatting preserves blank lines, converts LF -> CR before bracketed paste wrap, and never leaks 0x0A
        val heredoc = "cat <<'EOF' > /tmp/a.txt\nline1\n\nline3\nEOF\n"
        val bpExec = ManagedSession.formatAutoExecImmediatePayload(heredoc, bracketedPasteEnabled = true)
        assertEquals("\u001B[200~cat <<'EOF' > /tmp/a.txt\rline1\r\rline3\rEOF\u001B[201~\r", bpExec)
        assertFalse(bpExec!!.contains('\n'))

        val subshell = "(\n  echo 1\n\n  echo 2\n)"
        assertEquals("$subshell\r", ManagedSession.formatAutoExecImmediatePayload(subshell, bracketedPasteEnabled = false))
        assertNull(ManagedSession.formatAutoExecImmediatePayload("echo 1\necho 2", bracketedPasteEnabled = false))
        assertEquals("uptime\r", ManagedSession.formatAutoExecImmediatePayload("uptime\n", bracketedPasteEnabled = false))
    }

    @Test
    fun sftpTransferHelpersBuildHiddenTempPathAndHandleStatFailureTotal() {
        assertEquals(
            "/etc/nginx/.gssh-tmp-abc123",
            SftpTransferOps.buildAtomicTempPath("/etc/nginx/nginx.conf", "abc123")
        )
        assertEquals(
            "/.gssh-tmp-xyz",
            SftpTransferOps.buildAtomicTempPath("/rootfile.txt", "xyz")
        )
        assertEquals(4096L, SftpTransferOps.resolveEffectiveTotal(-1L, 4096L))
        assertEquals(128L, SftpTransferOps.resolveEffectiveTotal(0L, 128L))
        assertEquals(2048L, SftpTransferOps.resolveEffectiveTotal(2048L, 1024L))
        assertEquals(3000L, SftpTransferOps.resolveEffectiveTotal(2048L, 3000L))
    }

    @Test
    fun sftpArchiveCompressValidatesCommonParentAndMatchesTarFlags() {
        val zipCmd = SftpArchiveOps.buildCompressCommand(listOf("/opt/a.txt", "/opt/b.txt"), "/opt/out.zip")
        assertTrue(zipCmd.contains("cd '/opt' && zip -rq '/opt/out.zip' -- 'a.txt' 'b.txt'"))

        val gzCmd = SftpArchiveOps.buildCompressCommand(listOf("/opt/a.txt"), "/opt/out.tar.gz")
        assertTrue(gzCmd.contains("tar -czf '/opt/out.tar.gz'"))

        val tgzCmd = SftpArchiveOps.buildCompressCommand(listOf("/opt/a.txt"), "/opt/out.tgz")
        assertTrue(tgzCmd.contains("tar -czf '/opt/out.tgz'"))

        val bz2Cmd = SftpArchiveOps.buildCompressCommand(listOf("/opt/a.txt"), "/opt/out.tar.bz2")
        assertTrue(bz2Cmd.contains("tar -cjf '/opt/out.tar.bz2'"))

        val xzCmd = SftpArchiveOps.buildCompressCommand(listOf("/opt/a.txt"), "/opt/out.tar.xz")
        assertTrue(xzCmd.contains("tar -cJf '/opt/out.tar.xz'"))

        val tarCmd = SftpArchiveOps.buildCompressCommand(listOf("/opt/a.txt"), "/opt/out.tar")
        assertTrue(tarCmd.contains("tar -cf '/opt/out.tar'"))
        assertFalse(tarCmd.contains("-czf"))

        // Different parent directories must fail
        assertTrue(
            runCatching {
                SftpArchiveOps.buildCompressCommand(listOf("/opt/a.txt", "/var/b.txt"), "/opt/out.tar.gz")
            }.exceptionOrNull() is IllegalArgumentException
        )

        // Root directory cannot be archived
        assertTrue(
            runCatching {
                SftpArchiveOps.buildCompressCommand(listOf("/"), "/opt/out.tar.gz")
            }.exceptionOrNull() is IllegalArgumentException
        )

        // Unsupported archive suffix rejected
        assertTrue(
            runCatching {
                SftpArchiveOps.buildCompressCommand(listOf("/opt/a.txt"), "/opt/out.rar")
            }.exceptionOrNull() is IllegalArgumentException
        )
    }

    @Test
    fun shellPathTrackerHandlesChainedCommandsFlagsAndRejectsExpansions() {
        assertEquals("/opt", ShellPathTracker.resolveNextDir("cd /opt && ls -la", "/root", "/root"))
        assertEquals("/opt/sub", ShellPathTracker.resolveNextDir("cd /opt; cd -P sub || echo fail", "/root", "/root"))
        assertEquals("/var/log", ShellPathTracker.resolveNextDir("cd -L -- /var/log", "/root", "/root"))
        assertEquals("/opt/-weird", ShellPathTracker.resolveNextDir("cd -- -weird", "/opt", "/root"))
        assertEquals("/opt/my dir", ShellPathTracker.resolveNextDir("cd \"/opt/my dir\" && pwd", "/root", "/root"))
        assertEquals("/home/alice", ShellPathTracker.resolveNextDir("cd", "/opt", "/home/alice"))
        assertEquals("/home/alice/app", ShellPathTracker.resolveNextDir("cd ~/app", "/opt", "/home/alice"))

        // Reject shell variable/command/glob expansions, OLDPWD, other users, and piped cd
        assertNull(ShellPathTracker.resolveNextDir("cd \$HOME/app", "/opt", "/root"))
        assertNull(ShellPathTracker.resolveNextDir("cd `pwd`", "/opt", "/root"))
        assertNull(ShellPathTracker.resolveNextDir("cd /tmp/app*", "/opt", "/root"))
        assertNull(ShellPathTracker.resolveNextDir("cd /opt && cd -", "/root", "/root"))
        assertNull(ShellPathTracker.resolveNextDir("cd ~other/app", "/root", "/root"))
        assertNull(ShellPathTracker.resolveNextDir("cd /opt | cat", "/root", "/root"))
    }

    @Test
    fun socks5ConnectRequestEncodesIpv4Ipv6AndDomainProperly() {
        // IPv4 -> ATYP = 0x01
        val v4 = ProxyHandshakes.buildSocks5ConnectRequest("198.51.100.10", 22)
        assertEquals(10, v4.size)
        assertArrayEquals(
            byteArrayOf(0x05, 0x01, 0x00, 0x01, 198.toByte(), 51, 100, 10, 0x00, 22),
            v4
        )

        // Bracketed IPv6 -> ATYP = 0x04
        val v6 = ProxyHandshakes.buildSocks5ConnectRequest("[2001:db8::1]", 2222)
        assertEquals(22, v6.size)
        assertEquals(0x04.toByte(), v6[3])
        assertEquals(0x20.toByte(), v6[4])
        assertEquals(0x01.toByte(), v6[5])
        assertEquals(0x0d.toByte(), v6[6])
        assertEquals(0xb8.toByte(), v6[7])
        assertEquals(0x01.toByte(), v6[19])
        assertEquals(((2222 ushr 8) and 0xFF).toByte(), v6[20])
        assertEquals((2222 and 0xFF).toByte(), v6[21])

        // Loopback ::1 and IPv4-mapped ::ffff:198.51.100.10
        val lo = ProxyHandshakes.buildSocks5ConnectRequest("::1", 22)
        assertEquals(22, lo.size)
        assertEquals(0x04.toByte(), lo[3])
        assertEquals(0x01.toByte(), lo[19])

        val mapped = ProxyHandshakes.buildSocks5ConnectRequest("::ffff:198.51.100.10", 443)
        assertEquals(22, mapped.size)
        assertEquals(0x04.toByte(), mapped[3])
        assertEquals(0xFF.toByte(), mapped[14])
        assertEquals(0xFF.toByte(), mapped[15])
        assertEquals(198.toByte(), mapped[16])
        assertEquals(51.toByte(), mapped[17])
        assertEquals(100.toByte(), mapped[18])
        assertEquals(10.toByte(), mapped[19])

        // Domain -> ATYP = 0x03
        val dom = ProxyHandshakes.buildSocks5ConnectRequest("ssh.example.com", 22)
        assertEquals(0x03.toByte(), dom[3])
        assertEquals(15.toByte(), dom[4])

        // Malformed IPv6 must not parse as IPv6
        assertNull(ProxyHandshakes.parseIpv6Bytes("1:::2"))
        assertNull(ProxyHandshakes.parseIpv6Bytes("2001:db8:1"))
    }

    @Test
    fun hostMetricsParserUsesExactUnsupportedCheck() {
        val unsupported = HostMetricsParser.parseDetailed("s1", "UNSUPPORTED\n", 10L, null, null, 0L, 1000L)
        assertFalse(unsupported.metrics.supported)

        val validWithWord = """
            ---CPU---
            cpu  100 0 100 800 0 0 0 0
            ---MEM---
            MemTotal: 2048000
            MemAvailable: 1024000
            ---DISK---
            55% /mnt/UNSUPPORTED_VOL
            ---GPU---
            20, NVIDIA UNSUPPORTED
        """.trimIndent()
        val parsed = HostMetricsParser.parseDetailed("s1", validWithWord, 12L, null, null, 0L, 2000L)
        assertTrue(parsed.metrics.supported)
        assertEquals("/mnt/UNSUPPORTED_VOL", parsed.metrics.diskMount)
        assertEquals("NVIDIA UNSUPPORTED", parsed.metrics.gpuName)
    }

    @Test
    fun sshExecHelperRunBoundedTimesOutWithIoExceptionAndCancelsCleanly(): Unit = runBlocking {
        // 1. Timeout throws IOException (not CancellationException) and runs cleanup callback
        val timeoutCleaned = AtomicBoolean(false)
        val timeoutErr = runCatching {
            SshExecHelper.runBoundedMs(
                timeoutMs = 80L,
                timeoutMessage = "远端命令执行超时 (1s)",
                onCancelOrTimeout = { timeoutCleaned.set(true) }
            ) {
                awaitCancellation()
            }
        }.exceptionOrNull()
        assertTrue("Expected IOException on timeout, got $timeoutErr", timeoutErr is IOException)
        assertFalse(timeoutErr is CancellationException)
        assertTrue(timeoutCleaned.get())

        // 2. External cancellation propagates CancellationException and runs cleanup callback
        val entered = CompletableDeferred<Unit>()
        val cancelCleaned = AtomicBoolean(false)
        val caughtCancel = AtomicBoolean(false)
        val job = launch(Dispatchers.Default) {
            try {
                SshExecHelper.runBoundedMs(
                    timeoutMs = 5_000L,
                    timeoutMessage = "timeout",
                    onCancelOrTimeout = { cancelCleaned.set(true) }
                ) {
                    entered.complete(Unit)
                    awaitCancellation()
                }
            } catch (_: CancellationException) {
                caughtCancel.set(true)
            }
        }
        entered.await()
        job.cancel()
        job.join()
        assertTrue(cancelCleaned.get())
        assertTrue(caughtCancel.get())
    }

    @Test
    fun cleanKeyGenerationDefaultsAndClearOldKeysPruneRestoreScripts() {
        val defaultEd = SshKeyGenerator.generateEd25519("")
        assertEquals("ed25519", defaultEd.name)
        assertEquals("", defaultEd.comment)
        assertFalse(defaultEd.publicKey.contains("gravityssh-android"))
        assertEquals(2, defaultEd.publicKey.split(' ').size)

        val imported = SshKeyGenerator.importKey("", defaultEd.privateKeyPem)
        assertEquals("ed25519", imported.name)
        assertEquals(defaultEd.fingerprint, imported.fingerprint)

        val cleanEd = SshHardeningScripts.sanitizeAuthorizedPublicKey(defaultEd.publicKey)
        val token = SshHardeningScripts.generateBackupToken()

        val pruneCmd = SshHardeningScripts.buildPruneAuthorizedKeysCommand(cleanEd, token)
        assertTrue(pruneCmd.contains(".authorized_keys.gssh.bak."))
        assertTrue(pruneCmd.contains(".authorized_keys2.gssh.bak."))
        assertTrue(pruneCmd.contains("flock -n 9"))
        assertTrue(pruneCmd.contains(".authorized_keys.gssh.lockdir"))
        assertTrue(pruneCmd.contains("chmod 600 --"))
        assertTrue(pruneCmd.contains("restorecon -Rv --"))

        val restoreCmd = SshHardeningScripts.buildRestoreAuthorizedKeysCommand(token)
        assertTrue(restoreCmd.contains(".authorized_keys.gssh.bak."))
        assertTrue(restoreCmd.contains(".authorized_keys2.gssh.bak."))
        assertTrue(restoreCmd.contains("chmod 600 --"))
        assertTrue(restoreCmd.contains("restorecon -Rv --"))

        val cleanupCmd = SshHardeningScripts.buildCleanupAuthorizedKeysBackupCommand(token)
        assertTrue(cleanupCmd.contains(".authorized_keys.gssh.bak."))
        assertTrue(cleanupCmd.contains(".authorized_keys2.gssh.bak."))

        assertEquals("已部署", KeyDeployer.formatDeploySuccessMessage(0, 22, clearOldKeys = false))
        assertEquals("已部署 · 端口 22022", KeyDeployer.formatDeploySuccessMessage(22022, 22022, clearOldKeys = false))
        assertEquals("已部署 · 已清除旧密钥", KeyDeployer.formatDeploySuccessMessage(0, 22, clearOldKeys = true))
        assertEquals("已部署 · 端口 22022 · 已清除旧密钥", KeyDeployer.formatDeploySuccessMessage(22022, 22022, clearOldKeys = true))
        assertEquals("清理原有密钥失败，已回滚", KeyDeployer.formatPruneKeysFailureMessage(null))
    }

    @Test
    fun keyDeployerClearOldKeysZeroLockoutTransactionAndRollback(): Unit = runBlocking {
        val hostKeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val newKey = SshKeyGenerator.generateEd25519("prod-ed25519")
        val cleanPubKey = SshHardeningScripts.sanitizeAuthorizedPublicKey(newKey.publicKey)
        val oldKeyLine = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOldLegacyKeyMaterialForTest0000000000000000 legacy@old"
        val oldKey2Line = "ssh-rsa AAAAB3NzaC1yc2EAAAADAQABAAABAQOldAuthorizedKeys2LegacyMaterial0000 legacy2@old"

        class SimulatedRemoteHost(
            val hostKey: PublicKey,
            var failPreProbe: Boolean = false,
            var failApplyHardening: Boolean = false,
            var failPruneKeys: Boolean = false,
            var failPostProbe: Boolean = false
        ) : DeployTransport {
            var authorizedKeys: List<String> = listOf(oldKeyLine)
            var authorizedKeys2: String? = oldKey2Line
            var backupAuthorizedKeys: List<String>? = null
            var backupAuthorizedKeys2: String? = null
            var sshdHardened: Boolean = false
            var sshdPort: Int = 22
            var sshdBackupPresent: Boolean = false
            val commandLog = ArrayList<String>()

            override suspend fun openSession(
                server: ServerConfig,
                allServers: List<ServerConfig>,
                allKeys: List<SSHKeyRecord>,
                expectedTargetHostKey: PublicKey?
            ): DeployRemoteSession {
                val isProbe = expectedTargetHostKey != null
                if (isProbe) {
                    if (server.port != sshdPort) {
                        throw SocketTimeoutException("Port ${server.port} unreachable (listening on $sshdPort)")
                    }
                    if (!sshdHardened && failPreProbe) {
                        throw IOException("Pre-hardening key auth rejected")
                    }
                    if (sshdHardened && failPostProbe) {
                        throw SocketTimeoutException("Firewall blocked port ${server.port}")
                    }
                    if (cleanPubKey !in authorizedKeys) {
                        throw IOException("Key not present in authorized_keys")
                    }
                }
                return object : DeployRemoteSession {
                    override val peerHostKey: PublicKey = hostKey

                    override suspend fun exec(cmd: String, timeoutSec: Long, stdinBytes: ByteArray?): ExecResult {
                        when {
                            cmd == "true" -> return ExecResult(0, "", "")
                            cmd == SshHardeningScripts.buildInstallAuthorizedKeyCommand(cleanPubKey) -> {
                                commandLog.add("STEP_A_APPEND")
                                if (cleanPubKey !in authorizedKeys) {
                                    authorizedKeys = authorizedKeys + cleanPubKey
                                }
                                return ExecResult(0, "", "")
                            }
                            cmd.contains(SshPathUtils.shellQuote(SshHardeningScripts.APPLY_HARDENING_SCRIPT)) -> {
                                commandLog.add("STEP_CD_APPLY")
                                if (failApplyHardening) {
                                    return ExecResult(45, "", "sshd -t failed")
                                }
                                sshdBackupPresent = true
                                sshdHardened = true
                                val portMatch = Regex("""'([0-9]+)'\s+'[^']+'\s+[01]$""").find(cmd)
                                val p = portMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                                if (p > 0) sshdPort = p
                                return ExecResult(0, "", "")
                            }
                            cmd.contains(SshPathUtils.shellQuote(SshHardeningScripts.PRUNE_AUTHORIZED_KEYS_SCRIPT)) -> {
                                commandLog.add("STEP_D2_PRUNE")
                                if (failPruneKeys) {
                                    return ExecResult(1, "", "disk full")
                                }
                                backupAuthorizedKeys = authorizedKeys.toList()
                                backupAuthorizedKeys2 = authorizedKeys2
                                authorizedKeys2 = null
                                authorizedKeys = listOf(cleanPubKey)
                                return ExecResult(0, "", "")
                            }
                            cmd.contains(SshPathUtils.shellQuote(SshHardeningScripts.RESTORE_AUTHORIZED_KEYS_SCRIPT)) -> {
                                commandLog.add("RESTORE_KEYS")
                                backupAuthorizedKeys?.let { authorizedKeys = it }
                                if (backupAuthorizedKeys2 != null) {
                                    authorizedKeys2 = backupAuthorizedKeys2
                                }
                                backupAuthorizedKeys = null
                                backupAuthorizedKeys2 = null
                                return ExecResult(0, "", "")
                            }
                            cmd.contains(SshPathUtils.shellQuote(SshHardeningScripts.ROLLBACK_HARDENING_SCRIPT)) -> {
                                commandLog.add("ROLLBACK_SSHD")
                                sshdHardened = false
                                sshdPort = 22
                                sshdBackupPresent = false
                                return ExecResult(0, "", "")
                            }
                            cmd.contains(SshPathUtils.shellQuote(SshHardeningScripts.CLEANUP_HARDENING_SCRIPT)) -> {
                                commandLog.add("CLEANUP_SSHD_BAK")
                                sshdBackupPresent = false
                                return ExecResult(0, "", "")
                            }
                            cmd.contains(SshPathUtils.shellQuote(SshHardeningScripts.CLEANUP_AUTHORIZED_KEYS_BACKUP_SCRIPT)) -> {
                                commandLog.add("CLEANUP_KEYS_BAK")
                                backupAuthorizedKeys = null
                                backupAuthorizedKeys2 = null
                                return ExecResult(0, "", "")
                            }
                            else -> return ExecResult(1, "", "unexpected cmd: $cmd")
                        }
                    }

                    override fun close() {}
                }
            }
        }

        fun newSetup(remote: SimulatedRemoteHost): Triple<KeyDeployer, VaultRepository, KnownHostsManager> {
            val id = java.util.UUID.randomUUID().toString()
            val repo = VaultRepository(java.io.File(tempFolder.root, "v-$id.gsv"), VaultCrypto(InMemoryMasterKeyProvider()))
            repo.open()
            repo.saveSshKey(newKey)
            repo.saveServer(
                ServerConfig(
                    id = "srv-1",
                    name = "Prod",
                    host = "198.51.100.77",
                    port = 22,
                    username = "root",
                    authType = AuthType.PASSWORD,
                    password = "root-pw"
                )
            )
            val kh = KnownHostsManager(java.io.File(tempFolder.root, "kh-$id.json"))
            kh.verify("198.51.100.77", 22, hostKeyPair.public)
            return Triple(KeyDeployer(remote, repo, kh), repo, kh)
        }

        // 1. Step B failure with clearOldKeys=true -> old keys & authorized_keys2 stay completely untouched
        run {
            val remote = SimulatedRemoteHost(hostKeyPair.public, failPreProbe = true)
            val (deployer, repo, _) = newSetup(remote)
            val srv = repo.state.value.data.servers.single()
            val res = deployer.deployToServers(newKey, listOf(srv), listOf(srv), listOf(newKey), newPort = 22022, clearOldKeys = true).single()
            assertFalse(res.ok)
            assertEquals("密钥验证失败，未修改服务配置", res.message)
            assertTrue(oldKeyLine in remote.authorizedKeys)
            assertEquals(oldKey2Line, remote.authorizedKeys2)
            assertFalse("STEP_D2_PRUNE" in remote.commandLog)
            assertEquals("root-pw", repo.state.value.data.servers.single().password)
        }

        // 2. Step C/D failure with clearOldKeys=true -> old keys & authorized_keys2 stay untouched
        run {
            val remote = SimulatedRemoteHost(hostKeyPair.public, failApplyHardening = true)
            val (deployer, repo, _) = newSetup(remote)
            val srv = repo.state.value.data.servers.single()
            val res = deployer.deployToServers(newKey, listOf(srv), listOf(srv), listOf(newKey), newPort = 0, clearOldKeys = true).single()
            assertFalse(res.ok)
            assertEquals("配置校验失败，已回滚", res.message)
            assertTrue(oldKeyLine in remote.authorizedKeys)
            assertEquals(oldKey2Line, remote.authorizedKeys2)
            assertFalse("STEP_D2_PRUNE" in remote.commandLog)
        }

        // 3. Step D2 prune failure -> restores backups AND rolls back sshd hardening
        run {
            val remote = SimulatedRemoteHost(hostKeyPair.public, failPruneKeys = true)
            val (deployer, repo, _) = newSetup(remote)
            val srv = repo.state.value.data.servers.single()
            val res = deployer.deployToServers(newKey, listOf(srv), listOf(srv), listOf(newKey), newPort = 22022, clearOldKeys = true).single()
            assertFalse(res.ok)
            assertEquals("清理原有密钥失败，已回滚", res.message)
            assertEquals(
                listOf("STEP_A_APPEND", "STEP_CD_APPLY", "STEP_D2_PRUNE", "RESTORE_KEYS", "ROLLBACK_SSHD"),
                remote.commandLog
            )
            assertFalse(remote.sshdHardened)
            assertEquals(22, remote.sshdPort)
            assertEquals("root-pw", repo.state.value.data.servers.single().password)
        }

        // 4. Step E post-probe failure with clearOldKeys=true -> restores BOTH authorized_keys(+2) AND sshd port/config!
        run {
            val remote = SimulatedRemoteHost(hostKeyPair.public, failPostProbe = true)
            val (deployer, repo, kh) = newSetup(remote)
            val srv = repo.state.value.data.servers.single()
            val res = deployer.deployToServers(newKey, listOf(srv), listOf(srv), listOf(newKey), newPort = 22022, clearOldKeys = true).single()
            assertFalse(res.ok)
            assertEquals("端口 22022 未连通，已回滚（请先放行防火墙/安全组）", res.message)
            assertEquals(
                listOf("STEP_A_APPEND", "STEP_CD_APPLY", "STEP_D2_PRUNE", "RESTORE_KEYS", "ROLLBACK_SSHD"),
                remote.commandLog
            )
            assertTrue(oldKeyLine in remote.authorizedKeys)
            assertEquals(oldKey2Line, remote.authorizedKeys2)
            assertFalse(remote.sshdHardened)
            assertEquals(22, remote.sshdPort)
            assertTrue(kh.findExistingAlgorithms("198.51.100.77", 22022).isEmpty())
            assertEquals(22, repo.state.value.data.servers.single().port)
            assertEquals("root-pw", repo.state.value.data.servers.single().password)
        }

        // 5. Full success with clearOldKeys=true + newPort=22022 -> prunes old keys, cleans all backups, migrates known_hosts & vault
        run {
            val remote = SimulatedRemoteHost(hostKeyPair.public)
            val (deployer, repo, kh) = newSetup(remote)
            val srv = repo.state.value.data.servers.single()
            val res = deployer.deployToServers(newKey, listOf(srv), listOf(srv), listOf(newKey), newPort = 22022, clearOldKeys = true).single()
            assertTrue(res.ok)
            assertEquals("已部署 · 端口 22022 · 已清除旧密钥", res.message)
            assertEquals(
                listOf("STEP_A_APPEND", "STEP_CD_APPLY", "STEP_D2_PRUNE", "CLEANUP_SSHD_BAK", "CLEANUP_KEYS_BAK"),
                remote.commandLog
            )
            assertEquals(listOf(cleanPubKey), remote.authorizedKeys)
            assertNull(remote.authorizedKeys2)
            assertNull(remote.backupAuthorizedKeys)
            assertNull(remote.backupAuthorizedKeys2)
            assertFalse(remote.sshdBackupPresent)
            assertEquals(listOf("ssh-rsa"), kh.findExistingAlgorithms("198.51.100.77", 22022))
            val updatedSrv = repo.state.value.data.servers.single()
            assertEquals(22022, updatedSrv.port)
            assertEquals(AuthType.KEY, updatedSrv.authType)
            assertEquals(newKey.id, updatedSrv.sshKeyId)
            assertEquals("", updatedSrv.password)
        }

        // 6. Full success with clearOldKeys=false -> preserves old keys & authorized_keys2
        run {
            val remote = SimulatedRemoteHost(hostKeyPair.public)
            val (deployer, repo, _) = newSetup(remote)
            val srv = repo.state.value.data.servers.single()
            val res = deployer.deployToServers(newKey, listOf(srv), listOf(srv), listOf(newKey), newPort = 0, clearOldKeys = false).single()
            assertTrue(res.ok)
            assertEquals("已部署", res.message)
            assertEquals(listOf("STEP_A_APPEND", "STEP_CD_APPLY", "CLEANUP_SSHD_BAK"), remote.commandLog)
            assertEquals(listOf(oldKeyLine, cleanPubKey), remote.authorizedKeys)
            assertEquals(oldKey2Line, remote.authorizedKeys2)
        }
    }
}
