package com.gravityssh.app.core.security

/** Read-only decoder for the pre-2.1 Android `GSVA` vault container (keystore / biometric / password modes). */
class LegacyGsvaCodec(private val masterKeyProvider: MasterKeyProvider) {

    class KeystoreUnavailableException(cause: Throwable) :
        SecurityException("系统密钥不可用或已失效，无法解密旧保险库", cause)

    class WrongPasswordException(cause: Throwable) : SecurityException("主密码错误", cause)

    fun isGsva(blob: ByteArray): Boolean =
        blob.size >= HEADER_SIZE && MAGIC.indices.all { blob[it] == MAGIC[it] } &&
            (blob[4] == VERSION_V1 || blob[4] == VERSION_V2)

    /** Returns [MODE_KEYSTORE], [MODE_PASSWORD] or [MODE_BIOMETRIC]. */
    fun readMode(blob: ByteArray): Byte {
        require(isGsva(blob)) { "Invalid vault header" }
        val mode = blob[5]
        require(mode == MODE_KEYSTORE || mode == MODE_PASSWORD || mode == MODE_BIOMETRIC) { "Unknown vault mode" }
        return mode
    }

    /** Decrypts the vault JSON bytes. [password] is required for [MODE_PASSWORD]. */
    fun open(blob: ByteArray, password: String? = null): ByteArray {
        require(isGsva(blob)) { "Invalid vault header" }
        val version = blob[4]
        val mode = blob[5]
        val ivLen = blob[6].toInt() and 0xFF
        require(ivLen != 0 && blob.size >= HEADER_SIZE + ivLen + 16) { "Vault payload truncated" }
        val header = blob.copyOfRange(0, HEADER_SIZE)
        val outerIv = blob.copyOfRange(HEADER_SIZE, HEADER_SIZE + ivLen)
        val outerCt = blob.copyOfRange(HEADER_SIZE + ivLen, blob.size)
        val aad = if (version == VERSION_V1) AAD_OUTER_V1 else AAD_OUTER_V2_PREFIX + header
        val inner = try {
            CryptoUtils.aesGcmDecrypt(masterKeyProvider.getOrCreateKey(), outerIv, outerCt, aad)
        } catch (e: Exception) {
            throw KeystoreUnavailableException(e)
        }
        if (mode != MODE_PASSWORD) return inner

        var keyBytes: ByteArray? = null
        try {
            if (password.isNullOrEmpty()) throw SecurityException("需要主密码解锁保险库")
            require(inner.size >= SALT_LEN + IV_LEN + 16) { "Password vault payload truncated" }
            val salt = inner.copyOfRange(0, SALT_LEN)
            val iv = inner.copyOfRange(SALT_LEN, SALT_LEN + IV_LEN)
            val ct = inner.copyOfRange(SALT_LEN + IV_LEN, inner.size)
            keyBytes = CryptoUtils.pbkdf2Sha256(password, salt, PBKDF2_ITERS, 256)
            return try {
                CryptoUtils.aesGcmDecrypt(keyBytes, iv, ct, AAD_INNER)
            } catch (e: Exception) {
                throw WrongPasswordException(e)
            }
        } finally {
            CryptoUtils.zero(keyBytes)
            CryptoUtils.zero(inner)
        }
    }

    companion object {
        private val MAGIC = byteArrayOf('G'.code.toByte(), 'S'.code.toByte(), 'V'.code.toByte(), 'A'.code.toByte())
        const val VERSION_V1: Byte = 1
        const val VERSION_V2: Byte = 2
        const val MODE_KEYSTORE: Byte = 1
        const val MODE_PASSWORD: Byte = 2
        const val MODE_BIOMETRIC: Byte = 3
        internal const val HEADER_SIZE = 7
        internal const val SALT_LEN = 16
        internal const val IV_LEN = 12
        internal const val PBKDF2_ITERS = 200_000
        internal val AAD_OUTER_V1 = "gssh-android-vault-v1".toByteArray(Charsets.UTF_8)
        internal val AAD_OUTER_V2_PREFIX = "gssh-android-vault-v2:".toByteArray(Charsets.UTF_8)
        internal val AAD_INNER = "gssh-android-vault-pw-v1".toByteArray(Charsets.UTF_8)
    }
}
