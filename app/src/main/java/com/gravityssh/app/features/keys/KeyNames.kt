package com.gravityssh.app.features.keys

private const val MAX_KEY_NAME_CHARS = 128

internal fun sanitizeSshKeyName(raw: String): String {
    val stripped = buildString(raw.length) {
        for (ch in raw) {
            if (ch == '\u0000' || ch == '\r' || ch == '\n' || ch == '\u007F') continue
            if (ch == '\t') {
                append(' ')
            } else if (ch.code >= 0x20) {
                append(ch)
            }
        }
    }.trim()
    if (stripped.codePointCount(0, stripped.length) <= MAX_KEY_NAME_CHARS) {
        return stripped
    }
    val endIdx = stripped.offsetByCodePoints(0, MAX_KEY_NAME_CHARS)
    return stripped.substring(0, endIdx).trimEnd()
}

internal fun suggestImportedKeyName(rawFileName: String?): String {
    if (rawFileName.isNullOrBlank()) return ""
    val leaf = rawFileName
        .replace('\\', '/')
        .substringAfterLast('/')
        .substringAfterLast(':')
        .trim()
    if (leaf.isEmpty() || leaf == "." || leaf == "..") return ""
    val withoutExt = when {
        leaf.endsWith(".pem", ignoreCase = true) && leaf.length > 4 -> leaf.dropLast(4)
        leaf.endsWith(".key", ignoreCase = true) && leaf.length > 4 -> leaf.dropLast(4)
        else -> leaf
    }
    val clean = sanitizeSshKeyName(withoutExt)
    return if (clean == "." || clean == "..") "" else clean
}
