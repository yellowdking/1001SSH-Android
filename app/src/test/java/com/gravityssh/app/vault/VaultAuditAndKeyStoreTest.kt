package com.gravityssh.app.vault

import com.gravityssh.app.InMemoryMasterKeyProvider
import com.gravityssh.app.model.AppJson
import com.gravityssh.app.model.AppSettings
import com.gravityssh.app.model.SeenMsgRecord
import com.gravityssh.app.model.ServerConfig
import com.gravityssh.app.model.SyncBundle
import com.gravityssh.app.model.SyncImportMode
import com.gravityssh.app.model.SyncVaultState
import com.gravityssh.app.model.VaultData
import com.yellowdking.synctool.crypto.KeysAndAuth
import com.yellowdking.synctool.envelope.CachedManifestEntry
import com.yellowdking.synctool.envelope.DEFAULT_SEEN_MSG_MAX_ENTRIES
import com.yellowdking.synctool.envelope.DEFAULT_SEEN_MSG_MIN_ENTRIES
import com.yellowdking.synctool.envelope.DEFAULT_SEEN_MSG_RETENTION_DAYS
import com.yellowdking.synctool.envelope.DeviceCard
import com.yellowdking.synctool.envelope.Manifest
import com.yellowdking.synctool.envelope.SenderInfo
import com.yellowdking.synctool.envelope.TransferCheckpoint
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.InvalidKeyException
import java.security.KeyPairGenerator
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.SecretKey

class VaultAuditAndKeyStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun lockNowWipesMemoryAndRunsCallbacksSynchronouslyBeforeAsyncFlush(): Unit {
        val file = File(tempFolder.root, "vault-async-lock.gsv")
        val baseProvider = InMemoryMasterKeyProvider()
        val slowSaveGate = CountDownLatch(1)
        val saveStarted = CountDownLatch(1)
        val slowOnNextSeal = AtomicBoolean(false)

        val gatedProvider = object : MasterKeyProvider {
            override fun getOrCreateKey(): SecretKey {
                if (slowOnNextSeal.get()) {
                    saveStarted.countDown()
                    slowSaveGate.await(3, TimeUnit.SECONDS)
                }
                return baseProvider.getOrCreateKey()
            }
        }

        val repo = VaultRepository(file, VaultCrypto(gatedProvider))
        repo.open()
        assertTrue(repo.setMasterPassword("", "pw-fast-lock").isSuccess)
        repo.saveServer(ServerConfig(id = "s1", name = "SecretHost", host = "10.9.8.7"))
        repo.recordCommand("cat /etc/hostname", "s1", "SecretHost", "sess-fast")

        val stateObservedInCallback = AtomicReference<Boolean>(false)
        val serversEmptyInCallback = AtomicReference<Boolean>(false)
        val flushCompletedBeforeCallback = AtomicReference<Boolean>(true)

        repo.addOnLockListener {
            stateObservedInCallback.set(repo.state.value.lockState.locked)
            serversEmptyInCallback.set(repo.state.value.data.servers.isEmpty())
            flushCompletedBeforeCallback.set(slowSaveGate.count == 0L)
        }

        slowOnNextSeal.set(true)
        val startNs = System.nanoTime()
        repo.lockNow()
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

        // lockNow() must complete immediately without blocking on slowSaveGate
        assertTrue("Expected lockNow() < 250ms while flush is gated, took ${elapsedMs}ms", elapsedMs < 250L)
        assertTrue(repo.state.value.lockState.locked)
        assertTrue(repo.state.value.data.servers.isEmpty())
        assertTrue(stateObservedInCallback.get())
        assertTrue(serversEmptyInCallback.get())
        assertFalse(flushCompletedBeforeCallback.get())

        assertTrue(saveStarted.await(2, TimeUnit.SECONDS))
        slowOnNextSeal.set(false)
        slowSaveGate.countDown()

        // Reopen immediately -> VaultPersistence awaits pending async flush and preserves recorded command
        val repo2 = VaultRepository(file, VaultCrypto(baseProvider))
        repo2.open()
        assertTrue(repo2.unlock("pw-fast-lock").isSuccess)
        assertEquals("cat /etc/hostname", repo2.state.value.data.history.first().command)
    }

    @Test
    fun resetCorruptedVaultRecoversFromInvalidatedMasterKeyAndCapsBackupsAtThree(): Unit {
        val file = File(tempFolder.root, "vault-bricked-key.gsv")
        val healthyDelegate = InMemoryMasterKeyProvider()
        val keyInvalidated = AtomicBoolean(false)
        val resetMasterCalls = AtomicBoolean(false)
        val resetBioCalls = AtomicBoolean(false)

        val brokenKey = object : SecretKey {
            override fun getAlgorithm(): String = "AES"
            override fun getFormat(): String = "RAW"
            override fun getEncoded(): ByteArray = ByteArray(1) // Invalid 1-byte AES key -> cipher.init throws InvalidKeyException
        }

        val provider = object : MasterKeyProvider {
            override fun getOrCreateKey(): SecretKey {
                if (keyInvalidated.get()) return brokenKey
                return healthyDelegate.getOrCreateKey()
            }

            override fun resetMasterKey() {
                resetMasterCalls.set(true)
                keyInvalidated.set(false)
                healthyDelegate.resetMasterKey()
            }

            override fun resetBiometricAuthKey() {
                resetBioCalls.set(true)
                healthyDelegate.resetBiometricAuthKey()
            }
        }

        val repo = VaultRepository(file, VaultCrypto(provider))
        repo.open()
        repo.saveServer(ServerConfig(id = "s1", name = "BeforeBreak", host = "10.0.0.1"))

        // Simulate AndroidKeyStore master key invalidation on reopen
        keyInvalidated.set(true)
        val brokenRepo = VaultRepository(file, VaultCrypto(provider))
        brokenRepo.open()
        assertTrue(brokenRepo.state.value.lockState.locked)
        assertNotNull(brokenRepo.state.value.lockState.startupError)

        // resetCorruptedVault must call resetMasterKey() + resetBiometricAuthKey() and recover
        val resetRes = brokenRepo.resetCorruptedVault()
        assertTrue("Expected resetCorruptedVault to recover: ${resetRes.exceptionOrNull()}", resetRes.isSuccess)
        assertTrue(resetMasterCalls.get())
        assertTrue(resetBioCalls.get())
        assertFalse(brokenRepo.state.value.lockState.locked)
        assertNull(brokenRepo.state.value.lockState.startupError)

        // Trigger 5 corrupt vault resets and verify .corrupt.* files are capped at 3
        repeat(5) { idx ->
            file.writeBytes(byteArrayOf(0x09, idx.toByte()))
            assertTrue(brokenRepo.resetCorruptedVault().isSuccess)
        }
        val vaultBackups = tempFolder.root.listFiles { f -> f.name.startsWith("vault-bricked-key.gsv.corrupt.") }.orEmpty()
        assertEquals(3, vaultBackups.size)

        // Trigger 5 corrupt known_hosts loads and verify .corrupt.* files are capped at 3
        val khFile = File(tempFolder.root, "known_hosts.json")
        val rsaPub = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public
        repeat(5) { idx ->
            khFile.writeText("{corrupt-$idx")
            val mgr = KnownHostsManager(khFile)
            assertTrue(mgr.verify("host$idx.local", 22, rsaPub))
        }
        val khBackups = tempFolder.root.listFiles { f -> f.name.startsWith("known_hosts.json.corrupt.") }.orEmpty()
        assertEquals(3, khBackups.size)
    }

    @Test
    fun legacySyncRelayUrlMigratesValidSynctoolUriAndClearsStaleBareUrls(): Unit {
        val kp = InMemoryMasterKeyProvider()
        val crypto = VaultCrypto(kp)

        // 1. Stale legacy v1 bare URL is cleared to "" and syncState.customRelayUri stays ""
        val staleFile = File(tempFolder.root, "vault-stale-relay.gsv")
        val staleVault = VaultData(
            settings = AppSettings(syncRelayUrl = "https://43.155.231.14:54843#spki=${"a".repeat(64)}")
        )
        staleFile.writeBytes(crypto.seal(AppJson.json.encodeToString(staleVault).toByteArray(Charsets.UTF_8)))

        val repoStale = VaultRepository(staleFile, crypto)
        repoStale.open()
        assertEquals("", repoStale.state.value.data.settings.syncRelayUrl)
        assertEquals("", repoStale.state.value.data.syncState.customRelayUri)

        // 2. Valid synctool://relay URI in legacy settings.syncRelayUrl migrates into syncState.customRelayUri and clears settings
        val validUri = "synctool://relay?v=1&u=https%3A%2F%2F198.51.100.88%3A54843&pin=${"b".repeat(64)}#k=${"M".repeat(43)}"
        val validFile = File(tempFolder.root, "vault-valid-relay.gsv")
        val validLegacyVault = VaultData(settings = AppSettings(syncRelayUrl = validUri))
        validFile.writeBytes(crypto.seal(AppJson.json.encodeToString(validLegacyVault).toByteArray(Charsets.UTF_8), password = "pw-mig"))

        val repoValid = VaultRepository(validFile, crypto)
        repoValid.open()
        assertTrue(repoValid.unlock("pw-mig").isSuccess)
        assertEquals("", repoValid.state.value.data.settings.syncRelayUrl)
        assertEquals(validUri, repoValid.state.value.data.syncState.customRelayUri)
    }

    @Test
    fun overwriteImportPreservesSyncVaultStateAndVaultSyncKeyStoreRoundTrips(): Unit = runBlocking {
        val file = File(tempFolder.root, "vault-sync-ks.gsv")
        val kp = InMemoryMasterKeyProvider()
        val repo = VaultRepository(file, VaultCrypto(kp))
        repo.open()

        val ks = VaultSyncKeyStore(repo)
        val seed1 = ks.loadOrCreateMasterSeed()
        val seed2 = ks.loadOrCreateMasterSeed()
        assertEquals(32, seed1.size)
        assertArrayEquals(seed1, seed2)

        ks.setLocalLabel("Pixel 9 Pro")
        assertEquals("Pixel 9 Pro", ks.getLocalLabel())

        val peerDk = KeysAndAuth.deriveDeviceKeys(ByteArray(32) { 0x42 })
        val issuedAt = 1_760_000_000L
        val sig = KeysAndAuth.signDeviceCard(peerDk.signSeed, peerDk.kemPubBytes, issuedAt)
        val card = DeviceCard(
            deviceId = peerDk.deviceId,
            label = "Win-Workstation",
            platform = "windows",
            signPk = KeysAndAuth.b64uEncode(peerDk.signPub),
            kemPk = KeysAndAuth.b64uEncode(peerDk.kemPubBytes),
            issuedAt = issuedAt,
            cardSig = KeysAndAuth.b64uEncode(sig),
            relayOrigin = "https://43.155.231.14:54843",
            relayId = KeysAndAuth.deriveRelayId("https://43.155.231.14:54843"),
            pairedAt = issuedAt + 10L
        )
        ks.putDevice(card)
        ks.addPendingTokenDelete("tok-del-1")
        ks.markSeenMsgId("00112233445566778899aabbccddeeff", createdAt = issuedAt, seenAt = issuedAt + 5L)

        // Seal Manifest & Checkpoint into volatile LocalMetaKey cache and verify wipe on clearVolatileCaches()
        val sampleManifest = Manifest(
            msgId = "00112233445566778899aabbccddeeff",
            appId = "com.yellowdking.gravityssh",
            schema = "gravityssh.vault.v1",
            createdAt = issuedAt,
            sender = SenderInfo(deviceId = peerDk.deviceId, label = "Win-Workstation", platform = "windows")
        )
        ks.putCachedManifest(CachedManifestEntry("item-1", issuedAt, issuedAt + 3600L, "a".repeat(64), sampleManifest))
        ks.putCheckpoint(
            TransferCheckpoint(
                direction = "recv",
                msgId = sampleManifest.msgId,
                itemId = "item-1",
                partId = 1,
                nextTxIdx = 2,
                nextBlockIdx = 32L,
                expiresAt = (System.currentTimeMillis() / 1000L) + 3600L
            )
        )
        assertNotNull(ks.getCachedManifest("item-1"))
        assertNotNull(ks.getCheckpoint("recv", sampleManifest.msgId, 1))

        // OVERWRITE SyncBundle import MUST preserve syncState 100% intact!
        val beforeSyncState: SyncVaultState = repo.readSyncState()
        repo.importSyncBundle(
            SyncBundle(
                schemaVersion = 1,
                sourcePlatform = "windows",
                sourceDevice = "Win-Workstation",
                servers = listOf(ServerConfig(id = "srv-over", name = "OverHost", host = "10.20.30.40"))
            ),
            SyncImportMode.OVERWRITE
        )
        assertEquals(beforeSyncState, repo.readSyncState())
        assertEquals(1, ks.listDevices().size)
        assertEquals("Win-Workstation", ks.listDevices().single().label)
        assertEquals(listOf("tok-del-1"), ks.listPendingTokenDeletes())
        assertTrue(ks.hasSeenMsgId("00112233445566778899aabbccddeeff"))

        // exportSyncBundle never exports syncState
        val exportedJson = AppJson.json.encodeToString(repo.exportSyncBundle("Pixel 9 Pro"))
        assertFalse(exportedJson.contains(beforeSyncState.masterSeedB64u))
        assertFalse(exportedJson.contains("tok-del-1"))

        ks.clearVolatileCaches()
        assertNull(ks.getCachedManifest("item-1"))
        assertNull(ks.getCheckpoint("recv", sampleManifest.msgId, 1))
        peerDk.zero()
        Unit
    }

    @Test
    fun deviceCardV050FieldsAndMinSeenAtCacheEvictionRoundTrip(): Unit = runBlocking {
        val file = File(tempFolder.root, "vault-v050-ks.gsv")
        val kp = InMemoryMasterKeyProvider()
        val repo = VaultRepository(file, VaultCrypto(kp))
        repo.open()
        assertTrue(repo.setMasterPassword("", "pw-v050").isSuccess)

        val ks = VaultSyncKeyStore(repo)
        val peerDk = KeysAndAuth.deriveDeviceKeys(ByteArray(32) { 0x5A })
        val issuedAt = 1_765_000_000L
        val sig = KeysAndAuth.signDeviceCard(peerDk.signSeed, peerDk.kemPubBytes, issuedAt)
        val fullCard = DeviceCard(
            deviceId = peerDk.deviceId,
            label = "MacBook-Pro",
            platform = "macos",
            signPk = KeysAndAuth.b64uEncode(peerDk.signPub),
            kemPk = KeysAndAuth.b64uEncode(peerDk.kemPubBytes),
            issuedAt = issuedAt,
            cardSig = KeysAndAuth.b64uEncode(sig),
            relayOrigin = "https://43.155.231.14:54843",
            relayId = KeysAndAuth.deriveRelayId("https://43.155.231.14:54843"),
            mailboxId = "cc".repeat(16),
            outboundDepositToken = "D".repeat(43),
            inboundTokenId = "dt_0102030405060708",
            inboundTokenHash = "e".repeat(64),
            pairedAt = issuedAt + 20L,
            revoked = true,
            pendingTokenDelete = true,
        )
        ks.putDevice(fullCard)

        // Verify v0.5.0 DeviceCard fields survive lock -> disk reload -> unlock 100% losslessly
        val nowSec = System.currentTimeMillis() / 1000L
        ks.markSeenMsgId("a".repeat(32), createdAt = nowSec - 10L, seenAt = nowSec - 10L)
        assertEquals(nowSec - 10L, ks.minSeenAtCacheForTest)

        repo.lockNow()
        assertNull("lockNow must reset minSeenAtCache via onLockListener", ks.minSeenAtCacheForTest)

        val repoReloaded = VaultRepository(file, VaultCrypto(kp))
        repoReloaded.open()
        assertTrue(repoReloaded.unlock("pw-v050").isSuccess)
        val ksReloaded = VaultSyncKeyStore(repoReloaded)

        val reloadedAll = ksReloaded.listAllDevices()
        assertEquals(1, reloadedAll.size)
        assertEquals(fullCard, reloadedAll.single())
        assertTrue("Active listDevices() must exclude revoked tombstone", ksReloaded.listDevices().isEmpty())

        // 1. Seed 4096 recent entries in one write, then verify O(1) minSeenAtCache population & fast-path retention
        val recentBase = (0 until DEFAULT_SEEN_MSG_MIN_ENTRIES).map { idx ->
            SeenMsgRecord(
                msgId = String.format("%032x", idx),
                createdAt = nowSec - 5000L + idx,
                seenAt = nowSec - 5000L + idx,
            )
        }
        repoReloaded.updateSyncState { it.copy(seenMsgIds = recentBase, replayWatermarkTs = 0L) }
        ksReloaded.markSeenMsgId(String.format("%032x", 9000), createdAt = nowSec - 5L, seenAt = nowSec - 5L)
        assertEquals(DEFAULT_SEEN_MSG_MIN_ENTRIES + 1, repoReloaded.readSyncState().seenMsgIds.size)
        assertEquals(nowSec - 5000L, ksReloaded.minSeenAtCacheForTest)
        assertEquals(0L, ksReloaded.getReplayWatermark())

        // 2. Seed expired + recent entries (> 4096) and verify 30-day cutoff eviction & watermark advancement
        val oldTs = nowSec - (DEFAULT_SEEN_MSG_RETENTION_DAYS + 2L) * 86_400L
        val mixedEntries = listOf(
            SeenMsgRecord(msgId = "ee".repeat(16), createdAt = oldTs + 11L, seenAt = oldTs),
            SeenMsgRecord(msgId = "ef".repeat(16), createdAt = oldTs + 22L, seenAt = oldTs + 1L),
        ) + recentBase
        repoReloaded.updateSyncState { it.copy(seenMsgIds = mixedEntries, replayWatermarkTs = 0L) }
        ksReloaded.markSeenMsgId(String.format("%032x", 9001), createdAt = nowSec - 2L, seenAt = nowSec - 2L)
        assertFalse(ksReloaded.hasSeenMsgId("ee".repeat(16)))
        assertFalse(ksReloaded.hasSeenMsgId("ef".repeat(16)))
        assertEquals(DEFAULT_SEEN_MSG_MIN_ENTRIES + 1, repoReloaded.readSyncState().seenMsgIds.size)
        assertEquals(oldTs + 22L, ksReloaded.getReplayWatermark())
        assertEquals(nowSec - 5000L, ksReloaded.minSeenAtCacheForTest)

        // 3. Seed DEFAULT_SEEN_MSG_MAX_ENTRIES (65,536) recent entries and test overMax == 1 O(N) victim eviction
        val cappedEntries = (0 until DEFAULT_SEEN_MSG_MAX_ENTRIES).map { idx ->
            SeenMsgRecord(
                msgId = String.format("%032x", idx),
                createdAt = nowSec - 100_000L + idx,
                seenAt = nowSec - 100_000L + idx,
            )
        }
        repoReloaded.updateSyncState { it.copy(seenMsgIds = cappedEntries, replayWatermarkTs = 0L) }
        // Warm minSeenAtCache with an update to existing entry 1 -> triggers overMax==0 scan, then insert new entry -> overMax==1
        ksReloaded.markSeenMsgId(String.format("%032x", 1), createdAt = nowSec - 99_999L, seenAt = nowSec - 99_999L)
        assertEquals(nowSec - 100_000L, ksReloaded.minSeenAtCacheForTest)

        ksReloaded.markSeenMsgId(String.format("%032x", DEFAULT_SEEN_MSG_MAX_ENTRIES + 1), createdAt = nowSec, seenAt = nowSec)
        assertEquals(DEFAULT_SEEN_MSG_MAX_ENTRIES, repoReloaded.readSyncState().seenMsgIds.size)
        assertFalse("Oldest entry 0 must be evicted at 65,536 hard cap", ksReloaded.hasSeenMsgId(String.format("%032x", 0)))
        assertTrue(ksReloaded.hasSeenMsgId(String.format("%032x", 1)))
        assertEquals(nowSec - 100_000L, ksReloaded.getReplayWatermark())
        assertEquals(nowSec - 99_999L, ksReloaded.minSeenAtCacheForTest)

        ksReloaded.clearVolatileCaches()
        assertNull(ksReloaded.minSeenAtCacheForTest)
        peerDk.zero()
        Unit
    }

    @Test
    fun cachedPasswordKeyCopyAllowsFullZeroingAndThrowsAfterClear(): Unit {
        val crypto = VaultCrypto(InMemoryMasterKeyProvider())
        val cached = crypto.deriveForNewPassword("pw-zero-check")
        val copy1 = cached.keyCopy()
        assertEquals(32, copy1.size)
        assertTrue(cached.matchesKeyBytes(copy1))

        CryptoUtils.zero(copy1)
        assertTrue(copy1.all { it == 0.toByte() })
        assertFalse("Zeroing caller copy must not mutate internal rawKey", cached.matchesKeyBytes(copy1))

        val copy2 = cached.keyCopy()
        assertTrue(cached.matchesKeyBytes(copy2))

        cached.clear()
        assertTrue(runCatching { cached.keyCopy() }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { cached.saltCopy() }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { cached.secretKey() }.exceptionOrNull() is IllegalStateException)
        CryptoUtils.zero(copy2)
    }

    @Test
    fun officialRelayUnlockedDefaultsFalsePersistsEncryptedWipesOnLockAndResetsOnVaultReset(): Unit {
        val kp = InMemoryMasterKeyProvider()
        val crypto = VaultCrypto(kp)

        // 1. Existing pre-v2.0.3 vault JSON without "officialRelayUnlocked" deserializes to false
        val legacyFile = File(tempFolder.root, "vault-pre203.gsv")
        val legacyJson = """{"version":2,"syncState":{"localDeviceLabel":"OldPhone"}}"""
        legacyFile.writeBytes(crypto.seal(legacyJson.toByteArray(Charsets.UTF_8), password = "pw-legacy"))
        val legacyRepo = VaultRepository(legacyFile, crypto)
        legacyRepo.open()
        val legacyKs = VaultSyncKeyStore(legacyRepo)
        assertFalse("Locked vault must report officialRelayUnlocked = false", legacyKs.isOfficialRelayUnlocked())
        assertTrue(legacyRepo.unlock("pw-legacy").isSuccess)
        assertFalse("Pre-v2.0.3 vault must default officialRelayUnlocked = false", legacyKs.isOfficialRelayUnlocked())
        assertFalse(legacyRepo.readSyncState().officialRelayUnlocked)

        // 2. Unlocking official relay persists encrypted inside vault.gsv, wipes from RAM on lockNow(), restores on unlock()
        legacyKs.setOfficialRelayUnlocked(true)
        assertTrue(legacyKs.isOfficialRelayUnlocked())
        assertTrue(legacyRepo.readSyncState().officialRelayUnlocked)

        // MERGE and OVERWRITE imports must preserve officialRelayUnlocked = true, and exportBundle must not leak it
        legacyRepo.importSyncBundle(SyncBundle(schemaVersion = 1), SyncImportMode.MERGE)
        assertTrue(legacyKs.isOfficialRelayUnlocked())
        legacyRepo.importSyncBundle(SyncBundle(schemaVersion = 1), SyncImportMode.OVERWRITE)
        assertTrue(legacyKs.isOfficialRelayUnlocked())
        val exportedJson = AppJson.json.encodeToString(legacyRepo.exportSyncBundle("OldPhone"))
        assertFalse(exportedJson.contains("officialRelayUnlocked"))

        // Lock wipes decrypted state from RAM
        legacyRepo.lockNow()
        assertTrue(legacyRepo.state.value.lockState.locked)
        assertFalse(legacyRepo.state.value.data.syncState.officialRelayUnlocked)
        assertFalse(legacyKs.isOfficialRelayUnlocked())

        // Reopen from disk & unlock restores officialRelayUnlocked = true
        val reopenedRepo = VaultRepository(legacyFile, crypto)
        reopenedRepo.open()
        val reopenedKs = VaultSyncKeyStore(reopenedRepo)
        assertFalse(reopenedKs.isOfficialRelayUnlocked())
        assertTrue(reopenedRepo.unlock("pw-legacy").isSuccess)
        assertTrue(reopenedKs.isOfficialRelayUnlocked())

        // 3. Corrupt vault reset resets officialRelayUnlocked back to false
        legacyFile.writeBytes(byteArrayOf(0x00, 0x01, 0x02))
        assertTrue(reopenedRepo.resetCorruptedVault().isSuccess)
        assertFalse(reopenedKs.isOfficialRelayUnlocked())
        assertFalse(reopenedRepo.readSyncState().officialRelayUnlocked)
    }
}
