package com.gravityssh.app.core.security

import com.gravityssh.app.core.AppSettings
import com.gravityssh.app.core.BuiltinTemplate
import com.gravityssh.app.core.CommandRecord
import com.gravityssh.app.core.CommandShortcut
import com.gravityssh.app.core.CoreBridgeClient
import com.gravityssh.app.core.CoreJson
import com.gravityssh.app.core.LegacyAndroidImportRequest
import com.gravityssh.app.core.LocalPrefs
import com.gravityssh.app.core.SSHKeyRecord
import com.gravityssh.app.core.ServerConfig
import com.gravityssh.app.core.callUnit
import com.gravityssh.app.core.payloadOf
import com.gravityssh.app.core.rpc
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.time.OffsetDateTime

/** Pre-2.1 vault settings (superset of the Go core AppSettings). */
@Serializable
internal data class LegacySettings(
    val autocompleteEnabled: Boolean = true,
    val autocompleteFromHistory: Boolean = true,
    val terminalFontSize: Int = 13,
    val defaultKeepAliveSeconds: Int = 30,
    val maxHistoryEntries: Int = 2000,
    val recordCommands: Boolean = true,
    val monitorBarEnabled: Boolean = true,
    val pasteGuardEnabled: Boolean = true,
    val keywordHighlightEnabled: Boolean = true,
    val checkUpdatesOnStartup: Boolean = true,
    val biometricLockEnabled: Boolean = false,
    val syncRelayUrl: String = "",
    val touchCursorMode: String = "auto",
    val touchCursorSensitivity: String = "balanced",
    val touchCursorFling: Boolean = true,
    val autoLockMinutes: Int = 0
)

@Serializable
internal data class LegacyVaultData(
    val version: Int = 2,
    val servers: List<ServerConfig> = emptyList(),
    val sshKeys: List<SSHKeyRecord> = emptyList(),
    val shortcuts: List<CommandShortcut> = emptyList(),
    val templates: List<BuiltinTemplate> = emptyList(),
    val history: List<CommandRecord> = emptyList(),
    val settings: LegacySettings = LegacySettings(),
    val syncState: JsonObject? = null
)

sealed interface LegacyMigrationOutcome {
    /** No legacy vault on disk (or already migrated). */
    data object None : LegacyMigrationOutcome

    data object Migrated : LegacyMigrationOutcome

    /** Legacy vault is protected by a master password; migration runs once the user enters it. */
    data object PendingPassword : LegacyMigrationOutcome

    data class Failed(val message: String) : LegacyMigrationOutcome
}

/** Seam over [LegacyGsvaMigrator] so the lock slice is unit-testable. */
interface LegacyVaultMigrator {
    fun hasLegacyVault(): Boolean
    suspend fun migrateAtBootstrap(core: CoreBridgeClient): LegacyMigrationOutcome
    suspend fun migrateWithPassword(core: CoreBridgeClient, password: String): LegacyMigrationOutcome

    /** Sets the legacy file aside (used when the user resets the vault). */
    fun discardLegacy()
}

/**
 * One-time lossless upgrade of the legacy Android `GSVA` vault into the unified Go vault.
 *
 * The legacy file is never deleted: after a successful `importLegacyVault` it is renamed to `vault.gsv.migrated`.
 * Import is idempotent in the core (existing ids are never overwritten), so a crash before the rename is safe.
 */
class LegacyGsvaMigrator(
    private val filesDir: File,
    private val codec: LegacyGsvaCodec,
    private val prefs: LocalPrefs,
    private val cpu: CoroutineDispatcher = Dispatchers.Default
) : LegacyVaultMigrator {
    /** `filesDir/config/vault.gsv` (where 2.0.x stored it) or `filesDir/vault.gsv`. */
    fun legacyFile(): File? =
        listOf(File(File(filesDir, "config"), VAULT_NAME), File(filesDir, VAULT_NAME))
            .firstOrNull { it.isFile && runCatching { codec.isGsva(it.readBytes()) }.getOrDefault(false) }

    override fun hasLegacyVault(): Boolean = legacyFile() != null

    override fun discardLegacy() {
        val f = legacyFile() ?: return
        val target = File(f.parentFile, "${f.name}.reset.${System.currentTimeMillis()}")
        if (!f.renameTo(target)) {
            runCatching {
                f.copyTo(target, overwrite = true)
                f.delete()
            }
        }
    }

    /** Mode byte of the legacy vault, or null when nothing to migrate. */
    fun legacyMode(): Byte? {
        val f = legacyFile() ?: return null
        return runCatching { codec.readMode(f.readBytes()) }.getOrNull()
    }

    /**
     * Call right after `core.init` while the Go vault is unlocked. Keystore/biometric vaults migrate
     * immediately; password vaults report [LegacyMigrationOutcome.PendingPassword].
     */
    override suspend fun migrateAtBootstrap(core: CoreBridgeClient): LegacyMigrationOutcome {
        val file = legacyFile() ?: return LegacyMigrationOutcome.None
        val blob = try {
            file.readBytes()
        } catch (t: Throwable) {
            return LegacyMigrationOutcome.Failed(t.message ?: "读取旧数据失败")
        }
        val mode = try {
            codec.readMode(blob)
        } catch (t: Throwable) {
            return LegacyMigrationOutcome.Failed(t.message ?: "旧数据格式异常")
        }
        if (mode == LegacyGsvaCodec.MODE_PASSWORD) return LegacyMigrationOutcome.PendingPassword
        val plain = try {
            withContext(cpu) { codec.open(blob, null) }
        } catch (t: Throwable) {
            return LegacyMigrationOutcome.Failed(t.message ?: "旧数据解密失败")
        }
        return importPlain(core, file, plain, mode, password = null)
    }

    /** Decrypts a password-protected legacy vault with [password], imports it and moves the password to the core vault. */
    override suspend fun migrateWithPassword(core: CoreBridgeClient, password: String): LegacyMigrationOutcome {
        val file = legacyFile() ?: return LegacyMigrationOutcome.None
        val plain = try {
            withContext(cpu) { codec.open(file.readBytes(), password) }
        } catch (e: LegacyGsvaCodec.WrongPasswordException) {
            return LegacyMigrationOutcome.Failed("主密码错误")
        } catch (t: Throwable) {
            return LegacyMigrationOutcome.Failed(t.message ?: "旧数据解密失败")
        }
        return importPlain(core, file, plain, LegacyGsvaCodec.MODE_PASSWORD, password)
    }

    private suspend fun importPlain(
        core: CoreBridgeClient,
        file: File,
        plain: ByteArray,
        mode: Byte,
        password: String?
    ): LegacyMigrationOutcome {
        val data = try {
            CoreJson.json.decodeFromString(LegacyVaultData.serializer(), plain.toString(Charsets.UTF_8))
        } catch (t: Throwable) {
            return LegacyMigrationOutcome.Failed("旧数据格式异常")
        } finally {
            CryptoUtils.zero(plain)
        }

        val req = buildImportRequest(data)
        core.callUnit("importLegacyVault", payloadOf(req)).onFailure {
            return LegacyMigrationOutcome.Failed(it.message ?: "导入失败")
        }

        val relay = legacyCustomRelayUri(data.syncState, data.settings)
        if (relay.isNotBlank()) {
            core.callUnit("setCustomSyncRelay", rpc("rawUri" to relay))
        }

        if (password != null) {
            core.callUnit("setVaultPassword", rpc("currentPassword" to "", "newPassword" to password)).onFailure { err ->
                // Already protected by the same password after a previous interrupted run is fine.
                val probe = core.callUnit("unlockVault", rpc("password" to password))
                if (probe.isFailure) return LegacyMigrationOutcome.Failed(err.message ?: "设置主密码失败")
            }
        }

        applyLocalPrefs(data.settings, mode, hasPassword = password != null)
        markMigrated(file)
        prefs.markLegacyMigrationDone()
        return LegacyMigrationOutcome.Migrated
    }

    private fun applyLocalPrefs(s: LegacySettings, mode: Byte, hasPassword: Boolean) {
        val biometric = !hasPassword && (mode == LegacyGsvaCodec.MODE_BIOMETRIC || s.biometricLockEnabled)
        prefs.update {
            it.copy(
                biometricLockEnabled = biometric,
                autoLockMinutes = s.autoLockMinutes,
                touchCursorMode = s.touchCursorMode,
                touchCursorSensitivity = s.touchCursorSensitivity,
                touchCursorFling = s.touchCursorFling
            )
        }
    }

    private fun markMigrated(file: File) {
        var target = File(file.parentFile, file.name + MIGRATED_SUFFIX)
        if (target.exists()) {
            target = File(file.parentFile, "${file.name}$MIGRATED_SUFFIX.${System.currentTimeMillis()}")
        }
        if (!file.renameTo(target)) {
            // Fall back to copy+delete so the legacy file never re-triggers import.
            runCatching {
                file.copyTo(target, overwrite = true)
                file.delete()
            }
        }
    }

    companion object {
        const val VAULT_NAME = "vault.gsv"
        const val MIGRATED_SUFFIX = ".migrated"
        private const val ZERO_TIME = "0001-01-01T00:00:00Z"

        internal fun normalizeTime(raw: String): String {
            val s = raw.trim()
            if (s.isEmpty()) return ZERO_TIME
            return runCatching { OffsetDateTime.parse(s).toInstant().toString() }.getOrDefault(ZERO_TIME)
        }

        internal fun buildImportRequest(d: LegacyVaultData): LegacyAndroidImportRequest {
            val s = d.settings
            return LegacyAndroidImportRequest(
                servers = d.servers.map {
                    it.copy(
                        createdAt = normalizeTime(it.createdAt),
                        updatedAt = normalizeTime(it.updatedAt),
                        lastConnectedAt = it.lastConnectedAt?.takeIf { v -> v.isNotBlank() }?.let(::normalizeTime)
                    )
                },
                sshKeys = d.sshKeys.map { it.copy(createdAt = normalizeTime(it.createdAt)) },
                shortcuts = d.shortcuts.map {
                    it.copy(createdAt = normalizeTime(it.createdAt), updatedAt = normalizeTime(it.updatedAt))
                },
                templates = d.templates,
                history = d.history.map { it.copy(executedAt = normalizeTime(it.executedAt)) },
                settings = AppSettings(
                    autocompleteEnabled = s.autocompleteEnabled,
                    autocompleteFromHistory = s.autocompleteFromHistory,
                    terminalFontSize = s.terminalFontSize,
                    defaultKeepAliveSeconds = s.defaultKeepAliveSeconds,
                    maxHistoryEntries = s.maxHistoryEntries,
                    recordCommands = s.recordCommands,
                    monitorBarEnabled = s.monitorBarEnabled,
                    pasteGuardEnabled = s.pasteGuardEnabled,
                    keywordHighlightEnabled = s.keywordHighlightEnabled,
                    checkUpdatesOnStartup = s.checkUpdatesOnStartup
                ),
                sync = mapSyncState(d.syncState)
            )
        }

        private fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

        internal fun legacyCustomRelayUri(state: JsonObject?, settings: LegacySettings? = null): String {
            val fromState = state?.str("customRelayUri").orEmpty().ifBlank { state?.str("customRelayUrl").orEmpty() }.trim()
            if (fromState.isNotEmpty()) return fromState
            return settings?.syncRelayUrl.orEmpty().trim()
        }

        /** Legacy `SyncVaultState` -> Go `models.VaultSyncState` (customRelay is restored via RPC afterwards). */
        internal fun mapSyncState(state: JsonObject?): JsonElement? {
            if (state == null || state.isEmpty()) return null
            val out = LinkedHashMap<String, JsonElement>()
            state.str("masterSeedB64u").takeIf { it.isNotEmpty() }?.let { out["masterSeedB64u"] = JsonPrimitive(it) }
            state.str("localDeviceLabel").takeIf { it.isNotEmpty() }?.let { out["localLabel"] = JsonPrimitive(it) }
            (state["replayWatermarkTs"] as? JsonPrimitive)?.longOrNull?.takeIf { it != 0L }
                ?.let { out["replayWatermarkTs"] = JsonPrimitive(it) }
            if ((state["officialRelayUnlocked"] as? JsonPrimitive)?.booleanOrNull == true) {
                out["officialRelayUnlocked"] = JsonPrimitive(true)
            }
            val devices = LinkedHashMap<String, JsonElement>()
            (state["pairedDevices"] as? JsonArray)?.forEach { el ->
                val card = el as? JsonObject ?: return@forEach
                val id = card.str("device_id")
                if (id.isNotEmpty()) devices[id] = card
            }
            if (devices.isNotEmpty()) out["devices"] = JsonObject(devices)
            val pending = (state["pendingTokenDeletes"] as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            if (pending.isNotEmpty()) out["pendingTokenDeletes"] = JsonArray(pending.map { JsonPrimitive(it) })
            val seen = LinkedHashMap<String, JsonElement>()
            (state["seenMsgIds"] as? JsonArray)?.forEach { el ->
                val rec = el as? JsonObject ?: return@forEach
                val id = rec.str("msgId")
                if (id.isEmpty()) return@forEach
                seen[id] = JsonObject(
                    mapOf(
                        "msg_id" to JsonPrimitive(id),
                        "created_at" to JsonPrimitive((rec["createdAt"] as? JsonPrimitive)?.longOrNull ?: 0L),
                        "seen_at" to JsonPrimitive((rec["seenAt"] as? JsonPrimitive)?.longOrNull ?: 0L)
                    )
                )
            }
            if (seen.isNotEmpty()) out["seenMsgs"] = JsonObject(seen)
            return if (out.isEmpty()) null else JsonObject(out)
        }
    }
}
