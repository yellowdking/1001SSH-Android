package com.gravityssh.app.core

/** Implemented by every slice store that holds vault-derived data. */
interface VaultAware {
    /** Vault became unlocked (or initialised unlocked): load data from the core. */
    fun onVaultUnlocked()

    /** Vault locked: drop all decrypted/derived state immediately. */
    fun onVaultLocked()
}
