package com.gravityssh.app.features.lock

import com.gravityssh.app.FakeCoreBridgeClient
import com.gravityssh.app.core.CoreEvent
import com.gravityssh.app.core.CoreInitConfig
import com.gravityssh.app.core.CoreInitConfigProvider
import com.gravityssh.app.core.InMemoryKeyValueStore
import com.gravityssh.app.core.LocalPrefs
import com.gravityssh.app.core.VaultLockState
import com.gravityssh.app.core.security.CryptoUtils
import com.gravityssh.app.core.security.DeviceKeyStore
import com.gravityssh.app.core.security.DeviceKeyUnavailableException
import com.gravityssh.app.core.security.LegacyGsvaCodec
import com.gravityssh.app.core.security.LegacyGsvaMigrator
import com.gravityssh.app.core.security.MasterKeyProvider
import com.gravityssh.app.shared.Toaster
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.SecureRandom
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

@OptIn(ExperimentalCoroutinesApi::class)
class LockStoreTest {

    private class MemoryKeyProvider : MasterKeyProvider {
        private var key: SecretKey = newKey()
        var masterResetCount = 0
        var bioResetCount = 0
        override fun getOrCreateKey(): SecretKey = key
        override fun resetMasterKey() { masterResetCount++; rotate() }
        override fun resetBiometricAuthKey() { bioResetCount++ }
        fun rotate() { key = newKey() }
        private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    private fun sealLegacyGsva(provider: MasterKeyProvider, plainJson: String, password: String? = null, biometric: Boolean = false): ByteArray {
        val rng = SecureRandom()
        val raw = plainJson.toByteArray(Charsets.UTF_8)
        val (mode, inner) = if (!password.isNullOrEmpty()) {
            val salt = ByteArray(LegacyGsvaCodec.SALT_LEN).also { rng.nextBytes(it) }
            val iv = ByteArray(LegacyGsvaCodec.IV_LEN).also { rng.nextBytes(it) }
            val kb = CryptoUtils.pbkdf2Sha256(password, salt, LegacyGsvaCodec.PBKDF2_ITERS, 256)
            val ct = CryptoUtils.aesGcmEncrypt(kb, iv, raw, LegacyGsvaCodec.AAD_INNER)
            LegacyGsvaCodec.MODE_PASSWORD to (salt + iv + ct)
        } else {
            (if (biometric) LegacyGsvaCodec.MODE_BIOMETRIC else LegacyGsvaCodec.MODE_KEYSTORE) to raw
        }
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val header = byteArrayOf('G'.code.toByte(), 'S'.code.toByte(), 'V'.code.toByte(), 'A'.code.toByte(), 2, mode, iv.size.toByte())
        val ct = CryptoUtils.aesGcmEncrypt(provider.getOrCreateKey(), iv, inner, LegacyGsvaCodec.AAD_OUTER_V2_PREFIX + header)
        return ByteArrayOutputStream().apply { write(header); write(iv); write(ct) }.toByteArray()
    }

    private class FixedConfigProvider(private val dir: File, private val ks: DeviceKeyStore) : CoreInitConfigProvider {
        var discarded = false
        override fun get(): CoreInitConfig = CoreInitConfig(
            dataDir = dir.absolutePath,
            tempDir = dir.absolutePath,
            deviceName = "test",
            appVersion = "2.1.0",
            deviceKeyHex = ks.loadOrCreateHex(allowRegenerate = !File(File(dir, "gsshconfig"), "vault.gsv").exists())
        )
        override fun discardLocalVault() {
            discarded = true
            File(File(dir, "gsshconfig"), "vault.gsv").delete()
            File(dir, DeviceKeyStore.FILE_NAME).delete()
        }
    }

    @Test
    fun deviceKeyStoreRoundTripAndOrphanGuard() {
        val dir = Files.createTempDirectory("dks").toFile()
        val kp = MemoryKeyProvider()
        val store = DeviceKeyStore(File(dir, DeviceKeyStore.FILE_NAME), kp)

        val h1 = store.loadOrCreateHex()
        assertEquals(64, h1.length)
        assertEquals(h1, store.loadOrCreateHex())

        // Keystore key rotated while a vault exists -> must refuse to regenerate silently.
        kp.rotate()
        var threw = false
        try {
            store.loadOrCreateHex(allowRegenerate = false)
        } catch (_: DeviceKeyUnavailableException) {
            threw = true
        }
        assertTrue(threw)

        // Fresh install (no Go vault yet) may regenerate.
        val h2 = store.loadOrCreateHex(allowRegenerate = true)
        assertEquals(64, h2.length)
        assertTrue(h2 != h1)
    }

    @Test
    fun bootstrapMigratesLegacyKeystoreVaultLosslesslyAndRenamesFile() = runTest(UnconfinedTestDispatcher()) {
        val dir = Files.createTempDirectory("mig-ks").toFile()
        val kp = MemoryKeyProvider()
        val legacyFile = File(File(dir, "config").apply { mkdirs() }, "vault.gsv")
        val legacyJson = """
            {
              "version":2,
              "servers":[{"id":"s1","name":"prod","host":"10.0.0.1","port":22,"username":"root","authType":"password","password":"pw1","createdAt":"2026-01-02T03:04:05Z","updatedAt":""}],
              "sshKeys":[{"id":"k1","name":"ed","keyType":"ssh-ed25519","privateKeyPem":"PEM","passphrase":"kp"}],
              "settings":{"terminalFontSize":16,"autoLockMinutes":5,"touchCursorMode":"trackpad","biometricLockEnabled":false},
              "syncState":{"masterSeedB64u":"seed123","localDeviceLabel":"Pixel","customRelayUri":"synctool://relay?v=1&u=https%3A%2F%2Fr#k=sec","officialRelayUnlocked":true,"seenMsgIds":[{"msgId":"m1","createdAt":10,"seenAt":20}]}
            }
        """.trimIndent()
        legacyFile.writeBytes(sealLegacyGsva(kp, legacyJson))

        val core = FakeCoreBridgeClient()
        core.respond("importLegacyVault", "true")
        core.respond("setCustomSyncRelay", """{"mode":"custom"}""")

        val prefs = LocalPrefs(InMemoryKeyValueStore())
        val disp = UnconfinedTestDispatcher(testScheduler)
        val migrator = LegacyGsvaMigrator(dir, LegacyGsvaCodec(kp), prefs, disp)
        val lock = LockStore(core, backgroundScope, Toaster(), prefs, migrator, FixedConfigProvider(dir, DeviceKeyStore(File(dir, DeviceKeyStore.FILE_NAME), kp)))

        lock.bootstrap()
        advanceUntilIdle()

        assertTrue(lock.state.value.initialized)
        assertFalse(lock.state.value.locked)
        assertFalse(legacyFile.exists())
        assertTrue(File(legacyFile.parentFile, "vault.gsv.migrated").isFile)

        val imp = core.callsOf("importLegacyVault").single().payload
        assertEquals("pw1", imp["servers"]!!.jsonArray[0].jsonObject["password"]!!.jsonPrimitive.content)
        assertEquals("PEM", imp["sshKeys"]!!.jsonArray[0].jsonObject["privateKeyPem"]!!.jsonPrimitive.content)
        val syncObj = imp["sync"]!!.jsonObject
        assertEquals("seed123", syncObj["masterSeedB64u"]!!.jsonPrimitive.content)
        assertEquals("Pixel", syncObj["localLabel"]!!.jsonPrimitive.content)
        assertNotNull(syncObj["seenMsgs"]!!.jsonObject["m1"])
        assertEquals(1, core.callsOf("setCustomSyncRelay").size)
        assertEquals(5, prefs.settings.value.autoLockMinutes)
        assertEquals("trackpad", prefs.settings.value.touchCursorMode)
    }

    @Test
    fun legacyPasswordVaultStaysLockedUntilUserUnlocksAndMigratesPassword() = runTest(UnconfinedTestDispatcher()) {
        val dir = Files.createTempDirectory("mig-pw").toFile()
        val kp = MemoryKeyProvider()
        val legacyFile = File(dir, "vault.gsv")
        legacyFile.writeBytes(sealLegacyGsva(kp, """{"version":2,"servers":[{"id":"s1","name":"box","host":"1.2.3.4"}]}""", password = "secret"))

        val core = FakeCoreBridgeClient()
        core.respond("importLegacyVault", "true")
        core.respond("setVaultPassword", "true")
        core.respond("getVaultLockState", """{"locked":false,"hasPassword":true,"vaultPath":"v","schemaVersion":6}""")

        val prefs = LocalPrefs(InMemoryKeyValueStore())
        val migrator = LegacyGsvaMigrator(dir, LegacyGsvaCodec(kp), prefs, UnconfinedTestDispatcher(testScheduler))
        val lock = LockStore(core, backgroundScope, Toaster(), prefs, migrator, FixedConfigProvider(dir, DeviceKeyStore(File(dir, DeviceKeyStore.FILE_NAME), kp)))

        lock.bootstrap()
        advanceUntilIdle()
        assertTrue(lock.state.value.locked)
        assertTrue(lock.state.value.pendingLegacyPassword)

        var badRes: Result<Unit>? = null
        lock.unlockWithPassword("wrong") { badRes = it }
        advanceUntilIdle()
        assertTrue(badRes!!.isFailure)
        assertTrue(lock.state.value.locked)

        var okRes: Result<Unit>? = null
        lock.unlockWithPassword("secret") { okRes = it }
        advanceUntilIdle()
        assertTrue(okRes!!.isSuccess)
        assertFalse(lock.state.value.locked)
        assertTrue(lock.state.value.hasPassword)
        assertEquals("secret", core.callsOf("setVaultPassword").single().payload["newPassword"]!!.jsonPrimitive.content)
        assertTrue(File(dir, "vault.gsv.migrated").isFile)
    }

    @Test
    fun autoLockAndCoreVaultLockedEvent() = runTest(UnconfinedTestDispatcher()) {
        val dir = Files.createTempDirectory("autolock").toFile()
        val kp = MemoryKeyProvider()
        val core = FakeCoreBridgeClient()
        core.initResult = Result.success(VaultLockState(locked = false, hasPassword = true))
        core.respond("lockVault", "true")

        val prefs = LocalPrefs(InMemoryKeyValueStore())
        prefs.update { it.copy(autoLockMinutes = 5) }
        val migrator = LegacyGsvaMigrator(dir, LegacyGsvaCodec(kp), prefs, UnconfinedTestDispatcher(testScheduler))
        val lock = LockStore(core, backgroundScope, Toaster(), prefs, migrator, FixedConfigProvider(dir, DeviceKeyStore(File(dir, DeviceKeyStore.FILE_NAME), kp)))

        lock.bootstrap()
        advanceUntilIdle()
        assertFalse(lock.shouldAutoLock(1_000L, 1_000L + 4 * 60_000L))
        assertTrue(lock.shouldAutoLock(1_000L, 1_000L + 5 * 60_000L))

        core.emit(CoreEvent.VaultLocked)
        advanceUntilIdle()
        assertTrue(lock.state.value.locked)
    }

    @Test
    fun resetVaultWhenUninitializedResetsKeysDiscardsLegacyAndVerifiesBootstrap() = runTest(UnconfinedTestDispatcher()) {
        val dir = Files.createTempDirectory("reset-uninit").toFile()
        val kp = MemoryKeyProvider()
        val legacyFile = File(dir, "vault.gsv")
        legacyFile.writeBytes(sealLegacyGsva(kp, """{"version":2}"""))

        val core = FakeCoreBridgeClient()
        core.initResult = Result.failure(IllegalStateException("corrupted vault"))

        val prefs = LocalPrefs(InMemoryKeyValueStore())
        prefs.update { it.copy(biometricLockEnabled = true) }
        val migrator = LegacyGsvaMigrator(dir, LegacyGsvaCodec(kp), prefs, UnconfinedTestDispatcher(testScheduler))
        val cfgProvider = FixedConfigProvider(dir, DeviceKeyStore(File(dir, DeviceKeyStore.FILE_NAME), kp))
        val lock = LockStore(core, backgroundScope, Toaster(), prefs, migrator, cfgProvider, kp)

        lock.bootstrap()
        advanceUntilIdle()
        assertEquals("corrupted vault", lock.state.value.startupError)

        // If bootstrap still fails, resetVault must report failure!
        var failRes: Result<Unit>? = null
        lock.resetVault { failRes = it }
        advanceUntilIdle()
        assertTrue(failRes!!.isFailure)
        assertEquals(1, kp.masterResetCount)
        assertEquals(1, kp.bioResetCount)
        assertFalse(prefs.settings.value.biometricLockEnabled)
        assertFalse(legacyFile.exists())

        // Once core.init succeeds on retry, resetVault succeeds cleanly
        core.initResult = Result.success(VaultLockState(locked = false, hasPassword = false))
        var okRes: Result<Unit>? = null
        lock.resetVault { okRes = it }
        advanceUntilIdle()
        assertTrue(okRes!!.isSuccess)
        assertFalse(lock.state.value.locked)
        assertEquals(null, lock.state.value.startupError)

        // Legacy custom relay fallback to settings.syncRelayUrl
        assertEquals(
            "synctool://relay?v=1&u=x#k=y",
            LegacyGsvaMigrator.legacyCustomRelayUri(
                null,
                com.gravityssh.app.core.security.LegacySettings(syncRelayUrl = " synctool://relay?v=1&u=x#k=y ")
            )
        )
    }
}
