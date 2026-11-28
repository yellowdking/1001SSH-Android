package com.gravityssh.app.ssh

import com.gravityssh.app.GravitySshApp
import com.gravityssh.app.model.JumpMode
import com.gravityssh.app.model.ProxyConfig
import com.gravityssh.app.model.ProxyType
import com.gravityssh.app.model.SSHKeyRecord
import com.gravityssh.app.model.ServerConfig
import com.gravityssh.app.vault.KnownHostsManager
import com.gravityssh.app.vault.VaultCrudOps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.schmizz.keepalive.KeepAliveProvider
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.common.KeyType
import net.schmizz.sshj.common.SecurityUtils
import net.schmizz.sshj.connection.channel.direct.DirectConnection
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.net.SocketAddress
import java.security.PublicKey
import javax.net.SocketFactory

class SshConnector(
    private val knownHosts: KnownHostsManager
) {
    private class ConnectCancellationGuard {
        private val lock = Any()
        private var cancelled = false
        private val sockets = ArrayList<Socket>(4)
        private val clients = ArrayList<SSHClient>(4)
        private val directConns = ArrayList<DirectConnection>(4)

        fun isCancelled(): Boolean = synchronized(lock) { cancelled }

        fun registerSocket(socket: Socket) {
            val closeNow = synchronized(lock) {
                if (cancelled) true else { sockets.add(socket); false }
            }
            if (closeNow) runCatching { socket.close() }
        }

        fun registerClient(client: SSHClient) {
            val closeNow = synchronized(lock) {
                if (cancelled) true else { clients.add(client); false }
            }
            if (closeNow) {
                runCatching { client.disconnect() }
                runCatching { client.close() }
            }
        }

        fun registerDirectConn(conn: DirectConnection) {
            val closeNow = synchronized(lock) {
                if (cancelled) true else { directConns.add(conn); false }
            }
            if (closeNow) runCatching { conn.close() }
        }

        fun cancelAll() {
            val snapSockets: List<Socket>
            val snapClients: List<SSHClient>
            val snapDirects: List<DirectConnection>
            synchronized(lock) {
                if (cancelled) return
                cancelled = true
                snapSockets = sockets.toList()
                snapClients = clients.toList()
                snapDirects = directConns.toList()
            }
            for (s in snapSockets.asReversed()) runCatching { s.close() }
            for (d in snapDirects.asReversed()) runCatching { d.close() }
            for (c in snapClients.asReversed()) {
                runCatching { c.disconnect() }
                runCatching { c.close() }
            }
        }
    }

    suspend fun connect(
        server: ServerConfig,
        allServers: List<ServerConfig>,
        allKeys: List<SSHKeyRecord>,
        expectedTargetHostKey: PublicKey? = null
    ): ConnectedSsh = withContext(Dispatchers.IO) {
        val guard = ConnectCancellationGuard()
        val cancelHandle = coroutineContext[Job]?.invokeOnCompletion { cause ->
            if (cause != null) guard.cancelAll()
        }
        val jumpClients = ArrayList<SSHClient>(2)
        val directConns = ArrayList<DirectConnection>(2)
        val viaParts = ArrayList<String>(3)
        val visitedServerIds = HashSet<String>(4)
        var targetPeerKey: PublicKey? = null

        try {
            coroutineContext.ensureActive()
            GravitySshApp.ensureBouncyCastleRegistered()
            val timeoutMs = server.timeoutSeconds.coerceIn(
                VaultCrudOps.MIN_TIMEOUT_SECONDS,
                VaultCrudOps.MAX_TIMEOUT_SECONDS
            ) * 1000

            val finalClient = dialRecursive(
                cur = server,
                depth = 0,
                allServers = allServers,
                allKeys = allKeys,
                timeoutMs = timeoutMs,
                guard = guard,
                expectedTargetHostKey = expectedTargetHostKey,
                visitedServerIds = visitedServerIds,
                jumpClients = jumpClients,
                directConns = directConns,
                viaParts = viaParts,
                onTargetHostKey = { targetPeerKey = it }
            )
            if (guard.isCancelled()) {
                runCatching { finalClient.disconnect() }
                runCatching { finalClient.close() }
                throw CancellationException("连接已取消")
            }
            ConnectedSsh(
                client = finalClient,
                jumpClient = jumpClients.lastOrNull(),
                directConnection = directConns.lastOrNull(),
                viaSummary = viaParts.joinToString(" -> "),
                peerHostKey = targetPeerKey,
                jumpClients = jumpClients.toList(),
                directConnections = directConns.toList()
            )
        } catch (e: Throwable) {
            val maxIdx = maxOf(directConns.size, jumpClients.size) - 1
            for (i in maxIdx downTo 0) {
                directConns.getOrNull(i)?.let { runCatching { it.close() } }
                jumpClients.getOrNull(i)?.let {
                    runCatching { it.disconnect() }
                    runCatching { it.close() }
                }
            }
            if (guard.isCancelled() && e !is CancellationException) {
                throw CancellationException("连接已取消").also { it.initCause(e) }
            }
            throw e
        } finally {
            cancelHandle?.dispose()
        }
    }

    suspend fun testConnection(
        server: ServerConfig,
        allServers: List<ServerConfig>,
        allKeys: List<SSHKeyRecord>
    ): Result<String> = try {
        val start = System.currentTimeMillis()
        connect(server, allServers, allKeys).use {
            val rtt = System.currentTimeMillis() - start
            Result.success("已连通 ${rtt}ms")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private suspend fun dialRecursive(
        cur: ServerConfig,
        depth: Int,
        allServers: List<ServerConfig>,
        allKeys: List<SSHKeyRecord>,
        timeoutMs: Int,
        guard: ConnectCancellationGuard,
        expectedTargetHostKey: PublicKey?,
        visitedServerIds: MutableSet<String>,
        jumpClients: MutableList<SSHClient>,
        directConns: MutableList<DirectConnection>,
        viaParts: MutableList<String>,
        onTargetHostKey: (PublicKey) -> Unit
    ): SSHClient {
        currentCoroutineContext().ensureActive()
        val curId = cur.id.trim()
        if (curId.isNotEmpty() && !visitedServerIds.add(curId)) {
            throw IOException("跳板机链路存在循环引用")
        }
        val expectedForHop = if (depth == 0) expectedTargetHostKey else null
        val keyCallback: ((PublicKey) -> Unit)? = if (depth == 0) onTargetHostKey else null

        if (cur.jumpHost.mode != JumpMode.NONE) {
            if (depth >= MAX_JUMP_HOPS) {
                throw IOException("跳板机链路超过最大跳数限制 ($MAX_JUMP_HOPS)")
            }
            val jumpTarget = SshAuthHelper.resolveJumpServer(cur.jumpHost, allServers, cur.proxy)
            val parentClient = dialRecursive(
                cur = jumpTarget,
                depth = depth + 1,
                allServers = allServers,
                allKeys = allKeys,
                timeoutMs = timeoutMs,
                guard = guard,
                expectedTargetHostKey = expectedTargetHostKey,
                visitedServerIds = visitedServerIds,
                jumpClients = jumpClients,
                directConns = directConns,
                viaParts = viaParts,
                onTargetHostKey = onTargetHostKey
            )
            jumpClients.add(parentClient)
            val jumpUser = jumpTarget.username.trim().ifBlank { "root" }
            val jumpHost = jumpTarget.host.trim()
            viaParts.add("跳板 $jumpUser@$jumpHost:${jumpTarget.port}")

            val targetHost = cur.host.trim()
            val cleanTargetHost = targetHost.removeSurrounding("[", "]")
            val targetPort = cur.port.coerceIn(1, 65535)
            currentCoroutineContext().ensureActive()
            val directConn = parentClient.newDirectConnection(cleanTargetHost, targetPort)
            guard.registerDirectConn(directConn)
            directConns.add(directConn)

            currentCoroutineContext().ensureActive()
            val client = buildClient(
                targetHost = targetHost,
                targetPort = targetPort,
                timeoutMs = timeoutMs,
                proxy = null,
                guard = guard,
                expectedHostKey = expectedForHop,
                onHostKeyVerified = keyCallback
            )
            guard.registerClient(client)
            try {
                client.connectVia(directConn)
                if (guard.isCancelled()) throw CancellationException("连接已取消")
                SshAuthHelper.authenticate(client, cur, allKeys)
                return client
            } catch (e: Throwable) {
                runCatching { client.disconnect() }
                runCatching { client.close() }
                throw e
            }
        }

        val proxy = cur.proxy.takeIf { it.type != ProxyType.NONE && it.host.isNotBlank() && it.port > 0 }
        if (proxy != null) {
            viaParts.add("${proxy.type.uppercase()} ${proxy.host.trim()}:${proxy.port}")
        }
        return dialDirect(cur, allKeys, timeoutMs, guard, expectedForHop, keyCallback)
    }

    private fun dialDirect(
        server: ServerConfig,
        allKeys: List<SSHKeyRecord>,
        timeoutMs: Int,
        guard: ConnectCancellationGuard,
        expectedHostKey: PublicKey?,
        onHostKeyVerified: ((PublicKey) -> Unit)?
    ): SSHClient {
        val targetHost = server.host.trim()
        val cleanTargetHost = targetHost.removeSurrounding("[", "]")
        val targetPort = server.port.coerceIn(1, 65535)
        val proxy = server.proxy.takeIf { it.type != ProxyType.NONE && it.host.isNotBlank() && it.port > 0 }
        val client = buildClient(targetHost, targetPort, timeoutMs, proxy, guard, expectedHostKey, onHostKeyVerified)
        guard.registerClient(client)
        try {
            if (guard.isCancelled()) throw CancellationException("连接已取消")
            if (proxy != null) {
                // Skip local DNS resolution; ProxySocketFactory passes raw targetHost to the proxy
                client.connect(InetAddress.getByAddress(cleanTargetHost, byteArrayOf(0, 0, 0, 0)), targetPort)
            } else {
                client.connect(cleanTargetHost, targetPort)
            }
            if (guard.isCancelled()) throw CancellationException("连接已取消")
            SshAuthHelper.authenticate(client, server, allKeys)
            return client
        } catch (e: Throwable) {
            runCatching { client.disconnect() }
            runCatching { client.close() }
            throw e
        }
    }

    private fun buildClient(
        targetHost: String,
        targetPort: Int,
        timeoutMs: Int,
        proxy: ProxyConfig?,
        guard: ConnectCancellationGuard,
        expectedHostKey: PublicKey?,
        onHostKeyVerified: ((PublicKey) -> Unit)?
    ): SSHClient {
        val config = DefaultConfig().apply {
            setKeepAliveProvider(KeepAliveProvider.KEEP_ALIVE)
        }
        val client = SSHClient(config)
        client.connectTimeout = timeoutMs
        client.timeout = timeoutMs
        client.socketFactory = if (proxy != null) {
            ProxySocketFactory(proxy, timeoutMs, targetHost, targetPort, guard::registerSocket)
        } else {
            TcpNoDelaySocketFactory(guard::registerSocket)
        }
        client.addHostKeyVerifier(object : HostKeyVerifier {
            override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
                val ok = if (expectedHostKey != null) {
                    matchesExpectedHostKey(key, expectedHostKey)
                } else {
                    knownHosts.verify(targetHost, targetPort, key)
                }
                if (ok) {
                    onHostKeyVerified?.invoke(key)
                }
                return ok
            }

            override fun findExistingAlgorithms(hostname: String, port: Int): List<String> {
                if (expectedHostKey != null) {
                    return expectedHostKeyAlgorithms(expectedHostKey)
                }
                return knownHosts.findExistingAlgorithms(targetHost, targetPort)
            }
        })
        return client
    }

    private class TcpNoDelaySocket : Socket() {
        override fun connect(endpoint: SocketAddress) {
            super.connect(endpoint)
            runCatching { tcpNoDelay = true }
        }

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            super.connect(endpoint, timeout)
            runCatching { tcpNoDelay = true }
        }
    }

    private class TcpNoDelaySocketFactory(
        private val onSocketCreated: ((Socket) -> Unit)? = null
    ) : SocketFactory() {
        private val delegate = getDefault()

        private fun track(socket: Socket): Socket = socket.also { onSocketCreated?.invoke(it) }

        override fun createSocket(): Socket = track(TcpNoDelaySocket())

        override fun createSocket(host: String, port: Int): Socket =
            track(delegate.createSocket(host, port).apply { runCatching { tcpNoDelay = true } })

        override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
            track(delegate.createSocket(host, port, localHost, localPort).apply { runCatching { tcpNoDelay = true } })

        override fun createSocket(host: InetAddress, port: Int): Socket =
            track(delegate.createSocket(host, port).apply { runCatching { tcpNoDelay = true } })

        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
            track(delegate.createSocket(address, port, localAddress, localPort).apply { runCatching { tcpNoDelay = true } })
    }

    companion object {
        internal const val MAX_JUMP_HOPS = 4

        internal fun matchesExpectedHostKey(actual: PublicKey, expected: PublicKey): Boolean {
            if (SecurityUtils.getFingerprint(actual) != SecurityUtils.getFingerprint(expected)) {
                return false
            }
            val actualEnc = actual.encoded
            val expectedEnc = expected.encoded
            if (actualEnc != null && expectedEnc != null) {
                return actualEnc.contentEquals(expectedEnc)
            }
            val actualWire = Buffer.PlainBuffer().putPublicKey(actual).compactData
            val expectedWire = Buffer.PlainBuffer().putPublicKey(expected).compactData
            return actualWire.contentEquals(expectedWire)
        }

        internal fun expectedHostKeyAlgorithms(expected: PublicKey): List<String> {
            val kt = KeyType.fromKey(expected).toString().takeIf { it.contains('-') } ?: return emptyList()
            return if (kt == "ssh-rsa") {
                listOf("rsa-sha2-512", "rsa-sha2-256", "ssh-rsa")
            } else {
                listOf(kt)
            }
        }
    }
}
