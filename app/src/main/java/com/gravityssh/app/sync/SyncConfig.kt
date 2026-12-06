package com.gravityssh.app.sync

import com.gravityssh.app.model.SyncRelayStatusUi
import com.yellowdking.synctool.crypto.Crockford
import com.yellowdking.synctool.envelope.ErrorCode
import com.yellowdking.synctool.envelope.Redact
import com.yellowdking.synctool.envelope.RelayProfile
import com.yellowdking.synctool.envelope.SyncError
import com.yellowdking.synctool.envelope.SyncUri
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant

data class ActiveRelayResolution(
    val profile: RelayProfile?,
    val mode: String,
    val officialUnlocked: Boolean
) {
    val isCustom: Boolean get() = mode == "custom"
    val isDisabled: Boolean get() = mode == "disabled" || profile == null
}

object SyncConfig {
    const val APP_ID: String = "com.yellowdking.gravityssh"
    const val PARCEL_SCHEMA: String = "gravityssh.vault.v1"

    // Official default synctool-relay v0.5.0 endpoint (gated until unlocked)
    const val DEFAULT_RELAY_ENDPOINT: String = "https://62.234.66.51:36125"
    const val DEFAULT_RELAY_SPKI_PIN: String =
        "18f6783428fa59c878547fdd29b5de971c8b67d8ba5c129bcad3234568a32b27"
    const val DEFAULT_RELAY_ACCESS_KEY: String =
        "TdyFyMyOVAIGxkX6c8UYarIMl_lk2G8vgjvZBk9Wzwg"
    const val DEFAULT_RELAY_URI: String =
        "synctool://relay?v=1&u=https%3A%2F%2F62.234.66.51%3A36125&pin=$DEFAULT_RELAY_SPKI_PIN#k=$DEFAULT_RELAY_ACCESS_KEY"

    // SHA-256 digest of official relay unlock code (95ebb2c14f04380463cfcb9a7d31442ce575592a1be859fdad9060222ee47386)
    private val OFFICIAL_RELAY_UNLOCK_SHA256 = byteArrayOf(
        0x95.toByte(), 0xeb.toByte(), 0xb2.toByte(), 0xc1.toByte(),
        0x4f.toByte(), 0x04.toByte(), 0x38.toByte(), 0x04.toByte(),
        0x63.toByte(), 0xcf.toByte(), 0xcb.toByte(), 0x9a.toByte(),
        0x7d.toByte(), 0x31.toByte(), 0x44.toByte(), 0x2c.toByte(),
        0xe5.toByte(), 0x75.toByte(), 0x59.toByte(), 0x2a.toByte(),
        0x1b.toByte(), 0xe8.toByte(), 0x59.toByte(), 0xfd.toByte(),
        0xad.toByte(), 0x90.toByte(), 0x60.toByte(), 0x22.toByte(),
        0x2e.toByte(), 0xe4.toByte(), 0x73.toByte(), 0x86.toByte()
    )

    const val ENV_DEFAULT_RELAY_URI: String = "SYNCTOOL_DEFAULT_RELAY_URI"
    const val DEFAULT_ROOM_TTL_SEC: Int = 300
    const val ROOM_FLOW_TIMEOUT_MS: Long = 330_000L
    const val RECEIVE_FLOW_TIMEOUT_MS: Long = 360_000L
    const val DIRECT_PUSH_TIMEOUT_MS: Long = 90_000L
    const val MAX_INLINE_SUMMARY_BYTES: Int = 512
    const val MAX_BUNDLE_GUNZIP_BYTES: Int = 16 * 1024 * 1024

    fun normalizeSyncInput(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("synctool://", ignoreCase = true)) {
            return trimmed
        }
        val sb = StringBuilder(trimmed.length)
        for (ch in trimmed) {
            if (ch != '\r' && ch != '\n' && ch != '\t' && ch != ' ') {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun redactUri(raw: String): String = Redact.redactUri(normalizeSyncInput(raw))

    fun parseRelayFromPairURI(raw: String): RelayProfile? =
        SyncUri.extractRelayFromPairUri(normalizeSyncInput(raw))

    fun parseRelayFromPairUri(raw: String): RelayProfile? =
        SyncUri.extractRelayFromPairUri(normalizeSyncInput(raw))

    fun isValidRelayUri(raw: String): Boolean =
        runCatching { SyncUri.parseRelayUri(normalizeSyncInput(raw)) }.isSuccess

    fun isValidPairUri(raw: String): Boolean = runCatching {
        val offer = SyncUri.parsePairUri(normalizeSyncInput(raw))
        offer.zeroSecrets()
    }.isSuccess

    fun isValidRoomCodeOrPairUri(raw: String): Boolean {
        val normalized = normalizeSyncInput(raw)
        if (normalized.isEmpty()) return false
        return if (normalized.startsWith("synctool://", ignoreCase = true)) {
            isValidPairUri(normalized)
        } else {
            runCatching { Crockford.normalizeRoomId(normalized) }.isSuccess
        }
    }

    fun formatRoomCode(raw: String): String =
        runCatching { Crockford.formatRoomId(raw.trim()) }.getOrDefault(raw.trim())

    fun verifyOfficialRelayUnlockCode(code: String): Boolean {
        val candidate = MessageDigest.getInstance("SHA-256")
            .digest(code.trim().toByteArray(StandardCharsets.UTF_8))
        return MessageDigest.isEqual(candidate, OFFICIAL_RELAY_UNLOCK_SHA256)
    }

    fun resolveDefaultRelayUri(overrideDefaultUri: (() -> String)? = null): String {
        val explicit = overrideDefaultUri?.invoke()?.let(::normalizeSyncInput).orEmpty()
        if (explicit.isNotEmpty()) return explicit
        val envVal = System.getenv(ENV_DEFAULT_RELAY_URI)?.let(::normalizeSyncInput).orEmpty()
        return envVal.ifEmpty { DEFAULT_RELAY_URI }
    }

    fun resolveActiveRelay(
        customRelayUri: String,
        officialRelayUnlocked: Boolean,
        overrideDefaultUri: (() -> String)? = null
    ): ActiveRelayResolution {
        val trimmedCustom = normalizeSyncInput(customRelayUri)
        if (trimmedCustom.isNotEmpty()) {
            val profile = SyncUri.parseRelayUri(trimmedCustom)
            return ActiveRelayResolution(
                profile = profile,
                mode = "custom",
                officialUnlocked = officialRelayUnlocked
            )
        }
        if (officialRelayUnlocked) {
            val defaultUri = resolveDefaultRelayUri(overrideDefaultUri)
            val profile = SyncUri.parseRelayUri(defaultUri).copy(isDefault = true)
            return ActiveRelayResolution(
                profile = profile,
                mode = "default",
                officialUnlocked = true
            )
        }
        return ActiveRelayResolution(
            profile = null,
            mode = "disabled",
            officialUnlocked = false
        )
    }

    fun resolveRelayProfile(
        customRelayUri: String,
        overrideDefaultUri: (() -> String)? = null
    ): Pair<RelayProfile, Boolean> {
        val trimmedCustom = normalizeSyncInput(customRelayUri)
        if (trimmedCustom.isNotEmpty()) {
            val profile = SyncUri.parseRelayUri(trimmedCustom)
            return profile to true
        }
        val defaultUri = resolveDefaultRelayUri(overrideDefaultUri)
        val profile = SyncUri.parseRelayUri(defaultUri).copy(isDefault = true)
        return profile to false
    }

    fun disabledRelayStatusUi(officialUnlocked: Boolean = false): SyncRelayStatusUi =
        SyncRelayStatusUi(
            mode = "disabled",
            officialUnlocked = officialUnlocked
        )

    fun toRelayStatusUi(
        resolution: ActiveRelayResolution,
        certExpiresAtEpochSec: Long = 0L,
        certRotateRecommended: Boolean = false
    ): SyncRelayStatusUi {
        val profile = resolution.profile
            ?: return disabledRelayStatusUi(officialUnlocked = resolution.officialUnlocked)
        return toRelayStatusUi(
            profile = profile,
            isCustom = resolution.isCustom,
            certExpiresAtEpochSec = certExpiresAtEpochSec,
            certRotateRecommended = certRotateRecommended,
            officialUnlocked = resolution.officialUnlocked
        )
    }

    fun toRelayStatusUi(
        profile: RelayProfile,
        isCustom: Boolean,
        certExpiresAtEpochSec: Long = 0L,
        certRotateRecommended: Boolean = false,
        officialUnlocked: Boolean = !isCustom
    ): SyncRelayStatusUi {
        val redacted = if (isCustom) {
            runCatching { redactUri(SyncUri.formatRelayUri(profile)) }.getOrDefault(redactUri(profile.endpoint))
        } else {
            ""
        }
        val certIso = if (certExpiresAtEpochSec > 0L) {
            runCatching { Instant.ofEpochSecond(certExpiresAtEpochSec).toString() }.getOrDefault("")
        } else {
            ""
        }
        return SyncRelayStatusUi(
            mode = if (isCustom) "custom" else "default",
            endpoint = profile.endpoint,
            redactedUri = redacted,
            relayId = profile.relayId,
            tlsMode = profile.tlsMode,
            spkiPinShort = profile.spkiPin.take(12),
            certExpiresAt = certIso,
            certRotateRecommended = certRotateRecommended,
            officialUnlocked = officialUnlocked
        )
    }

    fun toFriendlyException(error: Throwable): Exception {
        if (error is SecurityException || error is IllegalArgumentException || error is IllegalStateException) {
            val safe = Redact.redactMessage(error.message.orEmpty())
            return when (error) {
                is SecurityException -> SecurityException(safe.ifEmpty { "安全校验未通过" })
                is IllegalArgumentException -> IllegalArgumentException(safe.ifEmpty { "同步参数无效" })
                else -> IllegalStateException(safe.ifEmpty { "同步状态异常" })
            }
        }
        if (error is SyncError) {
            val msg = when (error.code) {
                ErrorCode.ERR_TLS_PIN_MISMATCH ->
                    "中继证书指纹不匹配，已阻断连接"
                ErrorCode.ERR_TLS_CERT_INVALID ->
                    "中继服务器证书无效或已过期"
                ErrorCode.ERR_AUTH_FAILED ->
                    "中继认证失败，请检查中继地址"
                ErrorCode.ERR_UNAUTHORIZED_TOKEN ->
                    "配对凭证已失效，请重新绑定设备"
                ErrorCode.ERR_URI_INVALID ->
                    "地址或房间码格式无效"
                ErrorCode.ERR_BAD_REQUEST ->
                    "请求参数无效"
                ErrorCode.ERR_SAS_MISMATCH ->
                    "6 位安全码不一致或已拒绝，房间已关闭"
                ErrorCode.ERR_ROOM_BURNED ->
                    "同步房间已关闭或已过期，请重新发起"
                ErrorCode.ERR_ROOM_BUSY ->
                    "该房间已被占用，请重新生成"
                ErrorCode.ERR_INVALID_STATE,
                ErrorCode.ERR_CONFLICT ->
                    "同步状态冲突，请重新发起"
                ErrorCode.ERR_HANDSHAKE_TIMEOUT,
                ErrorCode.ERR_PIPE_PEER_TIMEOUT ->
                    "等待对端响应超时，请确认双方网络畅通后重试"
                ErrorCode.ERR_SPOOL_DISABLED ->
                    "当前中继不支持离线暂存，请改用直传"
                ErrorCode.ERR_OFFLINE_QUOTA_EXCEEDED,
                ErrorCode.ERR_CHUNK_TOO_LARGE ->
                    "离线空间不足或配置包过大，请清理收件箱或改用直传"
                ErrorCode.ERR_DOWNLOAD_LIMIT_EXCEEDED ->
                    "下载次数已达上限，请让发送端重新推送"
                ErrorCode.ERR_MSG_REPLAY_DETECTED,
                ErrorCode.ERR_REPLAY_DETECTED ->
                    "检测到重复或过期的同步数据，已拒绝"
                ErrorCode.ERR_DEVICE_UNTRUSTED ->
                    "发送端设备未配对或已解除配对"
                ErrorCode.ERR_CRYPTO_DECRYPT_FAILED,
                ErrorCode.ERR_CRYPTO_SIGNATURE_INVALID,
                ErrorCode.ERR_CRYPTO_HANDSHAKE_FAILED,
                ErrorCode.ERR_HASH_MISMATCH,
                ErrorCode.ERR_STREAM_TRUNCATED,
                ErrorCode.ERR_MANIFEST_INVALID ->
                    "数据校验失败，已拒绝导入"
                ErrorCode.ERR_UNSUPPORTED_VERSION ->
                    "版本不兼容，请将两端升级至最新版本"
                ErrorCode.ERR_RATE_LIMITED ->
                    "中继请求过于频繁，请稍后再试"
                ErrorCode.ERR_CLOCK_SKEW ->
                    "本机系统时间偏差过大，请开启自动对时后重试"
                ErrorCode.ERR_INTERRUPTED_RESUMABLE ->
                    "传输中断，重试可继续"
                ErrorCode.ERR_NOT_FOUND ->
                    "房间或待收项目不存在或已过期"
                ErrorCode.ERR_RELAY_UNREACHABLE ->
                    "无法连接中继服务器，请检查网络或中继地址"
                ErrorCode.ERR_KEYSTORE_ERROR ->
                    "本地密钥读取失败"
                ErrorCode.ERR_STORAGE_IO ->
                    "本地存储读写失败"
                ErrorCode.ERR_CANCELLED ->
                    "已取消"
                else -> "同步失败，请稍后重试"
            }
            return IOException(Redact.redactMessage(msg), error)
        }
        val safeMsg = Redact.redactMessage(error.message.orEmpty()).ifEmpty { error.javaClass.simpleName }
        return IOException(safeMsg, error)
    }
}
