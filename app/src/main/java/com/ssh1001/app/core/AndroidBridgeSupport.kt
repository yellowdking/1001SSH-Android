package com.ssh1001.app.core

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.ssh1001.app.BuildConfig
import com.ssh1001.app.core.security.DeviceKeyStore
import java.io.File

/** [KeyValueStore] over Android SharedPreferences. */
class SharedPrefsKeyValueStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun getString(key: String, default: String): String = prefs.getString(key, default) ?: default
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)
    override fun putString(key: String, value: String) = prefs.edit().putString(key, value).apply()
    override fun putBoolean(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    override fun putInt(key: String, value: Int) = prefs.edit().putInt(key, value).apply()
}

/** Production [CoreInitConfigProvider]: data under `filesDir`, scratch under `cacheDir/gcore`, device key sealed by the Keystore. */
class AndroidCoreInitConfigProvider(
    context: Context,
    private val deviceKeyStore: DeviceKeyStore
) : CoreInitConfigProvider {
    private val appContext = context.applicationContext
    private val filesDir: File get() = appContext.filesDir

    private fun vaultFile() = File(File(filesDir, "gsshconfig"), "vault.gsv")

    override fun get(): CoreInitConfig {
        val tempDir = File(appContext.cacheDir, "gcore").also { it.mkdirs() }
        val hex = deviceKeyStore.loadOrCreateHex(allowRegenerate = !vaultFile().exists())
        return CoreInitConfig(
            dataDir = filesDir.absolutePath,
            tempDir = tempDir.absolutePath,
            deviceName = Build.MODEL.orEmpty().ifBlank { "Android" },
            appVersion = BuildConfig.APP_VERSION,
            deviceKeyHex = hex
        )
    }

    override fun discardLocalVault() {
        val vault = vaultFile()
        if (vault.exists()) {
            val expectedLen = vault.length()
            val backup = File(vault.parentFile, "${vault.name}.bak.${System.currentTimeMillis()}")
            if (!vault.renameTo(backup)) {
                vault.copyTo(backup, overwrite = true)
                if (!backup.exists() || backup.length() != expectedLen) {
                    backup.delete()
                    throw java.io.IOException("旧保险库备份校验失败")
                }
                if (!vault.delete()) {
                    throw java.io.IOException("无法清理旧保险库文件")
                }
            } else if (!backup.exists() || backup.length() != expectedLen) {
                throw java.io.IOException("旧保险库备份校验失败")
            }
        }
        File(filesDir, DeviceKeyStore.FILE_NAME).delete()
    }
}
