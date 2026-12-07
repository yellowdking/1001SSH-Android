package com.gravityssh.app.features.tools

import com.gravityssh.app.core.BuiltinTemplate

const val SSH_PORT_PLACEHOLDER = "__NEW_SSH_PORT__"

fun isSshPortTemplate(tpl: BuiltinTemplate): Boolean =
    tpl.presetId == "tpl-ssh-port" ||
        tpl.id == "tpl-ssh-port" ||
        tpl.command.contains(SSH_PORT_PLACEHOLDER) ||
        tpl.command.contains("read NEW_PORT")

fun resolveSshPortCommand(command: String, port: Int): String {
    val portStr = port.toString()
    var resolved = command.replace(SSH_PORT_PLACEHOLDER, portStr)
    if (resolved == command && resolved.contains("read NEW_PORT")) {
        resolved = resolved.replace(
            Regex("""[^\n]*read\s+NEW_PORT"""),
            "NEW_PORT=\"$portStr\""
        )
        val trimmed = resolved.trim()
        if (!trimmed.startsWith("(")) {
            resolved = "(\n$trimmed\n)"
        }
    }
    return resolved
}
