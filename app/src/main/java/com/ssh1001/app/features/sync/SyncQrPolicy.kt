package com.ssh1001.app.features.sync

enum class SyncQrKind {
    PAIR,
    RELAY,
    ANY
}

internal fun isValidSsh1001QrPayload(
    raw: String,
    kind: SyncQrKind = SyncQrKind.ANY
): Boolean {
    val trimmed = normalizeSyncInput(raw)
    if (trimmed.isEmpty()) return false
    return when (kind) {
        SyncQrKind.PAIR -> isValidSynctoolPairUri(trimmed)
        SyncQrKind.RELAY -> isValidSynctoolRelayUri(trimmed)
        SyncQrKind.ANY -> isValidSynctoolPairUri(trimmed) || isValidSynctoolRelayUri(trimmed)
    }
}
