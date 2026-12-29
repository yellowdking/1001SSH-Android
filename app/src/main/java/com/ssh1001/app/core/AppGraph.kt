package com.ssh1001.app.core

import androidx.lifecycle.ViewModel
import com.ssh1001.app.Ssh1001App
import com.ssh1001.app.core.security.AndroidKeystoreMasterKeyProvider
import com.ssh1001.app.core.security.DeviceKeyStore
import com.ssh1001.app.core.security.LegacyGsvaCodec
import com.ssh1001.app.core.security.LegacyGsvaMigrator
import com.ssh1001.app.core.security.MasterKeyProvider
import com.ssh1001.app.features.batch.BatchStore
import com.ssh1001.app.features.diagnostics.DiagnosticsStore
import com.ssh1001.app.features.hosts.HostsStore
import com.ssh1001.app.features.keys.KeysStore
import com.ssh1001.app.features.lock.LockStore
import com.ssh1001.app.features.ops.OpsStore
import com.ssh1001.app.features.settings.SettingsNavSummary
import com.ssh1001.app.features.settings.SettingsStore
import com.ssh1001.app.features.sftp.SftpStore
import com.ssh1001.app.features.snapshots.SnapshotsStore
import com.ssh1001.app.features.sync.SyncStore
import com.ssh1001.app.features.terminal.SshKeepAliveService
import com.ssh1001.app.features.terminal.TerminalStore
import com.ssh1001.app.features.tools.ToolsStore
import com.ssh1001.app.features.tunnels.TunnelsStore
import com.ssh1001.app.shared.Toaster
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/**
 * Process-wide holder of the vertical-slice stores and lifecycle handoff (`setSuspended`).
 *
 * Served to [com.ssh1001.app.MainActivity] as a [ViewModel], while its lifetime is anchored to
 * [Ssh1001App] so configuration changes or Activity recreation never interrupt SSH sessions or
 * the Go core event pump.
 */
class AppGraph(private val app: Ssh1001App) : ViewModel() {
    private val scope = app.appScope

    val core: CoreBridgeClient = app.core
    val toaster: Toaster = Toaster()
    val localPrefs: LocalPrefs = app.localPrefs
    val masterKeyProvider: MasterKeyProvider = AndroidKeystoreMasterKeyProvider()

    private val deviceKeyStore = DeviceKeyStore(File(app.filesDir, DeviceKeyStore.FILE_NAME), masterKeyProvider)
    private val migrator = LegacyGsvaMigrator(app.filesDir, LegacyGsvaCodec(masterKeyProvider), localPrefs)
    private val initConfigProvider = AndroidCoreInitConfigProvider(app, deviceKeyStore)

    val lock = LockStore(core, scope, toaster, localPrefs, migrator, initConfigProvider, masterKeyProvider)
    val settings = SettingsStore(core, scope, toaster, localPrefs)
    val hosts = HostsStore(core, scope, toaster)
    val keys = KeysStore(core, scope, toaster)
    val tools = ToolsStore(core, scope, toaster)
    val tunnels = TunnelsStore(core, scope, toaster)
    val ops = OpsStore(core, scope, toaster)
    val batch = BatchStore(core, scope, toaster)
    val snapshots = SnapshotsStore(core, scope, toaster)
    val sync = SyncStore(core, scope, toaster)
    val diagnostics = DiagnosticsStore(core, scope, toaster)

    val terminal = TerminalStore(
        core = core,
        scope = scope,
        toaster = toaster,
        appSettings = settings.appSettings,
        localSettings = settings.localSettings,
        keepAlive = { sessionCount ->
            SshKeepAliveService.update(app, sessionCount, tunnels.runningCount.value)
        }
    )

    val sftp = SftpStore(
        appContext = app,
        core = core,
        scope = scope,
        toaster = toaster,
        activeSessionIds = terminal.sessionIdsFlow()
    )

    private val vaultAware: List<VaultAware> =
        listOf(settings, hosts, keys, tools, tunnels, ops, batch, snapshots, sync, terminal, sftp)

    val activeSessionCount: StateFlow<Int> = terminal.activeSessionCount

    val activeSessionId: StateFlow<String?> = terminal.state
        .map { it.activeSessionId }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    val navSummary: StateFlow<SettingsNavSummary> = combine(tools.state, sync.state, tunnels.state) { t, s, tn ->
        SettingsNavSummary(
            shortcutCount = t.shortcuts.size,
            templateCount = t.templates.size,
            historyCount = t.history.size,
            tunnelCount = tn.tunnels.size,
            runningTunnelCount = tn.tunnels.count { it.status == TunnelStatusValue.RUNNING },
            relayMode = s.relay.mode,
            inboxCount = s.inboxItems.size
        )
    }.stateIn(scope, SharingStarted.Eagerly, SettingsNavSummary())

    @Volatile
    private var appStarted = false
    private val suspendRequests = Channel<Boolean>(Channel.CONFLATED)

    private fun requestSuspended(suspended: Boolean) {
        suspendRequests.trySend(suspended)
    }

    init {
        app.terminalDisconnectAll = {
            terminal.disconnectAll()
            tunnels.stopAll()
        }
        keys.onMutated = {
            hosts.refresh()
            hosts.loadSshCache()
            settings.loadSshCache()
        }
        hosts.onMutated = {
            tunnels.refresh()
            keys.refresh()
            snapshots.refresh()
        }
        sync.onDataImported = {
            hosts.refresh()
            keys.refresh()
            tools.refresh()
            tunnels.refresh()
            snapshots.refresh()
            settings.refresh()
        }
        snapshots.onRestored = {
            hosts.refresh()
            keys.refresh()
            tools.refresh()
            tunnels.refresh()
            settings.refresh()
            sync.onVaultUnlocked()
        }
        settings.onWebdavRestored = {
            hosts.refresh()
            keys.refresh()
            tools.refresh()
            tunnels.refresh()
            snapshots.refresh()
            settings.refresh()
            sync.onVaultUnlocked()
        }

        // Propagate lock transitions to every slice store.
        scope.launch {
            var wasUnlocked = false
            lock.state
                .map { it.initialized && !it.locked }
                .distinctUntilChanged()
                .collect { unlocked ->
                    if (unlocked) {
                        wasUnlocked = true
                        vaultAware.forEach { it.onVaultUnlocked() }
                    } else if (wasUnlocked) {
                        wasUnlocked = false
                        vaultAware.forEach { it.onVaultLocked() }
                    }
                }
        }

        scope.launch(Dispatchers.IO) {
            for (suspended in suspendRequests) {
                core.setSuspended(suspended)
            }
        }

        // Keep SshKeepAliveService running and Go core unsuspended while any SSH session or tunnel is active.
        scope.launch {
            combine(activeSessionCount, tunnels.runningCount) { sessions, runningTunnels ->
                sessions to runningTunnels
            }.distinctUntilChanged().collect { (sessions, runningTunnels) ->
                SshKeepAliveService.update(app, sessions, runningTunnels)
                if (!appStarted && sessions == 0 && runningTunnels == 0) {
                    requestSuspended(true)
                }
            }
        }

        lock.start()
    }

    fun onAppStart() {
        appStarted = true
        requestSuspended(false)
        sync.onAppForeground()
    }

    fun onAppStop() {
        appStarted = false
        sync.onAppBackground()
        // Keep SSH TCP keepalives & port-forwarding tunnels running while active.
        if (activeSessionCount.value == 0 && tunnels.runningCount.value == 0) {
            requestSuspended(true)
        }
    }
}
