package com.gravityssh.app.features.sftp

import com.gravityssh.app.core.ServerView

internal fun parseModeStringToOctal(modeStr: String, isDir: Boolean): String {
    val s = modeStr.trim()
    if (s.length >= 10) {
        val perm = s.takeLast(9)
        var d1 = 0
        var d2 = 0
        var d3 = 0
        if (perm[0] == 'r') d1 += 4
        if (perm[1] == 'w') d1 += 2
        if (perm[2] == 'x' || perm[2] == 's') d1 += 1
        if (perm[3] == 'r') d2 += 4
        if (perm[4] == 'w') d2 += 2
        if (perm[5] == 'x' || perm[5] == 's') d2 += 1
        if (perm[6] == 'r') d3 += 4
        if (perm[7] == 'w') d3 += 2
        if (perm[8] == 'x' || perm[8] == 't') d3 += 1
        return "$d1$d2$d3"
    }
    return if (isDir) "755" else "644"
}

internal fun resolvePeerDefaultDstDir(
    targetServer: ServerView?,
    activeSessionCwds: Map<String, String> = emptyMap()
): String {
    if (targetServer == null) return "/tmp"
    val sessionCwd = activeSessionCwds[targetServer.id]?.trim().orEmpty()
    if (sessionCwd.isNotEmpty() && sessionCwd.startsWith("/")) return sessionCwd
    val defaultPath = targetServer.defaultRemotePath.trim()
    if (defaultPath.isNotEmpty() && defaultPath.startsWith("/")) return defaultPath
    return "/tmp"
}
