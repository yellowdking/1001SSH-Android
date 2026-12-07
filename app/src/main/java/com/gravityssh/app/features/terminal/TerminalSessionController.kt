package com.gravityssh.app.features.terminal

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class TerminalSessionController(
    val sessionId: String,
    initialCols: Int = 80,
    initialRows: Int = 24,
    private val initialTmuxAutoAttach: Boolean = false,
    private val keywordHighlightEnabled: () -> Boolean = { true },
    private val onCwdDetected: (String) -> Unit = {},
    private val onCommandCommitted: (String) -> Unit = {},
    onSendInput: (String) -> Unit = {},
    onSendReply: ((String) -> Unit)? = null
) {
    val buffer = TerminalBuffer(initialCols, initialRows)

    @Volatile
    private var inputSender: (String) -> Unit = onSendInput

    @Volatile
    private var replySender: ((String) -> Unit)? = onSendReply

    private val outputLock = Any()

    private val parser = AnsiParser(
        buffer = buffer,
        onCwdChanged = onCwdDetected,
        onReply = { reply -> (replySender ?: inputSender)(reply) }
    )
    private val highlighter = KeywordHighlighter.Session()

    private val frameSeq = AtomicLong(0L)
    private val lastFrameEmitNs = AtomicLong(0L)
    private val pendingEmit = AtomicBoolean(false)

    private val _frameVersion = MutableStateFlow(0L)
    val frameVersion: StateFlow<Long> = _frameVersion.asStateFlow()

    private val _inputLineState = MutableStateFlow(InputLineState())
    val inputLineState: StateFlow<InputLineState> = _inputLineState.asStateFlow()

    private val _currentInputLine = MutableStateFlow("")
    val currentInputLine: StateFlow<String> = _currentInputLine.asStateFlow()

    val committedLine: String
        get() = _inputLineState.value.activeQuery

    private val _bracketedPaste = MutableStateFlow(false)
    val bracketedPaste: StateFlow<Boolean> = _bracketedPaste.asStateFlow()

    private val _alternateScreen = MutableStateFlow(false)
    val alternateScreen: StateFlow<Boolean> = _alternateScreen.asStateFlow()

    private val _tuiSuppressed = MutableStateFlow(false)
    val tuiSuppressed: StateFlow<Boolean> = _tuiSuppressed.asStateFlow()

    private val _nanoDetected = MutableStateFlow(false)
    val nanoDetected: StateFlow<Boolean> = _nanoDetected.asStateFlow()

    private val _awaitingSecret = MutableStateFlow(false)
    val awaitingSecret: StateFlow<Boolean> = _awaitingSecret.asStateFlow()

    @Volatile
    private var lineHasLeadingSpace = false

    @Volatile
    private var isMultiplexerAlt = initialTmuxAutoAttach

    @Volatile
    private var lastSubmittedPrimaryCmd = ""

    fun setInputSender(sender: (String) -> Unit) {
        inputSender = sender
    }

    fun setTmuxAutoAttach(enabled: Boolean) {
        if (enabled) {
            isMultiplexerAlt = true
            syncModeFlows()
        }
    }

    fun onRemoteOutput(rawText: String) {
        if (rawText.isEmpty()) return
        synchronized(outputLock) {
            val wasAlt = buffer.isAltScreen
            val pendingPrefix = highlighter.peekPending().ifEmpty { parser.pendingEscapePrefix() }
            val combinedCheck = if (pendingPrefix.isEmpty()) rawText else pendingPrefix + rawText
            val skipHighlight = wasAlt || TerminalModes.containsAltScreenEnter(combinedCheck)
            val processed = if (skipHighlight) {
                val pending = highlighter.flushAndReset()
                if (pending.isEmpty()) rawText else pending + rawText
            } else if (keywordHighlightEnabled()) {
                highlighter.highlight(rawText)
            } else {
                val pending = highlighter.flushPending()
                if (pending.isEmpty()) rawText else pending + rawText
            }
            if (processed.isNotEmpty()) {
                parser.feed(processed)
                val nowAlt = buffer.isAltScreen
                if (!wasAlt && nowAlt) {
                    if (initialTmuxAutoAttach || lastSubmittedPrimaryCmd == "tmux" || lastSubmittedPrimaryCmd == "screen") {
                        isMultiplexerAlt = true
                    }
                } else if (wasAlt && !nowAlt) {
                    isMultiplexerAlt = initialTmuxAutoAttach
                    lastSubmittedPrimaryCmd = ""
                }
                syncModeFlows()
                inspectCursorRowForSecretAndResync()
                notifyFrameUpdated(immediate = false)
            }
        }
    }

    fun resetForReconnect(notice: String? = null) {
        synchronized(outputLock) {
            highlighter.reset()
            buffer.synchronizedBuffer {
                parser.reset()
            }
            buffer.resetForReconnect()
            isMultiplexerAlt = initialTmuxAutoAttach
            lastSubmittedPrimaryCmd = ""
            updateInputState(InputLineState())
            lineHasLeadingSpace = false
            _awaitingSecret.value = false
            syncModeFlows()
            if (!notice.isNullOrEmpty()) {
                parser.feed(notice)
                syncModeFlows()
            }
            notifyFrameUpdated(immediate = true)
        }
    }

    fun onLocalInput(data: String) {
        if (data.isEmpty()) return
        var curState = _inputLineState.value
        if (curState.dirty && data.any { it.code >= 32 && it != '\u007F' && it != '\u009B' }) {
            tryResyncDirtyFromBuffer()?.let { curState = it }
        }

        val isBracketedPastePayload = data.length >= 12 &&
            data.startsWith("\u001B[200~") &&
            data.endsWith("\u001B[201~")

        if (isBracketedPastePayload) {
            val inner = data.substring(6, data.length - 6)
            if (curState.text.isEmpty() && !curState.dirty && !lineHasLeadingSpace &&
                inner.firstOrNull()?.let { it == ' ' || it == '\t' } == true &&
                inner.none { it == '\r' || it == '\n' }
            ) {
                lineHasLeadingSpace = true
            }
            val next = TerminalInputLine.applyState(curState, data)
            updateInputState(next)
            if (next.text.isEmpty() && !next.dirty) {
                lineHasLeadingSpace = false
            }
            return
        }

        val hasLineBreak = data.contains('\r') || data.contains('\n')
        if (!hasLineBreak) {
            if (curState.text.isEmpty() && !curState.dirty && !lineHasLeadingSpace && (data[0] == ' ' || data[0] == '\t')) {
                lineHasLeadingSpace = true
            }
            val next = TerminalInputLine.applyState(curState, data)
            updateInputState(next)
            if (data.any { it == '\u0003' || it == '\u0004' || it == '\u0015' }) {
                lineHasLeadingSpace = false
            } else if (next.text.isEmpty() && !next.dirty && !(curState.text.isEmpty() && data.all { it == '\t' })) {
                lineHasLeadingSpace = false
            }
            return
        }

        var segStart = 0
        var i = 0
        val n = data.length
        while (i < n) {
            val ch = data[i]
            if (ch == '\r' || ch == '\n') {
                val seg = data.substring(segStart, i)
                val segLeading = lineHasLeadingSpace ||
                    (curState.text.isEmpty() && !curState.dirty && seg.firstOrNull()?.let { it == ' ' || it == '\t' } == true)
                val endState = if (seg.isNotEmpty()) {
                    TerminalInputLine.applyState(curState, seg)
                } else {
                    curState
                }
                val rawLine = if (endState.dirty) {
                    tryResyncDirtyFromBuffer()?.text.orEmpty()
                } else {
                    endState.text
                }
                val hasLeadingSpace = segLeading ||
                    rawLine.firstOrNull()?.let { it == ' ' || it == '\t' } == true
                val committed = rawLine.trim()
                if (committed.isNotEmpty()) {
                    if (!buffer.isAltScreen) {
                        lastSubmittedPrimaryCmd = TerminalInputLine.extractPrimaryCommandName(committed)
                    }
                    if (!computeTuiSuppressed() && !hasLeadingSpace && !isSensitivePromptActive()) {
                        onCommandCommitted(committed)
                    }
                }
                curState = InputLineState()
                lineHasLeadingSpace = false
                _awaitingSecret.value = false
                if (ch == '\r' && i + 1 < n && data[i + 1] == '\n') {
                    i += 2
                } else {
                    i++
                }
                segStart = i
            } else {
                i++
            }
        }
        if (segStart < n) {
            val tail = data.substring(segStart)
            if (tail[0] == ' ' || tail[0] == '\t') {
                lineHasLeadingSpace = true
            }
            val next = TerminalInputLine.applyState(curState, tail)
            updateInputState(next)
            if (tail.any { it == '\u0003' || it == '\u0004' || it == '\u0015' }) {
                lineHasLeadingSpace = false
            } else if (next.text.isEmpty() && !next.dirty && !tail.all { it == '\t' }) {
                lineHasLeadingSpace = false
            }
        } else {
            updateInputState(InputLineState())
            lineHasLeadingSpace = false
        }
    }

    private fun updateInputState(next: InputLineState) {
        _inputLineState.value = next
        _currentInputLine.value = next.activeQuery
    }

    private fun inspectCursorRowForSecretAndResync() {
        if (computeTuiSuppressed()) {
            _awaitingSecret.value = false
            return
        }
        val row = buffer.inspectActiveCursorRow()
        val prefixTrimmed = row.prefixBeforeCursor.trimEnd()
        val promptCtx = if (prefixTrimmed.isEmpty()) {
            row.prevLineTrimmed
        } else if (row.prevLineTrimmed.isNotEmpty() &&
            (prefixTrimmed.endsWith(":") || prefixTrimmed.endsWith("：") || prefixTrimmed.endsWith("?"))
        ) {
            "${row.prevLineTrimmed} $prefixTrimmed"
        } else {
            prefixTrimmed
        }
        val secret = isSecretPromptLine(row.prefixBeforeCursor) || isSensitivePromptText(promptCtx)
        _awaitingSecret.value = secret
        if (secret) return

        if (_inputLineState.value.dirty) {
            TerminalInputLine.tryExtractPromptCommand(row.prefixBeforeCursor, row.trailingBlank)?.let { resynced ->
                updateInputState(resynced)
                lineHasLeadingSpace = resynced.text.firstOrNull()?.let { it == ' ' || it == '\t' } == true
            }
        }
    }

    private fun tryResyncDirtyFromBuffer(): InputLineState? {
        if (computeTuiSuppressed()) return null
        val row = buffer.inspectActiveCursorRow()
        if (isSecretPromptLine(row.prefixBeforeCursor)) return null
        val resynced = TerminalInputLine.tryExtractPromptCommand(row.prefixBeforeCursor, row.trailingBlank) ?: return null
        updateInputState(resynced)
        lineHasLeadingSpace = resynced.text.firstOrNull()?.let { it == ' ' || it == '\t' } == true
        return resynced
    }

    private fun isSensitivePromptActive(): Boolean =
        _awaitingSecret.value || isSensitivePromptText(buffer.currentPromptContext())

    private fun computeTuiSuppressed(): Boolean {
        val alt = buffer.isAltScreen
        val appKeys = buffer.applicationCursorKeys
        return (alt && !isMultiplexerAlt) || (alt && isMultiplexerAlt && appKeys)
    }

    fun isTuiSuppressed(): Boolean = computeTuiSuppressed()

    fun resize(cols: Int, rows: Int) {
        buffer.resize(cols, rows)
        syncModeFlows()
        notifyFrameUpdated(immediate = true)
    }

    fun snapshot(scrollOffset: Int = 0): TerminalSnapshot = buffer.snapshot(scrollOffset)

    fun extractPlainText(scrollOffset: Int = 0): String = buffer.extractPlainText(scrollOffset)

    fun isBracketedPasteEnabled(): Boolean = buffer.bracketedPaste

    fun isAlternateScreen(): Boolean = buffer.isAltScreen

    fun isNanoDetected(): Boolean = buffer.isNanoScreenHint()

    fun isApplicationCursorKeys(): Boolean = buffer.applicationCursorKeys

    fun isMouseTrackingEnabled(): Boolean = buffer.mouseTrackingEnabled

    fun isSgrMouseMode(): Boolean = buffer.sgrMouseMode

    fun cursorPosition(): Pair<Int, Int> = buffer.cursorPosition()

    fun screenSize(): Pair<Int, Int> = buffer.screenSize()

    fun arrowSequence(dir: CursorDir): String =
        TerminalModes.arrowSequence(dir, buffer.applicationCursorKeys)

    fun sendArrow(dir: CursorDir, repeat: Int = 1): String {
        if (repeat <= 0) return ""
        val seq = arrowSequence(dir).repeat(repeat.coerceAtMost(500))
        inputSender(seq)
        return seq
    }

    fun sendSgrMouseTap(col0Based: Int, row0Based: Int): String {
        val (rows, cols) = buffer.screenSize()
        val seq = TerminalModes.sgrMouseTapSequence(col0Based, row0Based, cols, rows)
        inputSender(seq)
        return seq
    }

    fun sendAltScreenScroll(linesUp: Int, col0Based: Int = 0, row0Based: Int = 0): String {
        if (linesUp == 0) return ""
        val wheelUp = linesUp > 0
        val count = kotlin.math.abs(linesUp).coerceAtMost(12)
        val seq = if (buffer.mouseTrackingEnabled && buffer.sgrMouseMode) {
            val (rows, cols) = buffer.screenSize()
            TerminalModes.sgrMouseWheelSequence(wheelUp, col0Based, row0Based, cols, rows, count)
        } else {
            val dir = if (wheelUp) CursorDir.UP else CursorDir.DOWN
            arrowSequence(dir).repeat(count)
        }
        if (seq.isNotEmpty()) {
            inputSender(seq)
        }
        return seq
    }

    private fun syncModeFlows() {
        _bracketedPaste.value = buffer.bracketedPaste
        val alt = buffer.isAltScreen
        _alternateScreen.value = alt
        _tuiSuppressed.value = computeTuiSuppressed()
        _nanoDetected.value = if (alt) buffer.isNanoScreenHint() else false
    }

    private fun notifyFrameUpdated(immediate: Boolean) {
        val next = frameSeq.incrementAndGet()
        if (immediate) {
            lastFrameEmitNs.set(System.nanoTime())
            pendingEmit.set(false)
            _frameVersion.value = next
            return
        }
        val now = System.nanoTime()
        val prev = lastFrameEmitNs.get()
        if (prev == 0L || now - prev >= FRAME_COALESCE_NS) {
            if (lastFrameEmitNs.compareAndSet(prev, now)) {
                pendingEmit.set(false)
                _frameVersion.value = next
                return
            }
        }
        if (pendingEmit.compareAndSet(false, true)) {
            val remainingMs = ((FRAME_COALESCE_NS - (now - lastFrameEmitNs.get())).coerceAtLeast(1_000_000L) + 999_999L) / 1_000_000L
            frameFlushExecutor.schedule({
                pendingEmit.set(false)
                lastFrameEmitNs.set(System.nanoTime())
                _frameVersion.value = frameSeq.get()
            }, remainingMs.coerceIn(1L, 16L), TimeUnit.MILLISECONDS)
        }
    }

    companion object {
        private const val FRAME_COALESCE_NS = 16_000_000L
        private val SENSITIVE_PROMPT_RE = Regex(
            "(?i)(?:\\[sudo\\]|password|passphrase|passcode|passwd|pin\\s*code|\\bpin\\b|otp|one[- ]?time|2fa|two[- ]?factor|mfa|totp|authenticator|verification\\s*code|auth(?:entication)?\\s*code|security\\s*code|token|secret|密码|口令|动态码|验证码)[^\\r\\n]{0,80}[:：?]\\s*$"
        )
        private val SECRET_LINE_KEYWORDS_RE = Regex(
            "(?i)(?:\\[sudo\\][^\\r\\n]{0,80}|\\bpassword\\s*[:：]|\\bpassphrase\\s*[:：]|密码\\s*[:：]?|口令\\s*[:：]?|验证码\\s*[:：]?)"
        )
        private val SHELL_PROMPT_MARKER_RE = Regex("(?:#|\\$|%|❯|➜)\\s")

        private val frameFlushExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "TerminalFrameCoalescer").apply { isDaemon = true }
        }

        internal fun isSensitivePromptText(text: String): Boolean {
            if (text.isBlank()) return false
            if (SHELL_PROMPT_MARKER_RE.containsMatchIn(text)) return false
            return SENSITIVE_PROMPT_RE.containsMatchIn(text.trimEnd())
        }

        internal fun isSecretPromptLine(prefixBeforeCursor: String): Boolean {
            val trimmed = prefixBeforeCursor.trimEnd()
            if (trimmed.isEmpty()) return false
            // Do not falsely flag ordinary shell command lines like `user@host:~$ grep password:`!
            if (SHELL_PROMPT_MARKER_RE.containsMatchIn(prefixBeforeCursor)) return false
            return SENSITIVE_PROMPT_RE.containsMatchIn(trimmed) || SECRET_LINE_KEYWORDS_RE.containsMatchIn(trimmed)
        }
    }
}
