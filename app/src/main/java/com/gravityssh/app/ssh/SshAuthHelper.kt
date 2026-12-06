package com.gravityssh.app.ssh

import com.gravityssh.app.model.AuthType
import com.gravityssh.app.model.JumpHostConfig
import com.gravityssh.app.model.JumpMode
import com.gravityssh.app.model.ProxyConfig
import com.gravityssh.app.model.SSHKeyRecord
import com.gravityssh.app.model.ServerConfig
import com.gravityssh.app.vault.CryptoUtils
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.connection.channel.direct.DirectConnection
import net.schmizz.sshj.userauth.password.PasswordUtils
import java.io.Closeable
import java.io.IOException
import java.security.PublicKey

data class ConnectedSsh(
    val client: SSHClient,
    val jumpClient: SSHClient? = null,
    val directConnection: DirectConnection? = null,
    val viaSummary: String = "",
    val peerHostKey: PublicKey? = null,
    val jumpClients: List<SSHClient> = if (jumpClient != null) listOf(jumpClient) else emptyList(),
    val directConnections: List<DirectConnection> = if (directConnection != null) listOf(directConnection) else emptyList()
) : Closeable {
    override fun close() {
        runCatching { client.disconnect() }
        runCatching { client.close() }
        val maxIdx = maxOf(directConnections.size, jumpClients.size) - 1
        for (i in maxIdx downTo 0) {
            directConnections.getOrNull(i)?.let { dc ->
                runCatching { dc.close() }
            }
            jumpClients.getOrNull(i)?.let { jc ->
                runCatching { jc.disconnect() }
                runCatching { jc.close() }
            }
        }
        directConnection?.let { dc ->
            if (dc !in directConnections) {
                runCatching { dc.close() }
            }
        }
        jumpClient?.let { jc ->
            if (jc !in jumpClients) {
                runCatching { jc.disconnect() }
                runCatching { jc.close() }
            }
        }
    }
}

internal object SshAuthHelper {
    fun authenticate(client: SSHClient, server: ServerConfig, allKeys: List<SSHKeyRecord>) {
        val user = server.username.trim().ifBlank { "root" }
        val keyRecord = allKeys.find { it.id == server.sshKeyId }
        val tryKey = {
            val rec = keyRecord ?: throw IOException("未找到绑定的 SSH 密钥")
            val pwChars = if (rec.passphrase.isNotEmpty()) rec.passphrase.toCharArray() else null
            try {
                val finder = pwChars?.let { PasswordUtils.createOneOff(it) }
                val provider = client.loadKeys(rec.privateKeyPem, null, finder)
                client.authPublickey(user, provider)
            } finally {
                CryptoUtils.zero(pwChars)
            }
        }
        val tryPassword = {
            if (server.password.isEmpty()) throw IOException("密码不能为空")
            client.authPassword(user, server.password)
        }
        when (server.authType) {
            AuthType.KEY -> tryKey()
            AuthType.BOTH -> if (runCatching { tryKey() }.isFailure) tryPassword()
            else -> tryPassword()
        }
    }

    fun resolveJumpServer(
        jump: JumpHostConfig,
        allServers: List<ServerConfig>,
        mainProxy: ProxyConfig
    ): ServerConfig {
        val base = if (jump.mode == JumpMode.SERVER) {
            allServers.find { it.id == jump.serverId } ?: throw IOException("未找到所选跳板服务器")
        } else {
            ServerConfig(
                host = jump.host.trim(),
                port = jump.port.coerceIn(1, 65535),
                username = jump.username.trim().ifBlank { "root" },
                authType = jump.authType.ifBlank { AuthType.PASSWORD },
                password = jump.password,
                sshKeyId = jump.sshKeyId
            )
        }
        return if (jump.useMainProxy) base.copy(proxy = mainProxy) else base
    }
}
