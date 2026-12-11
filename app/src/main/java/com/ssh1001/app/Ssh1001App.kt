package com.ssh1001.app

import android.app.Application
import android.content.Context
import com.ssh1001.app.core.AppGraph
import com.ssh1001.app.core.CoreBridgeClient
import com.ssh1001.app.core.GomobileCoreBridgeClient
import com.ssh1001.app.core.LocalPrefs
import com.ssh1001.app.core.SharedPrefsKeyValueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class Ssh1001App : Application() {
    /** Process-wide scope: slice stores (and the Go core event pump) must outlive the Activity. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var core: CoreBridgeClient
        private set
    lateinit var localPrefs: LocalPrefs
        private set

    /** Set by the terminal slice; used by the keep-alive notification's "disconnect all" action. */
    @Volatile
    var terminalDisconnectAll: (() -> Unit)? = null

    /** Process-wide slice graph (created on first access, never recreated with the Activity). */
    val graph: AppGraph by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        core = GomobileCoreBridgeClient()
        localPrefs = LocalPrefs(SharedPrefsKeyValueStore(getSharedPreferences(LOCAL_PREFS, MODE_PRIVATE)))
    }

    companion object {
        private const val LOCAL_PREFS = "ssh1001_local_settings"

        fun from(context: Context): Ssh1001App = context.applicationContext as Ssh1001App
    }
}
