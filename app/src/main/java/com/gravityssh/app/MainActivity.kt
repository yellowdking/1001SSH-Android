package com.gravityssh.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.gravityssh.app.core.AppGraph
import com.gravityssh.app.shared.navigation.GravitySshRoot
import com.gravityssh.app.shared.theme.AgSkin
import com.gravityssh.app.shared.theme.AgThemeState
import com.gravityssh.app.shared.theme.GravitySshTheme
import com.gravityssh.app.shared.theme.palette
import androidx.compose.ui.graphics.toArgb

class MainActivity : FragmentActivity() {

    private lateinit var graph: AppGraph
    private var backgroundedAtElapsedMs: Long = 0L

    private val notificationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional notification permission for SSH keepalive service */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        backgroundedAtElapsedMs = savedInstanceState?.getLong(KEY_BACKGROUNDED_AT_ELAPSED_MS, 0L) ?: 0L
        val app = GravitySshApp.from(this)
        val initialSkin = AgSkin.fromId(app.localPrefs.settings.value.theme)
        AgThemeState.currentSkin = initialSkin
        val initialPalette = initialSkin.palette()
        val initStatusBg = if (initialSkin.isGlass) android.graphics.Color.TRANSPARENT else initialPalette.bg.toArgb()
        val initNavBg = if (initialSkin.isGlass) android.graphics.Color.TRANSPARENT else initialPalette.surface.toArgb()
        enableEdgeToEdge(
            statusBarStyle = if (initialSkin.isLight) {
                SystemBarStyle.light(initStatusBg, initialPalette.border.toArgb())
            } else {
                SystemBarStyle.dark(initStatusBg)
            },
            navigationBarStyle = if (initialSkin.isLight) {
                SystemBarStyle.light(initNavBg, initialPalette.border.toArgb())
            } else {
                SystemBarStyle.dark(initNavBg)
            }
        )
        requestNotificationPermissionOnceIfNeeded()

        graph = ViewModelProvider(this, GraphFactory(app))[AppGraph::class.java]

        setContent {
            GravitySshTheme {
                GravitySshRoot(graph = graph)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val bgAt = backgroundedAtElapsedMs
        backgroundedAtElapsedMs = 0L
        if (bgAt > 0L && graph.lock.shouldAutoLock(bgAt, SystemClock.elapsedRealtime())) {
            // UI locks synchronously (no plaintext frame); the core lock RPC follows asynchronously.
            graph.lock.lockNow()
        }
        graph.onAppStart()
    }

    override fun onStop() {
        if (!isChangingConfigurations) {
            graph.onAppStop()
            backgroundedAtElapsedMs = SystemClock.elapsedRealtime()
        }
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!isChangingConfigurations && backgroundedAtElapsedMs > 0L) {
            outState.putLong(KEY_BACKGROUNDED_AT_ELAPSED_MS, backgroundedAtElapsedMs)
        }
    }

    private fun requestNotificationPermissionOnceIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (granted) return
            val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_NOTIF_PERM_ASKED, false)) {
                prefs.edit().putBoolean(KEY_NOTIF_PERM_ASKED, true).apply()
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    /** Hands out the process-wide [AppGraph] so Activity recreation never re-initialises the Go core. */
    private class GraphFactory(private val app: GravitySshApp) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = app.graph as T
    }

    companion object {
        private const val PREFS_NAME = "gravityssh_prefs"
        private const val KEY_NOTIF_PERM_ASKED = "post_notifications_requested"
        private const val KEY_BACKGROUNDED_AT_ELAPSED_MS = "backgrounded_at_elapsed_ms"
    }
}
