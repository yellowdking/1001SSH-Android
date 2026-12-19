package com.ssh1001.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.ssh1001.app.core.AppGraph
import com.ssh1001.app.shared.navigation.Ssh1001Root
import com.ssh1001.app.shared.theme.AgSkin
import com.ssh1001.app.shared.theme.AgThemeState
import com.ssh1001.app.shared.theme.Ssh1001Theme
import com.ssh1001.app.shared.theme.palette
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
        val app = Ssh1001App.from(this)
        val initialSkin = AgSkin.fromId(app.localPrefs.settings.value.theme)
        AgThemeState.currentSkin = initialSkin
        val initialPalette = initialSkin.palette()
        val initStatusBg = initialPalette.bg.toArgb()
        val initNavBg = initialPalette.surface.toArgb()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(initStatusBg, initialPalette.border.toArgb()),
            navigationBarStyle = SystemBarStyle.light(initNavBg, initialPalette.border.toArgb())
        )
        requestNotificationPermissionOnceIfNeeded()

        graph = ViewModelProvider(this, GraphFactory(app))[AppGraph::class.java]
        graph.lock.touchActivity(SystemClock.elapsedRealtime())

        setContent {
            Ssh1001Theme {
                Ssh1001Root(graph = graph)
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
        } else {
            graph.lock.touchActivity(SystemClock.elapsedRealtime())
        }
        graph.onAppStart()
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (::graph.isInitialized) {
            graph.lock.touchActivity(SystemClock.elapsedRealtime())
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (::graph.isInitialized) {
            graph.lock.touchActivity(SystemClock.elapsedRealtime())
        }
        return super.dispatchKeyEvent(event)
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
    private class GraphFactory(private val app: Ssh1001App) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = app.graph as T
    }

    companion object {
        private const val PREFS_NAME = "ssh1001_prefs"
        private const val KEY_NOTIF_PERM_ASKED = "post_notifications_requested"
        private const val KEY_BACKGROUNDED_AT_ELAPSED_MS = "backgrounded_at_elapsed_ms"
    }
}
