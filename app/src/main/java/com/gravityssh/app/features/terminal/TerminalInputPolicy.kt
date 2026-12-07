package com.gravityssh.app.features.terminal

import com.gravityssh.app.features.terminal.PasteGuard
import com.gravityssh.app.features.terminal.PasteInspection

private val BRACKETED_PASTE_SEQ_RE = Regex("(?:\\u001B\\[|\\u009B)20[01]~")

private val IME_HIDDEN_OR_CTRL_RE = Regex(
    "[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F\\u007F-\\u009F\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2069\\uFEFF]"
)

internal fun formatPastePayload(text: String, bracketedPaste: Boolean): String {
    var clean = PasteGuard.sanitizePasteText(text)
    // Defense-in-depth loop-strip against nested ESC/C1 bracketed-paste breakout payloads
    while (BRACKETED_PASTE_SEQ_RE.containsMatchIn(clean)) {
        clean = clean.replace(BRACKETED_PASTE_SEQ_RE, "")
    }
    if (clean.isEmpty()) return ""
    // Convert LF -> CR before wrapping bracketed paste so raw TTY editors (e.g. nano) never see 0x0A (^J Justify)
    val crNormalized = clean.replace("\n", "\r")
    return if (bracketedPaste) "\u001B[200~$crNormalized\u001B[201~" else crNormalized
}

internal fun requestClipboardPaste(
    clip: String,
    guardEnabled: Boolean,
    bracketedPaste: Boolean,
    onEmptyToast: (String) -> Unit,
    onDeliver: (String) -> Unit,
    onConfirmNeeded: (String, PasteInspection) -> Unit
) {
    if (clip.isEmpty()) {
        onEmptyToast("剪贴板为空")
    } else if (guardEnabled) {
        val insp = PasteGuard.inspect(clip, bracketedPaste)
        if (insp.needsConfirm) onConfirmNeeded(clip, insp) else onDeliver(clip)
    } else {
        onDeliver(clip)
    }
}

internal fun normalizeImeNewlinesToCr(text: String): String =
    text.replace("\r\n", "\n").replace('\n', '\r')

internal fun shouldRouteImeDeltaAsPaste(delta: String, wasComposing: Boolean): Boolean {
    if (delta.contains('\n') || delta.contains('\r') || IME_HIDDEN_OR_CTRL_RE.containsMatchIn(delta)) return true
    if (wasComposing || delta.length <= 1) return false
    return delta.codePointCount(0, delta.length) > 1
}

internal fun dispatchTouchScrollSteps(
    stepsUp: Int,
    isAltScreen: Boolean,
    currentScrollOffset: Int,
    scrollbackSize: Int,
    row: Int,
    col: Int,
    onScrollOffsetChange: (Int) -> Unit,
    onAltScreenScroll: (linesUp: Int, row: Int, col: Int) -> Unit
) {
    if (stepsUp == 0) return
    if (isAltScreen) {
        onAltScreenScroll(stepsUp, row, col)
    } else {
        onScrollOffsetChange((currentScrollOffset + stepsUp).coerceIn(0, scrollbackSize))
    }
}
