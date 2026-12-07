package com.gravityssh.app.features.sftp

internal fun sanitizeUploadDisplayName(raw: String?): String {
    if (raw.isNullOrBlank() || '\u0000' in raw) return "upload.bin"
    val leaf = raw.replace('\\', '/').substringAfterLast('/').trim()
    val clean = leaf.filter { ch -> ch >= ' ' && ch != '\u007F' && ch != '/' && ch != '\\' && ch != '\u0000' }
    return if (clean.isEmpty() || clean == "." || clean == "..") "upload.bin" else clean
}
