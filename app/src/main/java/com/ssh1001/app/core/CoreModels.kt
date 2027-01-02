package com.ssh1001.app.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// Wire models mirroring github.com/yellowdking/1001SSH/core/models (JSON shapes 1:1).
// Go time.Time values arrive as RFC3339 strings; nil slices may arrive as null (coerced to empty).

object AuthType {
    const val PASSWORD = "password"
    const val KEY = "key"
    const val BOTH = "both"
}

object ProxyType {
    const val NONE = "none"
    const val SOCKS5 = "socks5"
    const val HTTP = "http"
}

object JumpMode {
    const val NONE = "none"
    const val SERVER = "server"
    const val CUSTOM = "custom"
}

object SessionStatus {
    const val CONNECTING = "connecting"
    const val CONNECTED = "connected"
    const val DISCONNECTED = "disconnected"
    const val ERROR = "error"
}

@Serializable
data class VaultLockState(
    val locked: Boolean = false,
    val hasPassword: Boolean = false,
    val vaultPath: String = "",
    val schemaVersion: Int = 0
)

@Serializable
data class WebDAVSyncSaveRequest(
    val enabled: Boolean = false,
    val url: String = "",
    val keepExistingUrl: Boolean = false,
    val username: String = "",
    val keepExistingUsername: Boolean = false,
    val password: String = "",
    val keepExistingPassword: Boolean = false,
    val syncPassword: String = "",
    val keepExistingSyncPassword: Boolean = false,
    val insecureSkipVerify: Boolean = false
)

@Serializable
data class WebDAVSyncView(
    val configured: Boolean = false,
    val enabled: Boolean = false,
    val hasUrl: Boolean = false,
    val hasUsername: Boolean = false,
    val hasPassword: Boolean = false,
    val hasSyncPassword: Boolean = false,
    val insecureSkipVerify: Boolean = false,
    val lastSyncAt: String = "",
    val syncing: Boolean = false,
    val lastError: String = ""
)

@Serializable
data class WebDAVTestResult(
    val ok: Boolean = false,
    val latencyMs: Long = 0,
    val remoteExists: Boolean = false,
    val message: String = ""
)

@Serializable
data class WebDAVRestoreResult(
    val serverCount: Int = 0,
    val keyCount: Int = 0,
    val shortcutCount: Int = 0,
    val templateCount: Int = 0,
    val tunnelCount: Int = 0,
    val syncedAt: String = ""
)

// ---- Hosts ----

@Serializable
data class ProxyView(
    val type: String = ProxyType.NONE,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val hasPassword: Boolean = false
)

@Serializable
data class JumpHostView(
    val mode: String = JumpMode.NONE,
    val serverId: String = "",
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val authType: String = "",
    val hasPassword: Boolean = false,
    val sshKeyId: String = "",
    val useMainProxy: Boolean = false
)

@Serializable
data class ServerView(
    val id: String = "",
    val name: String = "",
    val group: String = "",
    val color: String = "",
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val authType: String = AuthType.PASSWORD,
    val hasPassword: Boolean = false,
    val sshKeyId: String = "",
    val proxy: ProxyView = ProxyView(),
    val jumpHost: JumpHostView = JumpHostView(),
    val timeoutSeconds: Int = 15,
    val keepAliveSeconds: Int = 30,
    val defaultRemotePath: String = "",
    val startupCommand: String = "",
    val tmuxAutoAttach: Boolean = false,
    val tmuxSessionName: String = "",
    val notes: String = "",
    val createdAt: String = "",
    val updatedAt: String = "",
    val lastConnectedAt: String? = null,
    val detectedOs: String = ""
)

@Serializable
data class HostOSEvent(
    val serverId: String = "",
    val osId: String = ""
)

@Serializable
data class ProxySaveReq(
    val type: String = ProxyType.NONE,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = "",
    val keepExistingPassword: Boolean = false
)

@Serializable
data class JumpSaveReq(
    val mode: String = JumpMode.NONE,
    val serverId: String = "",
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val authType: String = AuthType.PASSWORD,
    val password: String = "",
    val keepExistingPassword: Boolean = false,
    val sshKeyId: String = "",
    val useMainProxy: Boolean = false
)

@Serializable
data class ServerSaveRequest(
    val id: String = "",
    val name: String = "",
    val group: String = "",
    val color: String = "",
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val authType: String = AuthType.PASSWORD,
    val password: String = "",
    val keepExistingPassword: Boolean = false,
    val sshKeyId: String = "",
    val proxy: ProxySaveReq = ProxySaveReq(),
    val jumpHost: JumpSaveReq = JumpSaveReq(),
    val timeoutSeconds: Int = 15,
    val keepAliveSeconds: Int = 30,
    val defaultRemotePath: String = "",
    val startupCommand: String = "",
    val tmuxAutoAttach: Boolean = false,
    val tmuxSessionName: String = "",
    val notes: String = ""
)

@Serializable
data class SSHCacheEntry(
    val id: String = "",
    val hostPort: String = "",
    val host: String = "",
    val port: Int = 0,
    val keyType: String = "",
    val algorithm: String = "",
    val fingerprint: String = ""
)

@Serializable
data class SSHCacheInfo(
    val path: String = "",
    val count: Int = 0,
    val entries: List<SSHCacheEntry> = emptyList(),
    val knownHostsPath: String = "",
    val knownHostCount: Int = 0,
    val dirCacheCount: Int = 0
)

@Serializable
data class SSHCacheClearResult(
    val removed: Int = 0,
    val removedKnownHosts: Int = 0,
    val clearedDirCaches: Int = 0,
    val path: String = "",
    val knownHostsPath: String = ""
)

// ---- Keys / tools ----

@Serializable
data class SSHKeyMeta(
    val id: String = "",
    val name: String = "",
    val keyType: String = "",
    val fingerprint: String = "",
    val publicKey: String = "",
    val hasPassphrase: Boolean = false,
    val comment: String = "",
    val usageCount: Int = 0,
    val createdAt: String = ""
)

@Serializable
data class KeyDeployResult(
    val serverId: String = "",
    val serverName: String = "",
    val ok: Boolean = false,
    val message: String = ""
)

@Serializable
data class CommandRecord(
    val id: String = "",
    val command: String = "",
    val serverId: String = "",
    val serverName: String = "",
    val sessionId: String = "",
    val executedAt: String = ""
)

@Serializable
data class CommandShortcut(
    val id: String = "",
    val name: String = "",
    val command: String = "",
    val description: String = "",
    val category: String = "",
    val autoExecute: Boolean = false,
    val pinned: Boolean = false,
    val useCount: Int = 0,
    val createdAt: String = "",
    val updatedAt: String = ""
)

@Serializable
data class BuiltinTemplate(
    val id: String = "",
    val presetId: String = "",
    val name: String = "",
    val category: String = "",
    val description: String = "",
    val safetyNote: String = "",
    val command: String = ""
)

@Serializable
data class PresetLoadResult(
    val added: Int = 0,
    val skipped: Int = 0,
    val templates: List<BuiltinTemplate> = emptyList()
)

@Serializable
data class CompletionItem(
    val command: String = "",
    val description: String = "",
    val category: String = "",
    val source: String = "",
    val insertText: String = "",
    val score: Int = 0
)

// ---- Settings / updates ----

@Serializable
data class AppSettings(
    val theme: String = "obsidian",
    val autocompleteEnabled: Boolean = true,
    val autocompleteFromHistory: Boolean = true,
    val autoOpenSftp: Boolean = true,
    val terminalFontFamily: String = "monospace",
    val terminalFontSize: Int = 14,
    val defaultKeepAliveSeconds: Int = 30,
    val maxHistoryEntries: Int = 2000,
    val recordCommands: Boolean = true,
    val monitorBarEnabled: Boolean = true,
    val autoHealthCheck: Boolean = true,
    val sftpFollowTerminal: Boolean = true,
    val pasteGuardEnabled: Boolean = true,
    val keywordHighlightEnabled: Boolean = true,
    val autoSwitchEnglishIme: Boolean = false,
    val checkUpdatesOnStartup: Boolean = true,
    val syncRelayUrl: String = "",
    val scrollbackLines: Int = 5000,
    val autoLockMinutes: Int = 0,
    val appProxyEnabled: Boolean = false,
    val appProxyType: String = "http",
    val appProxyHost: String = "",
    val appProxyPort: Int = 0,
    val appProxyUsername: String = "",
    val appProxyPassword: String = ""
)

@Serializable
data class ProxyConfig(
    val type: String = ProxyType.HTTP,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = ""
)

@Serializable
data class ProxyTestResult(
    val ok: Boolean = false,
    val latencyMs: Long = 0,
    val message: String = ""
)

@Serializable
data class UpdateCheckResult(
    val currentVersion: String = "",
    val latestVersion: String = "",
    val hasUpdate: Boolean = false,
    val releaseUrl: String = "",
    val downloadUrl: String = "",
    val releaseNotes: String = "",
    val publishedAt: String = ""
)

// ---- Diagnostics ----

@Serializable
data class DiagnosticEntry(
    val seq: Long = 0,
    val timestamp: String = "",
    val level: String = "",
    val domain: String = "",
    val stage: String = "",
    val code: String = "",
    val durationMs: Long = 0,
    val source: String = "",
    val detail: String = ""
)

@Serializable
data class DiagnosticSummary(
    val totalRecorded: Long = 0,
    val errorCount: Int = 0,
    val entries: List<DiagnosticEntry> = emptyList()
)

// ---- Terminal / SFTP ----

@Serializable
data class SessionInfo(
    val sessionId: String = "",
    val serverId: String = "",
    val serverName: String = "",
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val status: String = SessionStatus.CONNECTING,
    val sftpReady: Boolean = false,
    val homeDir: String = "",
    val error: String = "",
    val viaSummary: String = "",
    val createdAt: String = ""
)

@Serializable
data class HostMetrics(
    val sessionId: String = "",
    val supported: Boolean = false,
    val latencyMs: Long = 0,
    val cpuPercent: Double = 0.0,
    val memUsedMb: Long = 0,
    val memTotalMb: Long = 0,
    val memPercent: Double = 0.0,
    val diskMount: String = "",
    val diskPercent: Double = 0.0,
    val netRxKbps: Double = 0.0,
    val netTxKbps: Double = 0.0,
    val load1: Double = 0.0,
    val cores: Int = 0,
    val hasGpu: Boolean = false,
    val gpuUtil: Double = 0.0,
    val gpuName: String = "",
    val updatedAt: String = ""
)

@Serializable
data class SFTPFileEntry(
    val name: String = "",
    val path: String = "",
    val isDir: Boolean = false,
    val isSymlink: Boolean = false,
    val size: Long = 0,
    val mode: String = "",
    val modTime: String = ""
)

@Serializable
data class SFTPListResult(
    val path: String = "",
    val parent: String = "",
    val entries: List<SFTPFileEntry> = emptyList()
)

@Serializable
data class RemoteFileContent(
    val path: String = "",
    val content: String = "",
    val size: Long = 0
)

@Serializable
data class TransferProgress(
    val transferId: String = "",
    val sessionId: String = "",
    val direction: String = "",
    val fileName: String = "",
    val remotePath: String = "",
    val localPath: String = "",
    val transferred: Long = 0,
    val total: Long = 0,
    val percent: Int = 0,
    val status: String = "",
    val error: String = ""
)

// ---- Sync ----

@Serializable
data class SyncRelayStatus(
    val mode: String = "disabled",
    val officialUnlocked: Boolean = false,
    val endpoint: String = "",
    val redactedUri: String = "",
    val relayId: String = "",
    val tlsMode: String = "",
    val spkiPinShort: String = "",
    val certExpiresAt: String = "",
    val certRotateRecommended: Boolean = false
)

@Serializable
data class SyncPairedDevice(
    val deviceId: String = "",
    val label: String = "",
    val platform: String = "",
    val relayId: String = "",
    val issuedAt: Long = 0,
    val pairedAt: Long = 0
)

@Serializable
data class SyncOverview(
    val localDeviceId: String = "",
    val localDeviceLabel: String = "",
    val relay: SyncRelayStatus = SyncRelayStatus(),
    val pairedDevices: List<SyncPairedDevice> = emptyList(),
    val serverCount: Int = 0,
    val keyCount: Int = 0,
    val shortcutCount: Int = 0,
    val templateCount: Int = 0,
    val tunnelCount: Int = 0
)

@Serializable
data class SyncPingInfo(
    val rttMs: Long = 0,
    val profile: String = "",
    val spoolMode: String = "",
    val clockOffsetSec: Long = 0,
    val certExpiresAt: String = "",
    val certRotateRecommended: Boolean = false
)

@Serializable
data class SyncInboxItem(
    val itemId: String = "",
    val msgId: String = "",
    val senderDeviceId: String = "",
    val senderLabel: String = "",
    val senderPlatform: String = "",
    val createdAt: Long = 0,
    val expiresAt: Long = 0,
    val totalBytes: Long = 0,
    val serverCount: Int = 0,
    val keyCount: Int = 0,
    val shortcutCount: Int = 0,
    val templateCount: Int = 0,
    val tunnelCount: Int = 0,
    val pairingBroken: Boolean = false,
    val errorMessage: String = ""
)

@Serializable
data class SyncDirectSendResult(
    val status: String = "",
    val msgId: String = "",
    val sessionId: String = "",
    val pairUri: String = "",
    val roomCode: String = "",
    val expiresAt: String = "",
    val message: String = ""
)

@Serializable
data class SyncFlowSession(
    val sessionId: String = "",
    val purpose: String = "",
    val role: String = "",
    val mode: Int = 0,
    val state: String = "",
    val pairUri: String = "",
    val roomCode: String = "",
    val expiresAt: String = "",
    val serverCount: Int = 0,
    val keyCount: Int = 0,
    val shortcutCount: Int = 0,
    val templateCount: Int = 0,
    val tunnelCount: Int = 0
)

@Serializable
data class SyncReceivePreview(
    val previewId: String = "",
    val schemaVersion: Int = 0,
    val exportedAt: String = "",
    val sourcePlatform: String = "",
    val sourceDevice: String = "",
    val serverCount: Int = 0,
    val keyCount: Int = 0,
    val shortcutCount: Int = 0,
    val templateCount: Int = 0,
    val tunnelCount: Int = 0
)

@Serializable
data class SyncFlowStatus(
    val sessionId: String = "",
    val purpose: String = "",
    val role: String = "",
    val mode: Int = 0,
    val state: String = "",
    val pairUri: String = "",
    val roomCode: String = "",
    val expiresAt: String = "",
    val sas: String = "",
    val sasAttemptsRemaining: Int = 0,
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val pairedDevice: SyncPairedDevice? = null,
    val preview: SyncReceivePreview? = null,
    val message: String = ""
)

@Serializable
data class SyncImportSummary(
    val mode: String = "",
    val serversAdded: Int = 0,
    val serversUpdated: Int = 0,
    val keysAdded: Int = 0,
    val keysUpdated: Int = 0,
    val shortcutsAdded: Int = 0,
    val shortcutsUpdated: Int = 0,
    val templatesAdded: Int = 0,
    val templatesUpdated: Int = 0,
    val tunnelsAdded: Int = 0,
    val tunnelsUpdated: Int = 0
)

// ---- v2.2.0: Tunnels, Ops, Batch, Latency, Peer SFTP, Snapshots ----

object TunnelMode {
    const val LOCAL = "local"
    const val REMOTE = "remote"
    const val DYNAMIC = "dynamic"
}

object TunnelStatusValue {
    const val STOPPED = "stopped"
    const val RUNNING = "running"
    const val ERROR = "error"
}

@Serializable
data class TunnelRule(
    val id: String = "",
    val serverId: String = "",
    val name: String = "",
    val mode: String = TunnelMode.LOCAL,
    val bindHost: String = "127.0.0.1",
    val listenPort: Int = 0,
    val targetHost: String = "",
    val targetPort: Int = 0,
    val autoStart: Boolean = false,
    val createdAt: String = "",
    val updatedAt: String = ""
)

@Serializable
data class TunnelView(
    val id: String = "",
    val serverId: String = "",
    val name: String = "",
    val mode: String = TunnelMode.LOCAL,
    val bindHost: String = "127.0.0.1",
    val listenPort: Int = 0,
    val targetHost: String = "",
    val targetPort: Int = 0,
    val autoStart: Boolean = false,
    val createdAt: String = "",
    val updatedAt: String = "",
    val serverName: String = "",
    val status: String = TunnelStatusValue.STOPPED,
    val listenAddr: String = "",
    val targetAddr: String = "",
    val activeConns: Int = 0,
    val bytesTx: Long = 0,
    val bytesRx: Long = 0,
    val lastError: String = ""
) {
    fun toRule(): TunnelRule = TunnelRule(
        id = id,
        serverId = serverId,
        name = name,
        mode = mode,
        bindHost = bindHost,
        listenPort = listenPort,
        targetHost = targetHost,
        targetPort = targetPort,
        autoStart = autoStart,
        createdAt = createdAt,
        updatedAt = updatedAt
    )
}

@Serializable
data class ListeningPortItem(
    val proto: String = "",
    val localAddr: String = "",
    val port: Int = 0,
    val pid: Int = 0,
    val process: String = ""
)

@Serializable
data class ProcessItem(
    val pid: Int = 0,
    val user: String = "",
    val cpuPercent: Double = 0.0,
    val memPercent: Double = 0.0,
    val command: String = ""
)

@Serializable
data class DockerContainerItem(
    val id: String = "",
    val name: String = "",
    val image: String = "",
    val state: String = "",
    val status: String = "",
    val ports: String = "",
    val imageId: String = "",
    val imageCreated: String = "",
    val repoDigests: List<String> = emptyList(),
    val composeDir: String = "",
    val composeService: String = "",
    val imageStale: Boolean = false
)

@Serializable
data class DockerContainerUpdateStatus(
    val containerId: String = "",
    val containerName: String = "",
    val image: String = "",
    val composeDir: String = "",
    val composeService: String = "",
    val localImageId: String = "",
    val localCreated: String = "",
    val remoteDigest: String = "",
    val remoteCreated: String = "",
    val hasUpdate: Boolean = false,
    val localTagNewer: Boolean = false,
    val checkError: String = ""
)

@Serializable
data class DockerUpdateSummary(
    val sessionId: String = "",
    val serverId: String = "",
    val dockerAvailable: Boolean = false,
    val totalChecked: Int = 0,
    val updatableCount: Int = 0,
    val checkedAt: String = "",
    val items: List<DockerContainerUpdateStatus> = emptyList()
)

@Serializable
data class OpsSnapshot(
    val ports: List<ListeningPortItem> = emptyList(),
    val processes: List<ProcessItem> = emptyList(),
    val containers: List<DockerContainerItem> = emptyList(),
    val dockerAvailable: Boolean = false,
    val collectedAt: String = ""
)

@Serializable
data class BatchExecRequest(
    val serverIds: List<String> = emptyList(),
    val group: String = "",
    val command: String = "",
    val timeoutSec: Int = 0
)

@Serializable
data class BatchExecResult(
    val serverId: String = "",
    val serverName: String = "",
    val host: String = "",
    val ok: Boolean = false,
    val exitCode: Int = 0,
    val durationMs: Long = 0,
    val output: String = "",
    val error: String = ""
)

@Serializable
data class ServerLatencyResult(
    val serverId: String = "",
    val reachable: Boolean = false,
    val latencyMs: Long = 0,
    val checkedAt: String = "",
    val error: String = ""
)

@Serializable
data class SFTPPeerTransferRequest(
    val srcSessionId: String = "",
    val srcServerId: String = "",
    val srcPaths: List<String> = emptyList(),
    val dstSessionId: String = "",
    val dstServerId: String = "",
    val dstDir: String = "",
    val deleteSource: Boolean = false
)

@Serializable
data class SFTPPeerTransferResult(
    val filesTransferred: Int = 0,
    val bytesTransferred: Long = 0,
    val dstDir: String = "",
    val moved: Boolean = false,
    val sourceDeleteWarn: String = "",
    val transferMode: String = ""
)

@Serializable
data class VaultSnapshotInfo(
    val id: String = "",
    val createdAt: String = "",
    val reason: String = "",
    val sizeBytes: Long = 0,
    val serverCount: Int = 0,
    val keyCount: Int = 0,
    val shortcutCount: Int = 0,
    val templateCount: Int = 0,
    val tunnelCount: Int = 0
)

// ---- v2.3.0: Setip Regional Access Control & Compose Update Watcher ----

object SetipRunMode {
    const val LOCAL = "local"
    const val SERVER = "server"
}

@Serializable
data class SetipProvinceInfo(
    val index: Int = 0,
    val code: String = "",
    val name: String = "",
    val short: String = ""
)

@Serializable
data class SetipComboPreset(
    val id: String = "",
    val name: String = "",
    val regions: List<String> = emptyList(),
    val comboKey: String = "",
    val updatedAt: String = ""
)

@Serializable
data class SetipRuleSpec(
    val ports: String = "",
    val regions: String = "",
    val enabled: Boolean = true,
    val label: String = ""
)

@Serializable
data class SetipPortForwardSpec(
    val listenPort: String = "",
    val targetHost: String = "",
    val targetPort: String = "",
    val proto: String = "tcp",
    val geoip: String = "",
    val label: String = "",
    val enabled: Boolean = true
)

@Serializable
data class SetipServerConfig(
    val serverId: String = "",
    val mode: String = SetipRunMode.LOCAL,
    val mirror: String = "",
    val rules: List<SetipRuleSpec> = emptyList(),
    val forwards: List<SetipPortForwardSpec> = emptyList(),
    val whitelistV4: String = "",
    val whitelistV6: String = "",
    val enableNpm: Boolean = false,
    val npmGroups: List<String> = emptyList(),
    val npmCfRealIp: Boolean = false,
    val lastPushedListAt: String = "",
    val lastPushedScriptVersion: String = "",
    val lastAppliedAt: String = ""
)

@Serializable
data class SetipListCacheStatus(
    val ready: Boolean = false,
    val updatedAt: String = "",
    val scriptVersion: String = "",
    val scriptSha256: String = "",
    val fileCount: Int = 0,
    val comboCount: Int = 0,
    val totalBytes: Long = 0,
    val combos: List<SetipComboPreset> = emptyList(),
    val provinces: List<SetipProvinceInfo> = emptyList()
)

@Serializable
data class SetipInspectResult(
    val serverId: String = "",
    val installed: Boolean = false,
    val version: String = "",
    val localScriptVersion: String = "",
    val needsScriptUpgrade: Boolean = false,
    val legacyDetected: Boolean = false,
    val hasResiduals: Boolean = false,
    val arch: String = "",
    val unconfirmed: Boolean = false,
    val mode: String = SetipRunMode.LOCAL,
    val mirror: String = "",
    val paused: Boolean = false,
    val enableCron: Boolean = false,
    val rules: List<SetipRuleSpec> = emptyList(),
    val forwards: List<SetipPortForwardSpec> = emptyList(),
    val whitelistV4: String = "",
    val whitelistV6: String = "",
    val enableNpm: Boolean = false,
    val npmGroups: List<String> = emptyList(),
    val npmCfRealIp: Boolean = false,
    val cacheFileCount: Int = 0,
    val serverListUpdatedAt: String = "",
    val localListUpdatedAt: String = "",
    val needsListPush: Boolean = false
)

@Serializable
data class SetipSyncPromptEvent(
    val sessionId: String = "",
    val serverId: String = "",
    val serverName: String = "",
    val serverListAt: String = "",
    val localListAt: String = "",
    val serverScriptVersion: String = "",
    val localScriptVersion: String = "",
    val needsScriptUpgrade: Boolean = false,
    val needsListRefresh: Boolean = false
)

// ---- v2.5.0: Session Reverse Proxy, System Update & Proxy Download ----

@Serializable
data class RemoteProxyStatus(
    val sessionId: String = "",
    val enabled: Boolean = false,
    val listenPort: Int = 0,
    val httpProxyUrl: String = "",
    val socksProxyUrl: String = "",
    val viaAppProxy: Boolean = false,
    val transport: String = "",
    val activeConns: Int = 0,
    val bytesTransferred: Long = 0
)

@Serializable
data class ProxyDownloadRequest(
    val sessionId: String = "",
    val url: String = "",
    val destPath: String = "",
    val executeInTerminal: Boolean = false,
    val scriptArgs: String = ""
)

@Serializable
data class ProxyDownloadResult(
    val sessionId: String = "",
    val url: String = "",
    val savedPath: String = "",
    val bytesWritten: Long = 0,
    val executed: Boolean = false
)

@Serializable
data class ProxyDownloadProgressEvent(
    val sessionId: String = "",
    val url: String = "",
    val destPath: String = "",
    val bytesRead: Long = 0,
    val totalBytes: Long = 0,
    val percent: Int = 0,
    val message: String = "",
    val done: Boolean = false,
    val error: String = ""
)

@Serializable
data class ComposeImageUpdateItem(
    val service: String = "",
    val image: String = "",
    val localDigest: String = "",
    val remoteDigest: String = "",
    val localCreated: String = "",
    val remoteCreated: String = "",
    val hasUpdate: Boolean = false
)

@Serializable
data class ComposeUpdatePrompt(
    val sessionId: String = "",
    val serverId: String = "",
    val dir: String = "",
    val composeFile: String = "",
    val images: List<ComposeImageUpdateItem> = emptyList(),
    val checkedAt: String = ""
)

@Serializable
data class ComposeUpdateProgressEvent(
    val sessionId: String = "",
    val dir: String = "",
    val mode: String = "",
    val stage: String = "",
    val percent: Int = 0,
    val message: String = "",
    val done: Boolean = false,
    val error: String = "",
    val warning: String = ""
)

// ---- Server Health Check ----

@Serializable
data class HealthCheckItem(
    val id: String = "",
    val category: String = "",
    val title: String = "",
    val statusText: String = "",
    val severity: String = "ok",
    val actionable: Boolean = false,
    val actionId: String = "",
    val actionLabel: String = "",
    val riskTier: String = "",
    val defaultChecked: Boolean = false,
    val reclaimBytes: Long = 0,
    val commandPreview: String = "",
    val detail: String = ""
)

@Serializable
data class ServerHealthReport(
    val sessionId: String = "",
    val serverId: String = "",
    val supported: Boolean = false,
    val osName: String = "",
    val osFamily: String = "",
    val kernel: String = "",
    val arch: String = "",
    val virt: String = "",
    val isContainer: Boolean = false,
    val isRoot: Boolean = false,
    val hasSudoNoPass: Boolean = false,
    val hasSystemd: Boolean = false,
    val memTotalMb: Long = 0,
    val swapTotalMb: Long = 0,
    val pkgIndexStale: Boolean = false,
    val pkgIndexAgeDays: Int = 0,
    val securityUpdates: Int = 0,
    val totalUpdates: Int = 0,
    val hasKernelUpdate: Boolean = false,
    val kernelUpdatePkg: String = "",
    val hasAuthorizedKeys: Boolean = false,
    val rebootRequired: Boolean = false,
    val issueCount: Int = 0,
    val actionableCount: Int = 0,
    val hasCritical: Boolean = false,
    val deepScanned: Boolean = false,
    val checkedAt: String = "",
    val durationMs: Long = 0,
    val items: List<HealthCheckItem> = emptyList()
)

@Serializable
data class HealthUpdatePreviewItem(
    val name: String = "",
    val security: Boolean = false,
    val kernel: Boolean = false,
    val highImpact: Boolean = false,
    val detail: String = ""
)

@Serializable
data class HealthUpdatePreview(
    val osFamily: String = "",
    val securityOnly: Boolean = false,
    val totalCount: Int = 0,
    val securityCount: Int = 0,
    val hasKernelUpdate: Boolean = false,
    val kernelPackages: List<String> = emptyList(),
    val highImpactNames: List<String> = emptyList(),
    val packages: List<HealthUpdatePreviewItem> = emptyList(),
    val commandPreview: String = ""
)

@Serializable
data class HealthActionProgressEvent(
    val sessionId: String = "",
    val actionId: String = "",
    val title: String = "",
    val status: String = "",
    val message: String = "",
    val output: String = "",
    val error: String = "",
    val done: Boolean = false
)

@Serializable
data class HealthActionResult(
    val actionId: String = "",
    val title: String = "",
    val ok: Boolean = false,
    val durationMs: Long = 0,
    val output: String = "",
    val error: String = ""
)

@Serializable
data class HealthOptimizeResult(
    val sessionId: String = "",
    val results: List<HealthActionResult> = emptyList(),
    val report: ServerHealthReport = ServerHealthReport()
)

// ---- Event stream ----

/** Raw element of the JSON array returned by WaitEvents (Go engine.CoreEventEnvelope). */
@Serializable
data class CoreEventEnvelope(
    val type: String = "",
    val sessionId: String = "",
    val path: String = "",
    val cwd: String = "",
    val dir: String = "",
    val dataB64: String = "",
    val session: SessionInfo? = null,
    val progress: TransferProgress? = null,
    val items: List<SyncInboxItem>? = null,
    val status: SyncFlowStatus? = null,
    val serverId: String? = null,
    val tunnel: TunnelView? = null,
    val setipPrompt: SetipSyncPromptEvent? = null,
    val composePrompt: ComposeUpdatePrompt? = null,
    val composeProgress: ComposeUpdateProgressEvent? = null,
    val dockerUpdate: DockerUpdateSummary? = null,
    val remoteProxy: RemoteProxyStatus? = null,
    val proxyDownload: ProxyDownloadProgressEvent? = null,
    val webdav: WebDAVSyncView? = null,
    val hostOs: HostOSEvent? = null,
    val data: JsonElement? = null
)

// ---- Legacy Android vault import (importLegacyVault RPC) ----

@Serializable
data class LegacyProxyConfig(
    val type: String = ProxyType.NONE,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = ""
)

@Serializable
data class LegacyJumpHostConfig(
    val mode: String = JumpMode.NONE,
    val serverId: String = "",
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val authType: String = AuthType.PASSWORD,
    val password: String = "",
    val sshKeyId: String = "",
    val useMainProxy: Boolean = false
)

/** models.ServerConfig (plaintext secrets) used only for legacy import. */
@Serializable
data class ServerConfig(
    val id: String = "",
    val name: String = "",
    val group: String = "",
    val color: String = "",
    val host: String = "",
    val port: Int = 22,
    val username: String = "",
    val authType: String = AuthType.PASSWORD,
    val password: String = "",
    val sshKeyId: String = "",
    val proxy: LegacyProxyConfig = LegacyProxyConfig(),
    val jumpHost: LegacyJumpHostConfig = LegacyJumpHostConfig(),
    val timeoutSeconds: Int = 15,
    val keepAliveSeconds: Int = 30,
    val defaultRemotePath: String = "",
    val startupCommand: String = "",
    val tmuxAutoAttach: Boolean = false,
    val tmuxSessionName: String = "",
    val notes: String = "",
    val createdAt: String = "",
    val updatedAt: String = "",
    val lastConnectedAt: String? = null
)

/** models.SSHKeyRecord (PEM + passphrase) used only for legacy import. */
@Serializable
data class SSHKeyRecord(
    val id: String = "",
    val name: String = "",
    val keyType: String = "",
    val fingerprint: String = "",
    val publicKey: String = "",
    val privateKeyPem: String = "",
    val passphrase: String = "",
    val comment: String = "",
    val createdAt: String = ""
)

typealias LegacyAndroidServer = ServerConfig

@Serializable
data class LegacyAndroidImportRequest(
    val servers: List<ServerConfig> = emptyList(),
    val sshKeys: List<SSHKeyRecord> = emptyList(),
    val shortcuts: List<CommandShortcut> = emptyList(),
    val templates: List<BuiltinTemplate> = emptyList(),
    val tunnels: List<TunnelRule> = emptyList(),
    val history: List<CommandRecord> = emptyList(),
    val settings: AppSettings? = null,
    /** models.VaultSyncState passthrough (masterSeedB64u, localLabel, devices, ...). */
    val sync: JsonElement? = null
)
