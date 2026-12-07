package com.gravityssh.app.features.terminal

/** Local mirror of the shell input line, used to feed Go `suggestCommands` and to detect leading-space/sensitive lines. */
internal data class CompletionEdit(val backspaces: Int, val insertText: String)

data class InputLineState(
    val text: String = "",
    val cursor: Int = 0,
    val dirty: Boolean = false
) {
    val codePointLen: Int
        get() = text.codePointCount(0, text.length)

    val activeQuery: String
        get() = if (dirty || cursor < codePointLen) "" else text
}

internal object TerminalInputLine {
    private const val BP_START = "\u001B[200~"
    private const val BP_END = "\u001B[201~"

    private val PROMPT_DELIMITERS = listOf("# ", "$ ", "% ", "❯ ", "➜ ")

    fun computeCompletionInsert(currentLine: String, targetLine: String): CompletionEdit {
        var i = 0
        val n = minOf(currentLine.length, targetLine.length)
        while (i < n) {
            val c = currentLine.codePointAt(i)
            if (c != targetLine.codePointAt(i)) break
            i += Character.charCount(c)
        }
        return CompletionEdit(currentLine.codePointCount(i, currentLine.length), targetLine.drop(i))
    }

    fun codePointOffset(text: String, cpIndex: Int): Int {
        val total = text.codePointCount(0, text.length)
        val clamped = cpIndex.coerceIn(0, total)
        return text.offsetByCodePoints(0, clamped)
    }

    fun applyState(state: InputLineState, rawData: String): InputLineState {
        var text = state.text
        var cur = state.cursor.coerceIn(0, text.codePointCount(0, text.length))
        var dirty = state.dirty

        var i = 0
        val n = rawData.length
        while (i < n) {
            if (rawData[i] == '\u001B') {
                if (rawData.startsWith(BP_START, i)) {
                    val endIdx = rawData.indexOf(BP_END, i + BP_START.length)
                    if (endIdx < 0) return InputLineState("", 0, dirty = true)
                    val inner = rawData.substring(i + BP_START.length, endIdx)
                    if (inner.any { it.code < 32 || it.code == 127 || it == '\u009B' }) {
                        return InputLineState("", 0, dirty = true)
                    }
                    val charOff = codePointOffset(text, cur)
                    text = text.substring(0, charOff) + inner + text.substring(charOff)
                    cur += inner.codePointCount(0, inner.length)
                    i = endIdx + BP_END.length
                    continue
                }
                val parsed = parseEscapeSequence(rawData, i)
                when (parsed.action) {
                    EscAction.LEFT -> if (!dirty && cur > 0) cur--
                    EscAction.RIGHT -> {
                        val len = text.codePointCount(0, text.length)
                        if (!dirty && cur < len) cur++
                    }
                    EscAction.HOME -> if (!dirty) cur = 0
                    EscAction.END -> if (!dirty) cur = text.codePointCount(0, text.length)
                    EscAction.DELETE -> {
                        val len = text.codePointCount(0, text.length)
                        if (!dirty && cur < len) {
                            val startOff = codePointOffset(text, cur)
                            val endOff = codePointOffset(text, cur + 1)
                            text = text.removeRange(startOff, endOff)
                        }
                    }
                    EscAction.UP_DOWN, EscAction.DIRTY -> {
                        dirty = true
                    }
                }
                i = parsed.nextIndex
                continue
            }

            val cp = rawData.codePointAt(i)
            val step = Character.charCount(cp)
            if (cp == 0x9B) {
                return InputLineState(text, cur, dirty = true)
            }
            when (cp) {
                10, 13, 3, 4 -> {
                    text = ""
                    cur = 0
                    dirty = false
                }
                12 -> {
                    // Ctrl+L (0x0C): clear screen, preserve input line state unchanged!
                }
                9 -> {
                    // Raw shell Tab mutates the remote line via readline/zle completion.
                    dirty = true
                }
                1 -> {
                    // ^A (Home)
                    if (!dirty) cur = 0
                }
                5 -> {
                    // ^E (End)
                    if (!dirty) cur = text.codePointCount(0, text.length)
                }
                11 -> {
                    // ^K (kill to end of line)
                    if (!dirty) {
                        val charOff = codePointOffset(text, cur)
                        text = text.substring(0, charOff)
                    }
                }
                21 -> {
                    // ^U (kill from cursor to start of line)
                    if (!dirty) {
                        val charOff = codePointOffset(text, cur)
                        text = text.substring(charOff)
                        cur = 0
                    }
                }
                127, 8 -> {
                    // Backspace
                    if (!dirty && cur > 0) {
                        val startOff = codePointOffset(text, cur - 1)
                        val endOff = codePointOffset(text, cur)
                        text = text.removeRange(startOff, endOff)
                        cur--
                    }
                }
                23 -> {
                    // ^W (backward-kill-word): bash kills whitespace-delimited words, zsh kills '/' path components.
                    // If the killed span crosses '/', latch dirty = true!
                    if (!dirty && cur > 0) {
                        val endOff = codePointOffset(text, cur)
                        val prefix = text.substring(0, endOff)
                        var idx = prefix.length
                        while (idx > 0 && prefix[idx - 1].isWhitespace()) idx--
                        val wordEnd = idx
                        while (idx > 0 && !prefix[idx - 1].isWhitespace()) idx--
                        val killedWord = prefix.substring(idx, wordEnd)
                        if (killedWord.contains('/')) {
                            dirty = true
                        } else {
                            text = text.removeRange(idx, endOff)
                            cur = text.substring(0, idx).codePointCount(0, idx)
                        }
                    }
                }
                else -> {
                    if (cp >= 32) {
                        if (!dirty) {
                            val charOff = codePointOffset(text, cur)
                            val inserted = String(Character.toChars(cp))
                            text = text.substring(0, charOff) + inserted + text.substring(charOff)
                            cur++
                        }
                    } else {
                        dirty = true
                    }
                }
            }
            i += step
        }
        return InputLineState(text = text, cursor = cur, dirty = dirty)
    }

    /** Backwards-compatible helper returning the active query string after applying [rawData] to [currentLine]. */
    fun apply(currentLine: String, rawData: String): String =
        applyState(InputLineState(currentLine, currentLine.codePointCount(0, currentLine.length), false), rawData).activeQuery

    /**
     * Attempts to resynchronize a `dirty` [InputLineState] from the active terminal cursor row
     * when the row contains a clear shell prompt delimiter (`# `, `$ `, `% `, `❯ `, `➜ `)
     * before [prefixBeforeCursor] and all cells after `cursorCol` are blank.
     */
    fun tryExtractPromptCommand(prefixBeforeCursor: String, trailingAfterCursorBlank: Boolean): InputLineState? {
        if (!trailingAfterCursorBlank || prefixBeforeCursor.isEmpty()) return null
        var bestAfterIdx = -1
        for (delim in PROMPT_DELIMITERS) {
            val idx = prefixBeforeCursor.lastIndexOf(delim)
            if (idx >= 0) {
                val after = idx + delim.length
                if (after > bestAfterIdx) bestAfterIdx = after
            }
        }
        if (bestAfterIdx < 0) return null
        val extracted = prefixBeforeCursor.substring(bestAfterIdx)
        return InputLineState(
            text = extracted,
            cursor = extracted.codePointCount(0, extracted.length),
            dirty = false
        )
    }

    /** Extracts the base command token (e.g. `tmux`, `screen`) from a submitted shell command line. */
    fun extractPrimaryCommandName(commandLine: String): String {
        val trimmed = commandLine.trim()
        if (trimmed.isEmpty()) return ""
        val tokens = trimmed.split(Regex("\\s+"))
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            val eq = tok.indexOf('=')
            if (eq > 0 && tok.substring(0, eq).all { it.isLetterOrDigit() || it == '_' }) {
                i++
                continue
            }
            val base = tok.substringAfterLast('/').lowercase()
            if (base == "command" || base == "exec" || base == "nohup" || base == "time") {
                i++
                continue
            }
            if (base == "sudo" || base == "env") {
                i++
                while (i < tokens.size && tokens[i].startsWith("-")) {
                    val f = tokens[i]
                    i++
                    if (f == "--") break
                    if ((base == "sudo" && f in setOf("-u", "-g", "-C", "-p", "-t", "-h", "-D", "-r", "--user", "--group")) ||
                        (base == "env" && f in setOf("-u", "-C", "--unset", "--chdir"))
                    ) {
                        if (i < tokens.size) i++
                    }
                }
                continue
            }
            return base
        }
        return ""
    }

    private enum class EscAction { LEFT, RIGHT, HOME, END, DELETE, UP_DOWN, DIRTY }
    private data class ParsedEsc(val action: EscAction, val nextIndex: Int)

    private fun parseEscapeSequence(s: String, escIndex: Int): ParsedEsc {
        val n = s.length
        if (escIndex + 1 >= n) return ParsedEsc(EscAction.DIRTY, n)
        val second = s[escIndex + 1]
        if (second == 'O') {
            if (escIndex + 2 >= n) return ParsedEsc(EscAction.DIRTY, n)
            val action = when (s[escIndex + 2]) {
                'D' -> EscAction.LEFT
                'C' -> EscAction.RIGHT
                'H' -> EscAction.HOME
                'F' -> EscAction.END
                'A', 'B' -> EscAction.UP_DOWN
                else -> EscAction.DIRTY
            }
            return ParsedEsc(action, escIndex + 3)
        }
        if (second == '[') {
            var j = escIndex + 2
            while (j < n && s[j].code in 0x30..0x3F) j++
            while (j < n && s[j].code in 0x20..0x2F) j++
            if (j >= n) return ParsedEsc(EscAction.DIRTY, n)
            val params = s.substring(escIndex + 2, j)
            val finalCh = s[j]
            val action = when {
                finalCh == 'D' && params.isEmpty() -> EscAction.LEFT
                finalCh == 'C' && params.isEmpty() -> EscAction.RIGHT
                finalCh == 'H' && params.isEmpty() -> EscAction.HOME
                finalCh == 'F' && params.isEmpty() -> EscAction.END
                finalCh == 'A' || finalCh == 'B' -> EscAction.UP_DOWN
                finalCh == '~' && (params == "1" || params == "7") -> EscAction.HOME
                finalCh == '~' && (params == "4" || params == "8") -> EscAction.END
                finalCh == '~' && params == "3" -> EscAction.DELETE
                else -> EscAction.DIRTY
            }
            return ParsedEsc(action, j + 1)
        }
        return ParsedEsc(EscAction.DIRTY, escIndex + 2)
    }
}
