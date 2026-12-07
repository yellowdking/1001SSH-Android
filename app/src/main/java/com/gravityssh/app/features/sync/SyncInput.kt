package com.gravityssh.app.features.sync

import java.time.OffsetDateTime

private const val SYNC_URI_SCHEME = "synctool://"

/** Trims input; synctool:// URIs additionally lose all whitespace/line breaks (pasted/wrapped QR text). */
internal fun normalizeSyncInput(raw: String): String {
    val trimmed = raw.trim()
    if (!trimmed.startsWith(SYNC_URI_SCHEME, ignoreCase = true)) return trimmed
    val sb = StringBuilder(trimmed.length)
    for (ch in trimmed) {
        if (ch != '\r' && ch != '\n' && ch != '\t' && ch != ' ') sb.append(ch)
    }
    return sb.toString()
}

/** Hides the secret fragment (`#k=...` / `#s=...`) of a synctool:// URI. */
internal fun redactUri(raw: String): String {
    val normalized = normalizeSyncInput(raw)
    val idx = normalized.indexOf('#')
    return if (idx >= 0) normalized.substring(0, idx) + "#***" else normalized
}

/** True for a synctool:// pair URI or an 8-char room code (dashes/spaces ignored). */
internal fun isValidRoomCodeOrPairUri(raw: String): Boolean {
    val normalized = normalizeSyncInput(raw)
    if (normalized.isEmpty()) return false
    if (normalized.startsWith(SYNC_URI_SCHEME, ignoreCase = true)) {
        return normalized.startsWith("${SYNC_URI_SCHEME}pair", ignoreCase = true)
    }
    val clean = normalized.replace("-", "").replace(" ", "")
    return clean.length == 8 && clean.all { it.isLetterOrDigit() }
}

/** RFC3339 timestamp -> epoch seconds; 0 when blank/invalid. */
internal fun parseRfc3339EpochSec(raw: String): Long {
    if (raw.isBlank()) return 0L
    return try {
        OffsetDateTime.parse(raw.trim()).toEpochSecond()
    } catch (_: Exception) {
        0L
    }
}
