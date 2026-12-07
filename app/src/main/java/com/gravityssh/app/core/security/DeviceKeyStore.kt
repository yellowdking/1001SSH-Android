package com.gravityssh.app.core.security

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.UUID

class DeviceKeyUnavailableException(message: String, cause: Throwable? = null) : SecurityException(message, cause)

/**
 * Holds the random 32-byte device key handed to the Go core (`deviceKeyHex`).
 *
 * The raw key only ever exists in memory briefly; on disk it is AES-256-GCM sealed with the
 * Android Keystore master key ([MasterKeyProvider]) at `filesDir/gssh_device_key.bin`.
 */
class DeviceKeyStore(
    private val file: File,
    private val keyProvider: MasterKeyProvider = AndroidKeystoreMasterKeyProvider(),
    private val random: SecureRandom = SecureRandom()
) {
    /**
     * Returns the 64-char lowercase hex of the device key, creating it on first launch.
     *
     * @param allowRegenerate when the sealed file exists but cannot be opened (Keystore key lost),
     * a new key is only generated if no Go vault exists yet; otherwise the vault would be orphaned.
     */
    @Synchronized
    fun loadOrCreateHex(allowRegenerate: Boolean = false): String {
        if (file.isFile) {
            val opened = runCatching { open() }
            val raw = opened.getOrNull()
            if (raw != null) {
                return try {
                    toHex(raw)
                } finally {
                    CryptoUtils.zero(raw)
                }
            }
            if (!allowRegenerate) {
                throw DeviceKeyUnavailableException(
                    "系统密钥不可用或已失效，无法读取本地保险库",
                    opened.exceptionOrNull()
                )
            }
        }
        val raw = ByteArray(KEY_LEN).also { random.nextBytes(it) }
        return try {
            seal(raw)
            toHex(raw)
        } finally {
            CryptoUtils.zero(raw)
        }
    }

    fun exists(): Boolean = file.isFile

    private fun seal(raw: ByteArray) {
        val cipher = javax.crypto.Cipher.getInstance(CryptoUtils.AES_GCM)
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, keyProvider.getOrCreateKey())
        cipher.updateAAD(AAD)
        val iv = cipher.iv
        val ct = cipher.doFinal(raw)
        val out = ByteArrayOutputStream(1 + iv.size + ct.size)
        out.write(iv.size)
        out.write(iv)
        out.write(ct)
        writeAtomic(out.toByteArray())
    }

    private fun open(): ByteArray {
        val blob = file.readBytes()
        require(blob.size > 1 + 12 + 16) { "device key file truncated" }
        val ivLen = blob[0].toInt() and 0xFF
        require(ivLen in 12..16 && blob.size > 1 + ivLen + 16) { "device key file corrupted" }
        val iv = blob.copyOfRange(1, 1 + ivLen)
        val ct = blob.copyOfRange(1 + ivLen, blob.size)
        val raw = CryptoUtils.aesGcmDecrypt(keyProvider.getOrCreateKey(), iv, ct, AAD)
        if (raw.size != KEY_LEN) {
            CryptoUtils.zero(raw)
            throw IllegalArgumentException("device key length invalid")
        }
        return raw
    }

    private fun writeAtomic(bytes: ByteArray) {
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent ?: File("."), "${file.name}.${UUID.randomUUID()}.tmp")
        var moved = false
        try {
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.flush()
                fos.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(), file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            moved = true
        } finally {
            if (!moved && tmp.exists()) runCatching { tmp.delete() }
        }
    }

    companion object {
        const val FILE_NAME = "gssh_device_key.bin"
        private const val KEY_LEN = 32
        private val AAD = "gssh-device-key-v1".toByteArray(Charsets.UTF_8)

        internal fun toHex(bytes: ByteArray): String {
            val digits = "0123456789abcdef"
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                val v = b.toInt() and 0xFF
                sb.append(digits[v ushr 4]).append(digits[v and 0x0F])
            }
            return sb.toString()
        }
    }
}
