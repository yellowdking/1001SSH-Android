package com.gravityssh.app.ssh

import com.gravityssh.app.model.SessionStatus
import com.gravityssh.app.model.SessionTab
import com.gravityssh.app.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import net.schmizz.keepalive.KeepAliveRunner
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.connection.channel.direct.Session
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

internal class SshSessionWorker(
    private val scope: CoroutineScope,
    private val vaultRepository: VaultRepository,
    private val connector: SshConnector,
    private val appForegroundFlow: StateFlow<Boolean>,
    private val activeSessionIdFlow: StateFlow<String?>,
    private val updateTab: (String, (SessionTab) -> SessionTab) -> Unit,
    private val syncKeepAlive: () -> Unit,
    private val runStartup: (String, String) -> Unit
) {
    fun startConnect(managed: ManagedSession, gen: Long, closePreviousFirst: Boolean = false) {
        val sid = managed.sessionId
        managed.connectJob = scope.launch {
            var localConn: ConnectedSsh? = null
            var localSess: Session? = null
            var localShell: Session.Shell? = null
            var committed = false

            fun closeLocal() {
                runCatching { localShell?.close() }
                runCatching { localSess?.close() }
                runCatching { localConn?.close() }
                localShell = null
                localSess = null
                localConn = null
            }

            try {
                managed.lifecycleMutex.withLock {
                    if (managed.closed || managed.generation.get() != gen) return@launch
                    if (closePreviousFirst) {
                        val prevReader = managed.lastReaderJob
                        managed.lastReaderJob = null
                        managed.closeTransportOnly()
                        withTimeoutOrNull(2000L) { prevReader?.join() }
                        if (managed.closed || managed.generation.get() != gen) return@launch
                        updateTab(sid) {
                            it.copy(status = SessionStatus.CONNECTING, sftpReady = false, error = null)
                        }
                        managed.terminal.resetForReconnect("\r\n\u001B[36m[GravitySSH] 正在重新连接...\u001B[0m\r\n")
                    }
                }

                val stateSnap = vaultRepository.state.value
                if (stateSnap.lockState.initialized && stateSnap.lockState.locked) {
                    throw SecurityException("保险库已锁定")
                }
                val data = stateSnap.data
                val conn = connector.connect(managed.server, data.servers, data.sshKeys)
                localConn = conn
                val postConnectLock = vaultRepository.state.value.lockState
                if (managed.closed || managed.generation.get() != gen || (postConnectLock.initialized && postConnectLock.locked)) {
                    closeLocal()
                    if (postConnectLock.initialized && postConnectLock.locked) {
                        throw SecurityException("保险库已锁定")
                    }
                    return@launch
                }

                val sshSess = conn.client.startSession()
                localSess = sshSess
                runCatching { sshSess.setEnvVar("LANG", "en_US.UTF-8") }
                runCatching { sshSess.setEnvVar("LC_CTYPE", "en_US.UTF-8") }
                val initCols = managed.lastCols
                val initRows = managed.lastRows
                sshSess.allocatePTY("xterm-256color", initCols, initRows, 0, 0, emptyMap())
                val shell = sshSess.startShell()
                localShell = shell

                val curCols = managed.lastCols
                val curRows = managed.lastRows
                if (curCols != initCols || curRows != initRows) {
                    runCatching { shell.changeWindowDimensions(curCols, curRows, 0, 0) }
                }

                val customStartDir = managed.server.defaultRemotePath.trim()
                val initialDir = customStartDir.ifBlank { "/" }

                managed.lifecycleMutex.withLock {
                    if (managed.closed || managed.generation.get() != gen) {
                        closeLocal()
                        return@launch
                    }
                    managed.conn = conn
                    managed.sshSession = sshSess
                    managed.shell = shell
                    managed.lastSentCols = curCols
                    managed.lastSentRows = curRows
                    managed.startWriter(scope, shell)
                    committed = true

                    updateTab(sid) {
                        it.copy(
                            status = SessionStatus.CONNECTED,
                            sftpReady = false,
                            homeDir = "/",
                            currentDir = initialDir,
                            viaSummary = conn.viaSummary,
                            error = null
                        )
                    }
                    syncKeepAlive()
                    startReader(managed, shell, gen)
                    startSftpInit(managed, conn.client, customStartDir, gen)
                    startKeepAlive(managed, conn, gen)
                    startMetrics(managed, conn.client, gen)

                    if (managed.closed || managed.generation.get() != gen) {
                        managed.closeTransportOnly()
                        return@launch
                    }
                }

                if (!managed.closed && managed.generation.get() == gen) {
                    vaultRepository.markServerConnected(managed.server.id)
                }

                if (managed.server.startupCommand.isNotBlank()) {
                    delay(50)
                    if (isActive && !managed.closed && managed.generation.get() == gen) {
                        runStartup(sid, managed.server.startupCommand)
                    }
                }
            } catch (e: CancellationException) {
                if (!committed) closeLocal()
                throw e
            } catch (e: Exception) {
                if (!committed) closeLocal()
                if (!managed.closed && managed.generation.get() == gen) {
                    val msg = e.message ?: "连接失败"
                    managed.terminal.onRemoteOutput("\r\n\u001B[31m[连接失败] $msg\u001B[0m\r\n")
                    updateTab(sid) { it.copy(status = SessionStatus.ERROR, sftpReady = false, error = msg) }
                    syncKeepAlive()
                }
            }
        }
    }

    private fun startSftpInit(managed: ManagedSession, client: SSHClient, customStartDir: String, gen: Long) {
        managed.sftpInitJob = scope.launch {
            if (managed.closed || managed.generation.get() != gen || !client.isConnected) return@launch
            val sftp = runCatching { client.newSFTPClient() }.getOrNull() ?: return@launch
            val home = runCatching { sftp.canonicalize(".") }.getOrNull().orEmpty().ifBlank { "/" }
            var adopted = false
            synchronized(managed.sftpLock) {
                if (!managed.closed && managed.generation.get() == gen && managed.conn?.client === client && managed.sftpClient == null) {
                    managed.sftpClient = sftp
                    adopted = true
                }
            }
            if (!adopted) {
                runCatching { sftp.close() }
                return@launch
            }
            if (!managed.closed && managed.generation.get() == gen) {
                updateTab(managed.sessionId) { tab ->
                    tab.copy(
                        sftpReady = true,
                        homeDir = home,
                        currentDir = if (customStartDir.isBlank() && tab.currentDir == "/") home else tab.currentDir
                    )
                }
            }
        }
    }

    private fun startReader(managed: ManagedSession, shell: Session.Shell, gen: Long) {
        val job = scope.launch {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
            val rawBuf = ByteArray(8192)
            val inBuf = ByteBuffer.allocate(8192 + 16)
            val outBuf = CharBuffer.allocate(8192 + 16)
            val textBuf = StringBuilder(8192)
            try {
                val input = shell.inputStream
                while (isActive && !managed.closed && managed.generation.get() == gen) {
                    val n = input.read(rawBuf)
                    if (n < 0) {
                        inBuf.flip()
                        outBuf.clear()
                        decoder.decode(inBuf, outBuf, true)
                        decoder.flush(outBuf)
                        outBuf.flip()
                        if (outBuf.hasRemaining() && !managed.closed && managed.generation.get() == gen) {
                            managed.terminal.onRemoteOutput(outBuf.toString())
                        }
                        break
                    }
                    if (n > 0) {
                        inBuf.put(rawBuf, 0, n)
                        inBuf.flip()
                        outBuf.clear()
                        val firstRes = decoder.decode(inBuf, outBuf, false)
                        outBuf.flip()
                        val chunk = if (firstRes.isUnderflow) {
                            if (outBuf.hasRemaining()) outBuf.toString() else ""
                        } else {
                            textBuf.setLength(0)
                            if (outBuf.hasRemaining()) textBuf.append(outBuf)
                            while (true) {
                                outBuf.clear()
                                val res = decoder.decode(inBuf, outBuf, false)
                                outBuf.flip()
                                if (outBuf.hasRemaining()) textBuf.append(outBuf)
                                if (res.isUnderflow) break
                            }
                            textBuf.toString().also {
                                textBuf.setLength(0)
                                if (textBuf.capacity() > READER_MAX_SB_CAPACITY) {
                                    textBuf.trimToSize()
                                }
                            }
                        }
                        inBuf.compact()
                        if (chunk.isNotEmpty() && !managed.closed && managed.generation.get() == gen) {
                            managed.terminal.onRemoteOutput(chunk)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Stream closed
            } finally {
                if (!managed.closed && managed.generation.get() == gen) {
                    updateTab(managed.sessionId) {
                        if (it.status == SessionStatus.CONNECTED) {
                            it.copy(status = SessionStatus.DISCONNECTED, sftpReady = false)
                        } else it
                    }
                    syncKeepAlive()
                    scope.launch {
                        managed.lifecycleMutex.withLock {
                            if (!managed.closed && managed.generation.get() == gen) {
                                managed.closeTransportOnly()
                            }
                        }
                    }
                }
            }
        }
        managed.readerJob = job
        managed.lastReaderJob = job
    }

    private fun startKeepAlive(managed: ManagedSession, conn: ConnectedSsh, gen: Long) {
        val client = conn.client
        val interval = managed.server.keepAliveSeconds.takeIf { it > 0 }
            ?: vaultRepository.state.value.data.settings.defaultKeepAliveSeconds
        if (interval <= 0) return

        runCatching {
            client.connection.keepAlive.setKeepAliveInterval(interval)
            (client.connection.keepAlive as? KeepAliveRunner)?.setMaxAliveCount(3)
        }
        for (jump in conn.jumpClients) {
            runCatching {
                jump.connection.keepAlive.setKeepAliveInterval(interval)
                (jump.connection.keepAlive as? KeepAliveRunner)?.setMaxAliveCount(3)
            }
        }

        managed.keepAliveJob = scope.launch {
            val pollMs = interval.coerceIn(5, 30) * 1000L
            while (isActive && !managed.closed && managed.generation.get() == gen) {
                delay(pollMs)
                val alive = runCatching {
                    client.isConnected && client.transport.isRunning
                }.getOrDefault(false)
                if (!alive) {
                    if (!managed.closed && managed.generation.get() == gen) {
                        updateTab(managed.sessionId) {
                            if (it.status == SessionStatus.CONNECTED) {
                                it.copy(status = SessionStatus.DISCONNECTED, sftpReady = false, error = "心跳超时，连接已断开")
                            } else it
                        }
                        syncKeepAlive()
                        scope.launch {
                            managed.lifecycleMutex.withLock {
                                if (!managed.closed && managed.generation.get() == gen) {
                                    managed.closeTransportOnly()
                                }
                            }
                        }
                    }
                    break
                }
            }
        }
    }

    private fun startMetrics(managed: ManagedSession, client: SSHClient, gen: Long) {
        managed.metricsJob = scope.launch {
            delay(800)
            val monitorEnabledFlow = vaultRepository.state
                .map { it.data.settings.monitorBarEnabled }
                .distinctUntilChanged()
            while (isActive && !managed.closed && managed.generation.get() == gen && client.isConnected) {
                awaitMetricsSamplingAllowed(
                    sessionId = managed.sessionId,
                    activeSessionIdFlow = activeSessionIdFlow,
                    appForegroundFlow = appForegroundFlow,
                    monitorEnabledFlow = monitorEnabledFlow
                )
                if (!isActive || managed.closed || managed.generation.get() != gen || !client.isConnected) break
                managed.metricsSampler.sample(client)?.let { m ->
                    if (!managed.closed && managed.generation.get() == gen) {
                        updateTab(managed.sessionId) { it.copy(metrics = m) }
                    }
                }
                delay(managed.metricsSampler.recommendedDelayMs())
            }
        }
    }

    companion object {
        private const val READER_MAX_SB_CAPACITY = 32 * 1024

        internal fun shouldSampleMetrics(
            sessionId: String,
            activeSessionId: String?,
            appForeground: Boolean,
            monitorBarEnabled: Boolean
        ): Boolean = appForeground && monitorBarEnabled && sessionId == activeSessionId

        internal suspend fun awaitMetricsSamplingAllowed(
            sessionId: String,
            activeSessionIdFlow: StateFlow<String?>,
            appForegroundFlow: StateFlow<Boolean>,
            monitorEnabledFlow: Flow<Boolean>
        ) {
            combine(activeSessionIdFlow, appForegroundFlow, monitorEnabledFlow) { activeId, fg, enabled ->
                shouldSampleMetrics(sessionId, activeId, fg, enabled)
            }.first { it }
        }
    }
}
