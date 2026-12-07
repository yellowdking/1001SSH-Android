package com.gravityssh.app

import android.app.Application
import android.content.Context
import com.gravityssh.app.core.AppGraph
import com.gravityssh.app.core.CoreBridgeClient
import com.gravityssh.app.core.GomobileCoreBridgeClient
import com.gravityssh.app.core.LocalPrefs
import com.gravityssh.app.core.SharedPrefsKeyValueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class GravitySshApp : Application() {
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
        private const val LOCAL_PREFS = "gravityssh_local_settings"

        fun from(context: Context): GravitySshApp = context.applicationContext as GravitySshApp
    }
}
