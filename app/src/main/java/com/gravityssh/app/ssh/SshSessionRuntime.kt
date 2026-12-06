package com.gravityssh.app.ssh

import com.gravityssh.app.model.ServerConfig
import com.gravityssh.app.model.SessionTab
import com.gravityssh.app.terminal.PasteGuard
import com.gravityssh.app.terminal.TerminalSessionController
import com.gravityssh.app.vault.VaultRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import net.schmizz.sshj.connection.channel.direct.Session
import net.schmizz.sshj.sftp.SFTPClient
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicLong

internal class ManagedSession(
    val sessionId: String,
    @Volatile var server: ServerConfig,
    val terminal: TerminalSessionController,
    @Volatile var lastCols: Int = 80,
    @Volatile var lastRows: Int = 24
) {
    @Volatile var conn: ConnectedSsh? = null
    @Volatile var sshSession: Session? = null
    @Volatile var shell: Session.Shell? = null
    @Volatile var sftpClient: SFTPClient? = null
    @Volatile var sshMatchesSftpRootCached: Boolean? = null
    @Volatile var closed: Boolean = false
    @Volatile var lastSentCols: Int = -1
    @Volatile var lastSentRows: Int = -1

    val lifecycleMutex = Mutex()
    val resizeMutex = Mutex()
    val sftpLock = Any()
    val generation = AtomicLong(0L)
    val metricsSampler = HostMetricsSampler(sessionId)

    @Volatile var connectJob: Job? = null
    @Volatile var sftpInitJob: Job? = null
    @Volatile var readerJob: Job? = null
    @Volatile var lastReaderJob: Job? = null
    @Volatile var keepAliveJob: Job? = null
    @Volatile var metricsJob: Job? = null
    @Volatile var scriptJob: Job? = null
    @Volatile var writerJob: Job? = null

    @Volatile private var writeChannel: Channel<ByteArray>? = null

    init {
        terminal.setInputSender(::sendRaw)
    }

    fun scrubCredentials() {
        server = server.copy(
            password = "",
            proxy = server.proxy.copy(password = ""),
            jumpHost = server.jumpHost.copy(password = "")
        )
    }

    fun startWriter(scope: CoroutineScope, sh: Session.Shell) {
        writerJob?.cancel()
        writeChannel?.close()
        val ch = Channel<ByteArray>(Channel.UNLIMITED)
        writeChannel = ch
        writerJob = scope.launch {
            try {
                val out = sh.outputStream
                for (bytes in ch) {
                    if (!isActive || closed) break
                    out.write(bytes)
                    out.flush()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Stream closed
            }
        }
    }

    fun sendRaw(text: String) {
        terminal.onLocalInput(text)
        val ch = writeChannel ?: return
        ch.trySend(text.toByteArray(StandardCharsets.UTF_8))
    }

    fun runPacedScript(scope: CoroutineScope, script: String, autoExecute: Boolean) {
        val normalized = script.replace("\r\n", "\n").replace("\r", "\n")
        if (!autoExecute) {
            val fillPayload = formatSafeFillPayload(normalized, terminal.isBracketedPasteEnabled())
            if (fillPayload.isNotEmpty()) {
                sendRaw(fillPayload)
            }
            return
        }
        val immediate = formatAutoExecImmediatePayload(normalized, terminal.isBracketedPasteEnabled())
        if (immediate != null) {
            if (immediate.isNotEmpty()) {
                sendRaw(immediate)
            }
            return
        }
        val lines = normalized.trim('\n').split('\n')
        if (lines.isEmpty()) return
        scriptJob?.cancel()
        scriptJob = scope.launch {
            for (line in lines) {
                if (!isActive || closed) break
                sendRaw("$line\r")
                delay(35L)
            }
        }
    }

    fun cancelJobs(includeConnect: Boolean = true) {
        if (includeConnect) {
            connectJob?.cancel()
            connectJob = null
        }
        sftpInitJob?.cancel(); sftpInitJob = null
        readerJob?.cancel(); readerJob = null
        keepAliveJob?.cancel(); keepAliveJob = null
        metricsJob?.cancel(); metricsJob = null
        scriptJob?.cancel(); scriptJob = null
        writerJob?.cancel(); writerJob = null
        writeChannel?.close(); writeChannel = null
    }

    fun closeTransportOnly() {
        cancelJobs(includeConnect = false)
        val oldSftp = synchronized(sftpLock) {
            sftpClient.also { sftpClient = null }
        }
        val oldShell = shell.also { shell = null }
        val oldSshSession = sshSession.also { sshSession = null }
        val oldConn = conn.also { conn = null }
        sshMatchesSftpRootCached = null
        lastSentCols = -1
        lastSentRows = -1
        metricsSampler.reset()
        // Close transport first so any in-flight SFTP/channel I/O unblocks immediately
        runCatching { oldConn?.close() }
        runCatching { oldSftp?.close() }
        runCatching { oldShell?.close() }
        runCatching { oldSshSession?.close() }
    }

    fun closeResources() {
        connectJob?.cancel()
        connectJob = null
        closeTransportOnly()
        lastReaderJob = null
    }

    companion object {
        internal fun formatAutoExecImmediatePayload(script: String, bracketedPasteEnabled: Boolean): String? {
            val trimmed = script.replace("\r\n", "\n").replace("\r", "\n").trim('\n')
            if (trimmed.isBlank()) return ""
            if ('\n' !in trimmed) return "$trimmed\r"
            if (bracketedPasteEnabled) {
                val safe = PasteGuard.sanitizePasteText(trimmed).replace("\n", "\r")
                return if (safe.isBlank()) "" else "\u001B[200~$safe\u001B[201~\r"
            }
            val outer = trimmed.trim()
            if (outer.startsWith("(") && outer.endsWith(")")) {
                return "$trimmed\r"
            }
            return null
        }

        internal fun formatSafeFillPayload(script: String, bracketedPasteEnabled: Boolean): String {
            val normalized = script.replace("\r\n", "\n").replace("\r", "\n").trimEnd('\n')
            if (normalized.isEmpty()) return ""
            if ('\n' !in normalized) return normalized
            if (bracketedPasteEnabled) {
                val safe = PasteGuard.sanitizePasteText(normalized).replace("\n", "\r")
                return if (safe.isEmpty()) "" else "\u001B[200~$safe\u001B[201~"
            }
            val parts = normalized.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.isEmpty()) return ""
            val sb = StringBuilder(normalized.length)
            for (i in parts.indices) {
                val part = parts[i]
                if (i > 0) {
                    val prev = parts[i - 1]
                    val needsSemi = !(prev.endsWith(";") || prev.endsWith("&&") || prev.endsWith("||") ||
                        prev.endsWith("|") || prev.endsWith("{") || prev.endsWith("(") ||
                        prev.endsWith("then") || prev.endsWith("do") || prev.endsWith("else") ||
                        prev.endsWith("\\"))
                    sb.append(if (needsSemi) "; " else " ")
                }
                sb.append(part)
            }
            return sb.toString()
        }

        fun createController(
            sessionId: String,
            server: ServerConfig,
            cols: Int,
            rows: Int,
            vault: VaultRepository,
            findTab: (String) -> SessionTab?,
            updateTab: (String, (SessionTab) -> SessionTab) -> Unit,
            onDirDirty: () -> Unit = {}
        ): TerminalSessionController = TerminalSessionController(
            sessionId = sessionId,
            initialCols = cols,
            initialRows = rows,
            keywordHighlightEnabled = { vault.state.value.data.settings.keywordHighlightEnabled },
            onCwdDetected = { dir -> updateTab(sessionId) { it.copy(currentDir = dir) } },
            onCommandCommitted = { cmd ->
                val leadingSpace = cmd.firstOrNull()?.let { it == ' ' || it == '\t' } == true
                if (!leadingSpace && cmd.isNotBlank()) {
                    vault.recordCommand(cmd, server.id, server.name, sessionId)
                }
                findTab(sessionId)?.let { tab ->
                    ShellPathTracker.resolveNextDir(cmd, tab.currentDir, tab.homeDir)?.let { next ->
                        updateTab(sessionId) { it.copy(currentDir = next) }
                    }
                }
                if (!ShellPathTracker.isLikelyReadOnlyCommand(cmd)) {
                    onDirDirty()
                }
            }
        )
    }
}

internal object ShellPathTracker {
    private val WS_RE = Regex("\\s+")
    private val READ_ONLY_CMDS = setOf(
        "ls", "ll", "la", "dir", "cd", "pwd", "cat", "head", "tail", "less", "more",
        "grep", "egrep", "fgrep", "rg", "ag", "find", "locate", "which", "whereis", "type",
        "file", "stat", "wc", "du", "df", "free", "uptime", "uname", "hostname", "whoami",
        "id", "groups", "ps", "top", "htop", "pgrep", "ss", "netstat", "lsof", "ip",
        "ifconfig", "ping", "traceroute", "dig", "nslookup", "host", "echo", "printf",
        "date", "cal", "env", "printenv", "history", "clear", "exit", "logout", "man",
        "help", "tree", "bat", "fd", "jq", "journalctl", "dmesg", "lsblk", "lscpu",
        "lsusb", "lspci"
    )
    private val READ_ONLY_SUBCMDS = mapOf(
        "git" to setOf("status", "log", "diff", "show", "branch", "tag", "remote", "rev-parse"),
        "docker" to setOf("ps", "images", "logs", "stats", "inspect", "version", "info"),
        "systemctl" to setOf("status", "list-units", "list-unit-files", "is-active", "is-enabled")
    )

    private data class ShellToken(
        val value: String,
        val quoted: Boolean
    )

    fun resolveNextDir(command: String, currentDir: String, homeDir: String): String? {
        val segments = splitShellSegments(command)
        if (segments.isEmpty()) return null
        val fallbackHome = homeDir.ifBlank { "/" }
        var tracked = currentDir.ifBlank { fallbackHome }
        var changed = false

        for (seg in segments) {
            if (hasUnquotedPipe(seg)) continue
            val tokens = tokenizeSegment(seg)
            if (tokens.isEmpty() || tokens[0].value != "cd") continue

            val rawArg = extractCdTarget(tokens) ?: return null
            if (rawArg == "~") {
                tracked = SshPathUtils.normalizePosixPath(fallbackHome)
                changed = true
                continue
            }
            if (rawArg.startsWith("~") && !rawArg.startsWith("~/")) {
                return null
            }
            val target = when {
                rawArg.startsWith("~/") -> "${fallbackHome.trimEnd('/')}/${rawArg.removePrefix("~/")}"
                rawArg.startsWith("/") -> rawArg
                else -> "${tracked.trimEnd('/')}/$rawArg"
            }
            tracked = SshPathUtils.normalizePosixPath(target)
            changed = true
        }
        return if (changed) tracked else null
    }

    private fun extractCdTarget(tokens: List<ShellToken>): String? {
        var afterDashDash = false
        val args = ArrayList<ShellToken>(2)
        var i = 1
        while (i < tokens.size) {
            val tk = tokens[i]
            if (!tk.quoted && isShellRedir(tk.value)) {
                if (tk.value in STANDALONE_REDIRS) i++
                i++
                continue
            }
            if (!afterDashDash && !tk.quoted) {
                when {
                    tk.value == "--" -> {
                        afterDashDash = true
                        i++
                        continue
                    }
                    tk.value == "-" -> return null
                    tk.value.startsWith("-") && tk.value.length > 1 -> {
                        if (isCdFlagCluster(tk.value)) {
                            i++
                            continue
                        }
                        return null
                    }
                }
            }
            args.add(tk)
            i++
        }
        if (args.isEmpty()) return "~"
        if (args.size > 1) return null
        val arg = args[0].value
        if (arg.isEmpty()) return null
        if ('$' in arg || '`' in arg || '*' in arg || '?' in arg) return null
        return arg
    }

    private fun splitShellSegments(cmd: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var inSingle = false
        var inDouble = false
        var escaped = false
        fun flush() {
            val s = cur.toString().trim()
            if (s.isNotEmpty()) out.add(s)
            cur.setLength(0)
        }
        var i = 0
        val n = cmd.length
        while (i < n) {
            val ch = cmd[i]
            if (escaped) {
                cur.append(ch)
                escaped = false
                i++
                continue
            }
            if (inSingle) {
                if (ch == '\'') inSingle = false
                cur.append(ch)
                i++
                continue
            }
            if (ch == '\\') {
                cur.append(ch)
                escaped = true
                i++
                continue
            }
            if (inDouble) {
                if (ch == '"') inDouble = false
                cur.append(ch)
                i++
                continue
            }
            when (ch) {
                '\'' -> { inSingle = true; cur.append(ch) }
                '"' -> { inDouble = true; cur.append(ch) }
                ';', '\n' -> flush()
                '&' -> if (i + 1 < n && cmd[i + 1] == '&') { flush(); i++ } else cur.append(ch)
                '|' -> if (i + 1 < n && cmd[i + 1] == '|') { flush(); i++ } else cur.append(ch)
                else -> cur.append(ch)
            }
            i++
        }
        flush()
        return out
    }

    private fun hasUnquotedPipe(seg: String): Boolean {
        var inSingle = false
        var inDouble = false
        var escaped = false
        for (ch in seg) {
            if (escaped) { escaped = false; continue }
            if (inSingle) { if (ch == '\'') inSingle = false; continue }
            if (ch == '\\') { escaped = true; continue }
            if (inDouble) { if (ch == '"') inDouble = false; continue }
            when (ch) {
                '\'' -> inSingle = true
                '"' -> inDouble = true
                '|' -> return true
            }
        }
        return false
    }

    private fun tokenizeSegment(seg: String): List<ShellToken> {
        val out = ArrayList<ShellToken>()
        val cur = StringBuilder()
        var hasTok = false
        var quoted = false
        var inSingle = false
        var inDouble = false
        var escaped = false
        fun flush() {
            if (hasTok) {
                out.add(ShellToken(cur.toString(), quoted))
                cur.setLength(0)
                hasTok = false
                quoted = false
            }
        }
        var i = 0
        val n = seg.length
        while (i < n) {
            val ch = seg[i]
            if (escaped) {
                cur.append(ch)
                hasTok = true
                escaped = false
                i++
                continue
            }
            if (inSingle) {
                if (ch == '\'') inSingle = false else cur.append(ch)
                i++
                continue
            }
            if (inDouble) {
                if (ch == '\\' && i + 1 < n && seg[i + 1] in "\"\\$`") {
                    cur.append(seg[++i])
                } else if (ch == '"') {
                    inDouble = false
                } else {
                    cur.append(ch)
                }
                i++
                continue
            }
            when (ch) {
                ' ', '\t' -> flush()
                '\\' -> { escaped = true; hasTok = true }
                '\'' -> { inSingle = true; hasTok = true; quoted = true }
                '"' -> { inDouble = true; hasTok = true; quoted = true }
                else -> { cur.append(ch); hasTok = true }
            }
            i++
        }
        flush()
        return out
    }

    private fun isCdFlagCluster(tok: String): Boolean {
        if (tok.length < 2 || tok[0] != '-') return false
        for (i in 1 until tok.length) {
            val c = tok[i]
            if (c != 'L' && c != 'P' && c != 'e' && c != '@') return false
        }
        return true
    }

    private fun isShellRedir(tok: String): Boolean {
        if (tok.isEmpty()) return false
        val rest = if (tok[0] in '0'..'9' || tok[0] == '&') tok.substring(1) else tok
        return rest.startsWith(">") || rest.startsWith("<")
    }

    private val STANDALONE_REDIRS = setOf(">", ">>", "<", "1>", "1>>", "2>", "2>>", "&>", "&>>")

    fun isLikelyReadOnlyCommand(command: String): Boolean {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return true
        if (trimmed.any { it == '>' || it == ';' || it == '|' || it == '&' || it == '`' } || trimmed.contains("$(")) {
            return false
        }
        val tokens = trimmed.split(WS_RE)
        val cmd = tokens.firstOrNull()?.substringAfterLast('/') ?: return true
        if (cmd in READ_ONLY_CMDS) return true
        val allowedSubs = READ_ONLY_SUBCMDS[cmd] ?: return false
        val sub = tokens.getOrNull(1) ?: return false
        return sub in allowedSubs
    }
}
