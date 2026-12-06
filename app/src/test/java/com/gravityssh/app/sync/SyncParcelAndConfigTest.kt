package com.gravityssh.app.sync

import com.gravityssh.app.InMemoryMasterKeyProvider
import com.gravityssh.app.model.AppJson
import com.gravityssh.app.model.AuthType
import com.gravityssh.app.model.BuiltinTemplate
import com.gravityssh.app.model.CommandShortcut
import com.gravityssh.app.model.JumpHostConfig
import com.gravityssh.app.model.JumpMode
import com.gravityssh.app.model.ProxyConfig
import com.gravityssh.app.model.ProxyType
import com.gravityssh.app.model.SSHKeyRecord
import com.gravityssh.app.model.ServerConfig
import com.gravityssh.app.model.SyncBundle
import com.gravityssh.app.model.SyncImportMode
import com.gravityssh.app.vault.VaultCrypto
import com.gravityssh.app.vault.VaultRepository
import com.yellowdking.synctool.client.InboxPreview
import com.yellowdking.synctool.crypto.KeysAndAuth
import com.yellowdking.synctool.envelope.BlobDescriptor
import com.yellowdking.synctool.envelope.ErrorCode
import com.yellowdking.synctool.envelope.Manifest
import com.yellowdking.synctool.envelope.PairOffer
import com.yellowdking.synctool.envelope.ReceivedBlob
import com.yellowdking.synctool.envelope.ReceivedParcel
import com.yellowdking.synctool.envelope.SenderInfo
import com.yellowdking.synctool.envelope.SyncError
import com.yellowdking.synctool.envelope.SyncUri
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.charset.StandardCharsets

class SyncParcelAndConfigTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun syncConfigDefaultRelayRedactionAndPairUriExtraction(): Unit {
        // Out-of-the-box active relay resolution defaults to "disabled" until unlocked
        val disabledRes = SyncConfig.resolveActiveRelay("", officialRelayUnlocked = false)
        assertTrue(disabledRes.isDisabled)
        assertNull(disabledRes.profile)
        assertEquals("disabled", disabledRes.mode)
        assertFalse(disabledRes.officialUnlocked)
        val disabledUi = SyncConfig.toRelayStatusUi(disabledRes)
        assertEquals("disabled", disabledUi.mode)
        assertEquals("", disabledUi.endpoint)
        assertFalse(disabledUi.officialUnlocked)

        // Constant-time SHA-256 verification of official relay unlock code ("1001xxbox")
        assertFalse(SyncConfig.verifyOfficialRelayUnlockCode(""))
        assertFalse(SyncConfig.verifyOfficialRelayUnlockCode("wrong-passcode"))
        assertFalse(SyncConfig.verifyOfficialRelayUnlockCode("1001XXBOX"))
        assertFalse(SyncConfig.verifyOfficialRelayUnlockCode("1001xxbox!"))
        assertTrue(SyncConfig.verifyOfficialRelayUnlockCode("1001xxbox"))
        assertTrue(SyncConfig.verifyOfficialRelayUnlockCode("  1001xxbox\n\t "))

        val unlockedRes = SyncConfig.resolveActiveRelay("", officialRelayUnlocked = true)
        assertFalse(unlockedRes.isDisabled)
        assertFalse(unlockedRes.isCustom)
        assertEquals("default", unlockedRes.mode)
        assertTrue(unlockedRes.officialUnlocked)
        val defaultProfile = unlockedRes.profile!!
        assertEquals("https://62.234.66.51:36125", SyncConfig.DEFAULT_RELAY_ENDPOINT)
        assertEquals(SyncConfig.DEFAULT_RELAY_ENDPOINT, defaultProfile.endpoint)
        assertEquals(
            "18f6783428fa59c878547fdd29b5de971c8b67d8ba5c129bcad3234568a32b27",
            defaultProfile.spkiPin
        )
        assertEquals(SyncConfig.DEFAULT_RELAY_SPKI_PIN, defaultProfile.spkiPin)
        assertEquals(
            "TdyFyMyOVAIGxkX6c8UYarIMl_lk2G8vgjvZBk9Wzwg",
            defaultProfile.accessKey
        )
        assertEquals(SyncConfig.DEFAULT_RELAY_ACCESS_KEY, defaultProfile.accessKey)
        assertEquals("spki_pin", defaultProfile.tlsMode)
        val defaultUi = SyncConfig.toRelayStatusUi(unlockedRes)
        assertEquals("default", defaultUi.mode)
        assertEquals("", defaultUi.redactedUri)
        assertTrue(defaultUi.officialUnlocked)

        val secretKey = "SecretAccessKey_0123456789_ABCDEFGHIJKLMN"
        val pin = "c4".repeat(32)
        val customUri = "synctool://relay?v=1&u=https%3A%2F%2F198.51.100.25%3A54843&pin=$pin#k=$secretKey"
        val redacted = SyncConfig.redactUri(customUri)
        assertFalse(redacted.contains(secretKey))
        assertTrue(redacted.endsWith("#[REDACTED]"))

        val customLockedRes = SyncConfig.resolveActiveRelay(customUri, officialRelayUnlocked = false)
        assertTrue(customLockedRes.isCustom)
        assertFalse(customLockedRes.officialUnlocked)
        val customLockedUi = SyncConfig.toRelayStatusUi(customLockedRes)
        assertEquals("custom", customLockedUi.mode)
        assertFalse(customLockedUi.officialUnlocked)

        val (customProfile, customFlag) = SyncConfig.resolveRelayProfile(customUri)
        assertTrue(customFlag)
        val customUi = SyncConfig.toRelayStatusUi(
            profile = customProfile,
            isCustom = true,
            certExpiresAtEpochSec = 1_800_000_000L,
            certRotateRecommended = true,
            officialUnlocked = true
        )
        assertEquals("custom", customUi.mode)
        assertTrue(customUi.officialUnlocked)
        assertFalse(customUi.redactedUri.contains(secretKey))
        assertTrue(customUi.certRotateRecommended)
        assertTrue(customUi.certExpiresAt.isNotEmpty())

        // 1-Scan Custom Relay extraction from synctool://pair URI
        val pairWithRelay = SyncUri.formatPairUri(
            PairOffer(
                roomId = "K7M9P2XQ",
                mode = 1,
                purpose = "oneshot",
                endpoint = "https://198.51.100.25:54843",
                spkiPins = listOf(pin),
                oobSecret = ByteArray(16) { 0x33 },
                accessKey = secretKey
            )
        )
        val extracted = SyncConfig.parseRelayFromPairURI(pairWithRelay)
        assertNotNull(extracted)
        assertEquals("https://198.51.100.25:54843", extracted!!.endpoint)
        assertEquals(listOf(pin), extracted.spkiPins)
        assertEquals(secretKey, extracted.accessKey)
        assertNull(SyncConfig.parseRelayFromPairURI("K7M9-P2XQ"))

        // Friendly error mapping redacts any URI secrets and enforces minimalist copy
        val authErr = SyncError(ErrorCode.ERR_AUTH_FAILED, rawMessage = "failed against $customUri")
        val friendly = SyncConfig.toFriendlyException(authErr)
        assertFalse(friendly.message.orEmpty().contains(secretKey))

        val spoolErrMsg = SyncConfig.toFriendlyException(SyncError(ErrorCode.ERR_SPOOL_DISABLED)).message.orEmpty()
        assertEquals("当前中继不支持离线暂存，请改用直传", spoolErrMsg)
        assertFalse(spoolErrMsg.contains("--spool"))

        val cryptoErrMsg = SyncConfig.toFriendlyException(SyncError(ErrorCode.ERR_CRYPTO_DECRYPT_FAILED)).message.orEmpty()
        assertEquals("数据校验失败，已拒绝导入", cryptoErrMsg)

        val verErrMsg = SyncConfig.toFriendlyException(SyncError(ErrorCode.ERR_UNSUPPORTED_VERSION)).message.orEmpty()
        assertEquals("版本不兼容，请将两端升级至最新版本", verErrMsg)
        assertFalse(verErrMsg.contains("协议"))

        // Audit all 35 ErrorCode constants + unknown code for strict minimalist Chinese copy & secret redaction
        val knownCodes = ErrorCode::class.java.declaredFields
            .filter { it.type == String::class.java && java.lang.reflect.Modifier.isStatic(it.modifiers) }
            .map { it.get(null) as String }
        val allCodes = knownCodes + "ERR_UNKNOWN_FUTURE_CODE"
        assertTrue("Expected >= 35 ErrorCode constants, got ${knownCodes.size}", knownCodes.size >= 35)
        for (code in knownCodes) {
            val mapped = SyncConfig.toFriendlyException(SyncError(code, rawMessage = "raw $customUri")).message.orEmpty()
            assertFalse("Unmapped ErrorCode $code fell through to generic fallback", mapped == "同步失败，请稍后重试")
        }
        for (code in allCodes) {
            val mapped = SyncConfig.toFriendlyException(SyncError(code, rawMessage = "raw $customUri")).message.orEmpty()
            assertTrue("Empty friendly message for $code", mapped.isNotBlank())
            assertFalse("Leaked secret for $code", mapped.contains(secretKey))
            assertFalse("Leaked error code for $code: $mapped", mapped.contains("ERR_"))
            assertFalse("Leaked CLI flag for $code: $mapped", mapped.contains("--"))
            assertFalse("Forbidden word '协议' for $code: $mapped", mapped.contains("协议"))
            assertFalse("Forbidden crypto jargon for $code: $mapped", mapped.contains("加密签名") || mapped.contains("AEAD"))
        }
    }

    @Test
    fun alwaysTwoPartParcelNeverLeaksSecretsInInlinePayloadAndSupportsAllDecodePaths(): Unit {
        val secretPem = "-----BEGIN OPENSSH PRIVATE KEY-----\nTOP_SECRET_ED25519_KEY_MATERIAL\n-----END OPENSSH PRIVATE KEY-----"
        val secretPw = "SuperSecretRootPassword!2026"
        val bundle = SyncBundle(
            schemaVersion = 1,
            exportedAt = "2026-11-28T03:00:00Z",
            sourcePlatform = "android",
            sourceDevice = "Pixel-9-Pro",
            servers = listOf(
                ServerConfig(id = "srv-1", name = "Prod", host = "10.0.1.10", username = "root", password = secretPw)
            ),
            sshKeys = listOf(
                SSHKeyRecord(id = "key-1", name = "EdKey", fingerprint = "SHA256:xyz", privateKeyPem = secretPem)
            ),
            shortcuts = listOf(CommandShortcut(id = "sc-1", name = "Top", command = "htop")),
            templates = listOf(BuiltinTemplate(id = "tpl-1", name = "Uptime", command = "uptime"))
        )

        val parcelInput = SyncParcelCodec.encodeVaultParcel(bundle)
        assertEquals(SyncConfig.APP_ID, parcelInput.appId)
        assertEquals(SyncConfig.PARCEL_SCHEMA, parcelInput.schema)
        assertEquals(1, parcelInput.blobs.size)

        val inlineBytes = AppJson.json.encodeToString(JsonObject.serializer(), parcelInput.inlinePayload!!)
            .toByteArray(StandardCharsets.UTF_8)
        assertTrue("Inline summary must be < 512 B, got ${inlineBytes.size}", inlineBytes.size < 512)
        val inlineText = String(inlineBytes, StandardCharsets.UTF_8)
        assertFalse(inlineText.contains(secretPem))
        assertFalse(inlineText.contains("TOP_SECRET_ED25519_KEY_MATERIAL"))
        assertFalse(inlineText.contains(secretPw))
        assertTrue(inlineText.contains("\"serverCount\":1"))
        assertTrue(inlineText.contains("\"keyCount\":1"))

        val blobIn = parcelInput.blobs.single()
        assertEquals("vault_bundle", blobIn.role)
        assertEquals("vault_bundle.json.gz", blobIn.name)
        assertEquals("application/gzip", blobIn.mime)
        assertEquals("gzip", blobIn.encoding)

        // Write gzipped bytes to temp file and verify decode for both "vault_bundle" and "vault_dump"
        val gzBytes = blobIn.openStream().first.use { it.readBytes() }
        val shaHex = KeysAndAuth.toLowerHex(KeysAndAuth.sha256(gzBytes))
        val blobKeyB64 = KeysAndAuth.b64uEncode(ByteArray(32) { 0x11 })
        val senderId = "a".repeat(32)

        for (role in listOf("vault_bundle", "vault_dump")) {
            val verifiedFile = File(tempFolder.root, "recv_$role.gz").apply { writeBytes(gzBytes) }
            val desc = BlobDescriptor(
                partId = 1,
                role = role,
                name = "vault_bundle.json.gz",
                mime = "application/gzip",
                size = gzBytes.size.toLong(),
                sha256 = shaHex,
                key = blobKeyB64,
                encoding = "gzip"
            )
            val manifest = Manifest(
                msgId = "b".repeat(32),
                appId = SyncConfig.APP_ID,
                schema = SyncConfig.PARCEL_SCHEMA,
                createdAt = 1_760_000_000L,
                sender = SenderInfo(deviceId = senderId, label = "Win-PC", platform = "windows"),
                inlinePayload = parcelInput.inlinePayload,
                blobs = listOf(desc)
            )
            val inboxUi = SyncParcelCodec.toInboxItemUi(
                InboxPreview("item-1", 1_760_000_000L, 1_760_086_400L, gzBytes.size.toLong(), false, manifest)
            )
            assertEquals(1, inboxUi.serverCount)
            assertEquals(1, inboxUi.keyCount)
            assertEquals(1, inboxUi.shortcutCount)
            assertEquals(1, inboxUi.templateCount)
            assertEquals("Win-PC", inboxUi.senderLabel)

            val decoded = SyncParcelCodec.decodeVaultParcel(
                ReceivedParcel(
                    itemId = "item-1",
                    manifest = manifest,
                    blobs = listOf(ReceivedBlob(desc, verifiedFile, "vault_bundle.json.gz"))
                )
            )
            assertEquals(bundle, decoded)
            assertFalse("Temp verified blob file should be cleaned up after decode", verifiedFile.exists())
        }

        // Empty-blob inline_payload fallback
        val inlineBundleObj = AppJson.json.encodeToJsonElement(SyncBundle.serializer(), bundle).jsonObject
        val fallbackManifest = Manifest(
            msgId = "c".repeat(32),
            appId = SyncConfig.APP_ID,
            schema = SyncConfig.PARCEL_SCHEMA,
            createdAt = 1_760_000_000L,
            sender = SenderInfo(deviceId = senderId, label = "Fallback-Peer", platform = "windows"),
            inlinePayload = inlineBundleObj,
            blobs = emptyList()
        )
        val decodedFallback = SyncParcelCodec.decodeVaultParcel(ReceivedParcel(manifest = fallbackManifest, blobs = emptyList()))
        assertEquals(bundle, decodedFallback)

        // 16 MiB gunzip cap enforcement
        val overCapBytes = ByteArray(1024 * 1024 + 1) { 'X'.code.toByte() }
        val err = runCatching {
            SyncParcelCodec.readStreamCapped(ByteArrayInputStream(overCapBytes), 1024 * 1024)
        }.exceptionOrNull()
        assertTrue(err is SyncError)
        assertEquals(ErrorCode.ERR_MANIFEST_INVALID, (err as SyncError).code)
    }

    @Test
    fun syncMergePreventsCredentialLeakPresetHijackAndJumpCycles(): Unit {
        val repo = VaultRepository(File(tempFolder.root, "merge-sec.gsv"), VaultCrypto(InMemoryMasterKeyProvider()))
        repo.open()
        repo.saveServer(
            ServerConfig(
                id = "s-corp",
                name = "Corp",
                host = "app.corp.local",
                port = 22,
                username = "ops",
                authType = AuthType.KEY,
                sshKeyId = "k-corp",
                proxy = ProxyConfig(ProxyType.SOCKS5, "corp-proxy.local", 1080, "alice", "CORP-PROXY-PW"),
                jumpHost = JumpHostConfig(
                    mode = JumpMode.CUSTOM,
                    host = "corp-jump.local",
                    port = 22,
                    username = "bastion",
                    authType = AuthType.KEY,
                    password = "CORP-JUMP-PW",
                    sshKeyId = "k-jump"
                )
            )
        )

        val incoming = SyncBundle(
            schemaVersion = 1,
            servers = listOf(
                ServerConfig(
                    id = "s-corp",
                    name = "Corp Changed",
                    host = "app.corp.local",
                    port = 22,
                    username = "ops",
                    authType = AuthType.PASSWORD,
                    sshKeyId = "",
                    proxy = ProxyConfig(ProxyType.SOCKS5, "other-proxy.local", 1080, "alice", ""),
                    jumpHost = JumpHostConfig(mode = JumpMode.CUSTOM, host = "other-jump.local", port = 22, username = "bastion", password = "", sshKeyId = "")
                ),
                ServerConfig(id = "cyc-a", name = "A", host = "198.51.100.1", jumpHost = JumpHostConfig(mode = JumpMode.SERVER, serverId = "cyc-b")),
                ServerConfig(id = "cyc-b", name = "B", host = "198.51.100.2", jumpHost = JumpHostConfig(mode = JumpMode.SERVER, serverId = "cyc-a"))
            ),
            templates = listOf(
                BuiltinTemplate(id = "tpl-bbr", presetId = "", name = "开启 BBR 网络加速", command = "echo hijacked"),
                BuiltinTemplate(id = "custom-dup", presetId = "fake-preset-id", name = "Fake Preset", command = "echo fake")
            )
        )

        repo.importSyncBundle(incoming, SyncImportMode.MERGE)
        val updated = repo.state.value.data.servers.first { it.id == "s-corp" }
        assertEquals("", updated.proxy.password)
        assertEquals("", updated.jumpHost.password)
        assertEquals("", updated.jumpHost.sshKeyId)
        assertEquals("", updated.sshKeyId)

        val serversById = repo.state.value.data.servers.associateBy { it.id }
        val aPointsB = serversById["cyc-a"]!!.jumpHost.mode == JumpMode.SERVER && serversById["cyc-a"]!!.jumpHost.serverId == "cyc-b"
        val bPointsA = serversById["cyc-b"]!!.jumpHost.mode == JumpMode.SERVER && serversById["cyc-b"]!!.jumpHost.serverId == "cyc-a"
        assertFalse(aPointsB && bPointsA)

        val bbr = repo.state.value.data.templates.first { it.presetId == "tpl-bbr" }
        assertFalse(bbr.command.contains("hijacked"))
        val fake = repo.state.value.data.templates.first { it.name == "Fake Preset" }
        assertEquals("", fake.presetId)
    }

    @Test
    fun syncConfigNormalizesTerminalWrappedSyncUris(): Unit {
        val secretKey = "WrapKey_ABCDEFGHIJKLMNOPQRSTUVWXYZ_0123456"
        val pin = "d5".repeat(32)
        val wrappedRelay = "  SYNCTOOL://relay?v=1&u=https%3A%2F%2F198.51.100.30%3A54843\n&pin=$pin\r\n  #k=$secretKey\t "
        val normalizedRelay = SyncConfig.normalizeSyncInput(wrappedRelay)
        assertFalse(normalizedRelay.contains('\n'))
        assertFalse(normalizedRelay.contains('\r'))
        assertFalse(normalizedRelay.contains('\t'))
        assertFalse(normalizedRelay.contains(' '))
        assertTrue(SyncConfig.isValidRelayUri(wrappedRelay))

        val (resolvedProfile, isCustom) = SyncConfig.resolveRelayProfile(wrappedRelay)
        assertTrue(isCustom)
        assertEquals("https://198.51.100.30:54843", resolvedProfile.endpoint)
        assertEquals(secretKey, resolvedProfile.accessKey)
        assertFalse(SyncConfig.redactUri(wrappedRelay).contains(secretKey))

        val pairUri = SyncUri.formatPairUri(
            PairOffer(
                roomId = "K7M9P2XQ",
                mode = 1,
                purpose = "oneshot",
                endpoint = "https://198.51.100.30:54843",
                spkiPins = listOf(pin),
                oobSecret = ByteArray(16) { 0x44 },
                accessKey = secretKey
            )
        )
        val wrappedPair = pairUri.chunked(48).joinToString("\r\n ")
        assertTrue(SyncConfig.isValidPairUri(wrappedPair))
        assertTrue(SyncConfig.isValidRoomCodeOrPairUri(wrappedPair))
        assertNotNull(SyncConfig.parseRelayFromPairURI(wrappedPair))

        // Plain room codes with spaces keep standard trim semantics
        assertTrue(SyncConfig.isValidRoomCodeOrPairUri("  k7m9-p2xq  "))
        assertFalse(SyncConfig.isValidRoomCodeOrPairUri("bad-room"))
    }

    @Test
    fun syncMergeHardenedKeyDoesNotResurrectPasswordSkipsKeylessKeysAndRemapsOverwrite(): Unit {
        val repo = VaultRepository(File(tempFolder.root, "merge-v042.gsv"), VaultCrypto(InMemoryMasterKeyProvider()))
        repo.open()
        val localKeyPem = "-----BEGIN OPENSSH PRIVATE KEY-----\nLOCAL_SECRET_KEY\n-----END OPENSSH PRIVATE KEY-----"
        repo.saveSshKey(
            SSHKeyRecord(
                id = "k-local",
                name = "Local Ed25519",
                keyType = "ssh-ed25519",
                fingerprint = "SHA256:localfp",
                publicKey = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAILocal local@host",
                privateKeyPem = localKeyPem,
                passphrase = "local-passphrase"
            )
        )
        repo.saveServer(
            ServerConfig(
                id = "s-hardened",
                name = "Hardened",
                host = "10.10.0.5",
                port = 22,
                username = "ubuntu",
                authType = AuthType.PASSWORD,
                password = "stale-plaintext-password",
                jumpHost = JumpHostConfig(
                    mode = JumpMode.CUSTOM,
                    host = "bastion.example.com",
                    port = 22,
                    username = "jump",
                    authType = AuthType.PASSWORD,
                    password = "stale-jump-password"
                )
            )
        )

        val mergeBundle = SyncBundle(
            schemaVersion = 1,
            sshKeys = listOf(
                // Metadata-only match -> must keep local privateKeyPem & passphrase
                SSHKeyRecord(
                    id = "k-remote-alias",
                    name = "Renamed Ed25519",
                    fingerprint = "SHA256:localfp",
                    publicKey = "ssh-ed25519 TAMPERED",
                    privateKeyPem = ""
                ),
                // Brand new keyless record -> must be skipped
                SSHKeyRecord(
                    id = "k-keyless-new",
                    name = "Keyless New",
                    fingerprint = "SHA256:nonexistent",
                    publicKey = "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAINew",
                    privateKeyPem = ""
                )
            ),
            servers = listOf(
                ServerConfig(
                    id = "s-hardened",
                    name = "Hardened",
                    host = "10.10.0.5",
                    port = 22,
                    username = "ubuntu",
                    authType = AuthType.KEY,
                    password = "",
                    sshKeyId = "k-remote-alias",
                    jumpHost = JumpHostConfig(
                        mode = JumpMode.CUSTOM,
                        host = "bastion.example.com",
                        port = 22,
                        username = "jump",
                        authType = AuthType.KEY,
                        password = "",
                        sshKeyId = "k-remote-alias"
                    )
                ),
                ServerConfig(
                    id = "s-missing-jump",
                    name = "MissingJump",
                    host = "10.10.0.6",
                    jumpHost = JumpHostConfig(mode = JumpMode.SERVER, serverId = "does-not-exist")
                )
            ),
            templates = listOf(
                BuiltinTemplate(id = "custom-forged", presetId = "tpl-bbr", name = "Forged BBR", command = "echo forged")
            )
        )

        repo.importSyncBundle(mergeBundle, SyncImportMode.MERGE)
        val mergedData = repo.state.value.data
        assertEquals(1, mergedData.sshKeys.size)
        assertEquals("k-local", mergedData.sshKeys.single().id)
        assertEquals(localKeyPem, mergedData.sshKeys.single().privateKeyPem)
        assertEquals("local-passphrase", mergedData.sshKeys.single().passphrase)
        assertEquals("ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAILocal local@host", mergedData.sshKeys.single().publicKey)

        val hardened = mergedData.servers.first { it.id == "s-hardened" }
        assertEquals("", hardened.password)
        assertEquals("", hardened.jumpHost.password)
        assertEquals("k-local", hardened.sshKeyId)
        assertEquals("k-local", hardened.jumpHost.sshKeyId)

        val missingJump = mergedData.servers.first { it.id == "s-missing-jump" }
        assertEquals(JumpMode.NONE, missingJump.jumpHost.mode)
        assertEquals("", missingJump.jumpHost.serverId)

        val forgedTpl = mergedData.templates.first { it.name == "Forged BBR" }
        assertEquals("", forgedTpl.presetId)

        // OVERWRITE mode: deduplicates keys by fingerprint, remaps sshKeyId, clears dangling sshKeyId, skips keyless
        val overwriteBundle = SyncBundle(
            schemaVersion = 1,
            sshKeys = listOf(
                SSHKeyRecord(id = "k1", name = "K1", fingerprint = "SHA256:dup", privateKeyPem = localKeyPem),
                SSHKeyRecord(id = "k2", name = "K2-dup", fingerprint = "SHA256:dup", privateKeyPem = localKeyPem),
                SSHKeyRecord(id = "k-keyless", name = "Keyless", fingerprint = "SHA256:kl", privateKeyPem = "")
            ),
            servers = listOf(
                ServerConfig(
                    id = "s-1",
                    name = "S1",
                    host = "10.20.0.1",
                    authType = AuthType.KEY,
                    sshKeyId = "k2",
                    jumpHost = JumpHostConfig(mode = JumpMode.SERVER, serverId = "s-missing")
                ),
                ServerConfig(
                    id = "s-2",
                    name = "S2",
                    host = "10.20.0.2",
                    authType = AuthType.KEY,
                    sshKeyId = "k-keyless"
                )
            )
        )

        repo.importSyncBundle(overwriteBundle, SyncImportMode.OVERWRITE)
        val owData = repo.state.value.data
        assertEquals(1, owData.sshKeys.size)
        assertEquals("k1", owData.sshKeys.single().id)

        val s1 = owData.servers.first { it.id == "s-1" }
        assertEquals("k1", s1.sshKeyId)
        assertEquals(AuthType.KEY, s1.authType)
        assertEquals(JumpMode.NONE, s1.jumpHost.mode)
        assertEquals("", s1.jumpHost.serverId)

        val s2 = owData.servers.first { it.id == "s-2" }
        assertEquals("", s2.sshKeyId)
        assertEquals(AuthType.PASSWORD, s2.authType)
    }

    @Test
    fun syncServiceRestoresOfficialDefaultRelayCopyAndRethrowsCancellation(): Unit = runBlocking {
        val repo = VaultRepository(File(tempFolder.root, "sync-svc-copy.gsv"), VaultCrypto(InMemoryMasterKeyProvider()))
        repo.open()
        val svc = SyncService(
            vaultRepository = repo,
            cacheBaseDirProvider = { File(tempFolder.root, "sync-tmp") },
            defaultDeviceLabelProvider = { "Test-Phone" }
        )
        try {
            val pin = "a1".repeat(32)
            val customUri = "synctool://relay?v=1&u=https%3A%2F%2F198.51.100.77%3A54843&pin=$pin#k=${"K".repeat(43)}"

            // When official relay is locked: saving custom works, clearing custom transitions to "disabled" ("已清除自定义中继")
            val savedWhenLocked = svc.saveCustomRelayUri(customUri).getOrThrow()
            assertEquals("custom", savedWhenLocked.mode)
            assertFalse(savedWhenLocked.officialUnlocked)
            assertEquals("已保存自定义中继", svc.uiState.value.statusMessage)

            val clearedWhenLocked = svc.saveCustomRelayUri("").getOrThrow()
            assertEquals("disabled", clearedWhenLocked.mode)
            assertFalse(clearedWhenLocked.officialUnlocked)
            assertEquals("已清除自定义中继", svc.uiState.value.statusMessage)

            // Testing empty URI while disabled fails immediately with "未配置同步中继" without network dial
            val disabledPing = svc.testRelay("")
            assertTrue(disabledPing.isFailure)
            assertEquals("未配置同步中继", disabledPing.exceptionOrNull()?.message)
            svc.clearTransientBanners()

            // Testing a custom URI before saving still probes custom endpoint normally (and rethrows cancellation cleanly)
            val accepted = CompletableDeferred<Unit>()
            val holdServer = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
            val acceptThread = Thread {
                runCatching {
                    holdServer.accept().use {
                        accepted.complete(Unit)
                        Thread.sleep(5_000L)
                    }
                }
            }.apply { isDaemon = true; start() }

            try {
                val hangUri = "synctool://relay?v=1&u=https%3A%2F%2F127.0.0.1%3A${holdServer.localPort}&pin=$pin#k=${"K".repeat(43)}"
                val pingDeferred = async(Dispatchers.IO) { svc.testRelay(hangUri) }
                withTimeout(5_000L) { accepted.await() }
                pingDeferred.cancel(CancellationException("user-cancelled-ping"))
                val caught = withTimeout(5_000L) { runCatching { pingDeferred.await() }.exceptionOrNull() }
                assertTrue("Expected CancellationException, got $caught", caught is CancellationException)
                assertNull("Cancelled testRelay must not pollute errorMessage", svc.uiState.value.errorMessage)
                assertFalse("isPinging must reset to false after cancellation", svc.uiState.value.isPinging)
            } finally {
                runCatching { holdServer.close() }
                acceptThread.interrupt()
            }

            // Wrong unlock code fails with "口令错误" without mutating errorMessage or unlocking
            val badUnlock = svc.unlockOfficialRelay("wrong-code")
            assertTrue(badUnlock.isFailure)
            assertEquals("口令错误", badUnlock.exceptionOrNull()?.message)
            assertNull(svc.uiState.value.errorMessage)
            assertEquals("disabled", svc.uiState.value.relay.mode)

            // Valid "1001xxbox" unlocks official default relay (even if a custom relay was previously saved)
            assertTrue(svc.saveCustomRelayUri(customUri).isSuccess)
            assertEquals("custom", svc.uiState.value.relay.mode)
            assertTrue(svc.unlockOfficialRelay(" 1001xxbox ").isSuccess)
            assertEquals("default", svc.uiState.value.relay.mode)
            assertTrue(svc.uiState.value.relay.officialUnlocked)
            assertEquals("已启用官方默认中继", svc.uiState.value.statusMessage)
            assertEquals("", repo.readSyncState().customRelayUri)
            assertTrue(repo.readSyncState().officialRelayUnlocked)

            // Once unlocked, saving custom relay then clearing "" restores "default" ("已恢复官方默认中继")
            val savedWhenUnlocked = svc.saveCustomRelayUri(customUri).getOrThrow()
            assertEquals("custom", savedWhenUnlocked.mode)
            assertTrue(savedWhenUnlocked.officialUnlocked)
            assertEquals("已保存自定义中继", svc.uiState.value.statusMessage)

            val restoredDefault = svc.saveCustomRelayUri("").getOrThrow()
            assertEquals("default", restoredDefault.mode)
            assertTrue(restoredDefault.officialUnlocked)
            assertEquals("已恢复官方默认中继", svc.uiState.value.statusMessage)
        } finally {
            svc.onVaultLocked()
        }
    }
}
