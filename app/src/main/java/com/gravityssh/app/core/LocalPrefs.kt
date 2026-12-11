package com.gravityssh.app.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Tiny key-value seam so [LocalPrefs] is unit-testable without Android. */
interface KeyValueStore {
    fun getString(key: String, default: String): String
    fun getBoolean(key: String, default: Boolean): Boolean
    fun getInt(key: String, default: Int): Int
    fun putString(key: String, value: String)
    fun putBoolean(key: String, value: Boolean)
    fun putInt(key: String, value: Int)
}

class InMemoryKeyValueStore : KeyValueStore {
    private val map = HashMap<String, Any>()
    @Synchronized override fun getString(key: String, default: String) = map[key] as? String ?: default
    @Synchronized override fun getBoolean(key: String, default: Boolean) = map[key] as? Boolean ?: default
    @Synchronized override fun getInt(key: String, default: Int) = map[key] as? Int ?: default
    @Synchronized override fun putString(key: String, value: String) { map[key] = value }
    @Synchronized override fun putBoolean(key: String, value: Boolean) { map[key] = value }
    @Synchronized override fun putInt(key: String, value: Int) { map[key] = value }
}

/** Android-only preferences that do not exist in the Go core's AppSettings. */
data class LocalSettings(
    val theme: String = "jade_ice",
    val biometricLockEnabled: Boolean = false,
    val autoLockMinutes: Int = 0,
    val touchCursorMode: String = "auto",
    val touchCursorSensitivity: String = "balanced",
    val touchCursorFling: Boolean = true
)

class LocalPrefs(private val store: KeyValueStore) {
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<LocalSettings> = _settings.asStateFlow()

    private fun read() = LocalSettings(
        theme = store.getString(K_THEME, "jade_ice"),
        biometricLockEnabled = store.getBoolean(K_BIOMETRIC, false),
        autoLockMinutes = store.getInt(K_AUTO_LOCK, 0).coerceIn(0, 1440),
        touchCursorMode = store.getString(K_TOUCH_MODE, "auto"),
        touchCursorSensitivity = store.getString(K_TOUCH_SENS, "balanced"),
        touchCursorFling = store.getBoolean(K_TOUCH_FLING, true)
    )

    fun update(transform: (LocalSettings) -> LocalSettings) {
        val next = transform(_settings.value)
        store.putString(K_THEME, next.theme)
        store.putBoolean(K_BIOMETRIC, next.biometricLockEnabled)
        store.putInt(K_AUTO_LOCK, next.autoLockMinutes.coerceIn(0, 1440))
        store.putString(K_TOUCH_MODE, next.touchCursorMode)
        store.putString(K_TOUCH_SENS, next.touchCursorSensitivity)
        store.putBoolean(K_TOUCH_FLING, next.touchCursorFling)
        _settings.value = read()
    }

    fun legacyMigrationDone(): Boolean = store.getBoolean(K_LEGACY_DONE, false)
    fun markLegacyMigrationDone() = store.putBoolean(K_LEGACY_DONE, true)

    private companion object {
        const val K_THEME = "ui_skin_theme"
        const val K_BIOMETRIC = "biometric_lock_enabled"
        const val K_AUTO_LOCK = "auto_lock_minutes"
        const val K_TOUCH_MODE = "touch_cursor_mode"
        const val K_TOUCH_SENS = "touch_cursor_sensitivity"
        const val K_TOUCH_FLING = "touch_cursor_fling"
        const val K_LEGACY_DONE = "legacy_gsva_migrated"
    }
}
