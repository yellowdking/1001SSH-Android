package com.ssh1001.app.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

interface MasterKeyProvider {
    fun getOrCreateKey(): SecretKey
    fun resetMasterKey() {}
}

class AndroidKeystoreMasterKeyProvider(
    private val alias: String = DEFAULT_ALIAS
) : MasterKeyProvider {
    override fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(alias, null) as? SecretKey
        if (existing != null) return existing

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        gen.init(spec)
        return gen.generateKey()
    }

    override fun resetMasterKey() {
        runCatching {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (ks.containsAlias(alias)) {
                ks.deleteEntry(alias)
            }
            if (ks.containsAlias(LEGACY_BIOMETRIC_AUTH_ALIAS)) {
                ks.deleteEntry(LEGACY_BIOMETRIC_AUTH_ALIAS)
            }
        }
    }

    companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_ALIAS = "Ssh1001VaultMasterKey"
        private const val LEGACY_BIOMETRIC_AUTH_ALIAS = "Ssh1001VaultBiometricAuthKey"
    }
}
