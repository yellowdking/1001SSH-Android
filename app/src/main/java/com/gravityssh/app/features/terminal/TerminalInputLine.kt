package com.gravityssh.app.features.terminal

/** Local mirror of the shell input line, used to feed Go `suggestCommands` and to detect leading-space/sensitive lines. */
internal data class CompletionEdit(val backspaces: Int, val insertText: String)

internal object TerminalInputLine {
    private val WORD_TAIL = Regex("\\S+\\s*$")
    private const val BP_START = "\u001B[200~"
    private const val BP_END = "\u001B[201~"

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

    fun apply(currentLine: String, rawData: String): String {
        var acc = currentLine
        var i = 0
        val n = rawData.length
        while (i < n) {
            val ch = rawData[i]
            val c = ch.code
            if (ch == '\u001B') {
                if (rawData.startsWith(BP_START, i)) {
                    val endIdx = rawData.indexOf(BP_END, i + BP_START.length)
                    if (endIdx < 0) return ""
                    val inner = rawData.substring(i + BP_START.length, endIdx)
                    if (inner.any { it.code < 32 || it.code == 127 || it == '\u009B' }) return ""
                    acc += inner
                    i = endIdx + BP_END.length
                    continue
                }
                return ""
            }
            if (ch == '\u009B') return ""
            when (c) {
                10, 13, 3, 4, 21, 9 -> acc = ""
                127, 8 -> if (acc.isNotEmpty()) acc = acc.take(acc.offsetByCodePoints(acc.length, -1))
                23 -> acc = acc.replace(WORD_TAIL, "")
                else -> if (c >= 32) acc += ch else return ""
            }
            i++
        }
        return acc
    }
}
