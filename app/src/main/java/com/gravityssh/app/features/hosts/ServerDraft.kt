package com.gravityssh.app.features.hosts

import com.gravityssh.app.core.AuthType
import com.gravityssh.app.core.JumpMode
import com.gravityssh.app.core.JumpSaveReq
import com.gravityssh.app.core.ProxySaveReq
import com.gravityssh.app.core.ProxyType
import com.gravityssh.app.core.ServerSaveRequest
import com.gravityssh.app.core.ServerView

/**
 * Editor-side server model. Secrets are write-only: password fields start blank and the
 * `has*Password` flags only record that the core already holds one.
 */
data class ProxyDraft(
    val type: String = ProxyType.NONE,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = "",
    val hasPassword: Boolean = false
)

data class JumpDraft(
    val mode: String = JumpMode.NONE,
    val serverId: String = "",
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val authType: String = AuthType.PASSWORD,
    val password: String = "",
    val hasPassword: Boolean = false,
    val sshKeyId: String = "",
    val useMainProxy: Boolean = false
)

data class ServerDraft(
    val id: String = "",
    val name: String = "",
    val group: String = "",
    val color: String = "",
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val authType: String = AuthType.PASSWORD,
    val password: String = "",
    val hasPassword: Boolean = false,
    val sshKeyId: String = "",
    val proxy: ProxyDraft = ProxyDraft(),
    val jumpHost: JumpDraft = JumpDraft(),
    val timeoutSeconds: Int = 15,
    val keepAliveSeconds: Int = 30,
    val defaultRemotePath: String = "",
    val startupCommand: String = "",
    val tmuxAutoAttach: Boolean = false,
    val tmuxSessionName: String = "",
    val notes: String = ""
)

internal fun ServerView.toDraft(): ServerDraft = ServerDraft(
    id = id,
    name = name,
    group = group,
    color = color,
    host = host,
    port = port,
    username = username,
    authType = authType,
    password = "",
    hasPassword = hasPassword,
    sshKeyId = sshKeyId,
    proxy = ProxyDraft(
        type = proxy.type,
        host = proxy.host,
        port = proxy.port,
        username = proxy.username,
        password = "",
        hasPassword = proxy.hasPassword
    ),
    jumpHost = JumpDraft(
        mode = jumpHost.mode,
        serverId = jumpHost.serverId,
        host = jumpHost.host,
        port = jumpHost.port,
        username = jumpHost.username,
        authType = jumpHost.authType.ifBlank { AuthType.PASSWORD },
        password = "",
        hasPassword = jumpHost.hasPassword,
        sshKeyId = jumpHost.sshKeyId,
        useMainProxy = jumpHost.useMainProxy
    ),
    timeoutSeconds = timeoutSeconds,
    keepAliveSeconds = keepAliveSeconds,
    defaultRemotePath = defaultRemotePath,
    startupCommand = startupCommand,
    tmuxAutoAttach = tmuxAutoAttach,
    tmuxSessionName = tmuxSessionName,
    notes = notes
)

/** Untouched (blank) password + an existing stored one => keepExistingPassword. */
internal fun ServerDraft.toSaveRequest(): ServerSaveRequest = ServerSaveRequest(
    id = id,
    name = name,
    group = group,
    color = color,
    host = host,
    port = port,
    username = username,
    authType = authType,
    password = password,
    keepExistingPassword = hasPassword && password.isEmpty(),
    sshKeyId = sshKeyId,
    proxy = ProxySaveReq(
        type = proxy.type,
        host = proxy.host,
        port = proxy.port,
        username = proxy.username,
        password = proxy.password,
        keepExistingPassword = proxy.hasPassword && proxy.password.isEmpty()
    ),
    jumpHost = JumpSaveReq(
        mode = jumpHost.mode,
        serverId = jumpHost.serverId,
        host = jumpHost.host,
        port = jumpHost.port,
        username = jumpHost.username,
        authType = jumpHost.authType,
        password = jumpHost.password,
        keepExistingPassword = jumpHost.hasPassword && jumpHost.password.isEmpty(),
        sshKeyId = jumpHost.sshKeyId,
        useMainProxy = jumpHost.useMainProxy
    ),
    timeoutSeconds = timeoutSeconds,
    keepAliveSeconds = keepAliveSeconds,
    defaultRemotePath = defaultRemotePath,
    startupCommand = startupCommand,
    tmuxAutoAttach = tmuxAutoAttach,
    tmuxSessionName = tmuxSessionName,
    notes = notes
)

internal object ServerRules {
    const val MIN_TIMEOUT_SECONDS = 3
    const val MAX_TIMEOUT_SECONDS = 120
    const val MIN_KEEPALIVE_SECONDS = 0
    const val MAX_KEEPALIVE_SECONDS = 600

    fun wouldCreateJumpCycle(serverId: String, targetJumpServerId: String, allServers: List<ServerView>): Boolean {
        val target = targetJumpServerId.trim()
        if (target.isEmpty()) return false
        val selfId = serverId.trim()
        if (selfId.isNotEmpty() && target == selfId) return true
        val byId = allServers.associateBy { it.id }
        val visited = HashSet<String>()
        if (selfId.isNotEmpty()) visited.add(selfId)
        var cur: String? = target
        while (!cur.isNullOrBlank()) {
            if (!visited.add(cur)) return true
            val node = byId[cur] ?: break
            cur = if (node.jumpHost.mode == JumpMode.SERVER) {
                node.jumpHost.serverId.trim().ifEmpty { null }
            } else {
                null
            }
        }
        return false
    }
}
