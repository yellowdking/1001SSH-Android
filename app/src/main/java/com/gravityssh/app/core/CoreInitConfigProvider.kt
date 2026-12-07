package com.gravityssh.app.core

/** Builds the core init config (creating the hardware-sealed device key on first launch). */
interface CoreInitConfigProvider {
    /** Throws when the sealed device key cannot be opened. */
    fun get(): CoreInitConfig

    /** Moves the unreadable Go vault aside and drops the sealed device key so a fresh one is generated. */
    fun discardLocalVault()
}
