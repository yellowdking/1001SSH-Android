package com.gravityssh.app.features.terminal

import com.gravityssh.app.features.terminal.PasteGuard
import com.gravityssh.app.features.terminal.PasteInspection
import com.gravityssh.app.features.terminal.PasteWarningKind
import com.gravityssh.app.features.terminal.TerminalSessionController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalPasteAndScrollRegressionTest {

    @Test
    fun formatPastePayloadNormalizesCrAndPreservesLeadingSpacesAndTabsInNano() {
        val pySnippetCrLf = "    def foo():\r\n\t\treturn 1\r\n    foo()"
        val pySnippetLf = "    def foo():\n\t\treturn 1\n    foo()"
        val pySnippetCr = "    def foo():\r\t\treturn 1\r    foo()"

        val expectedBracketed = "\u001B[200~    def foo():\r\t\treturn 1\r    foo()\u001B[201~"
        val expectedUnbracketed = "    def foo():\r\t\treturn 1\r    foo()"

        for (variant in listOf(pySnippetCrLf, pySnippetLf, pySnippetCr)) {
            val wireBracketed = formatPastePayload(variant, bracketedPaste = true)
            assertEquals(expectedBracketed, wireBracketed)
            assertFalse("Bracketed paste must never emit 0x0A (^J Justify in nano)", wireBracketed.contains('\n'))

            val wireUnbracketed = formatPastePayload(variant, bracketedPaste = false)
            assertEquals(expectedUnbracketed, wireUnbracketed)
            assertFalse("Unbracketed paste must never emit 0x0A (^J Justify in nano)", wireUnbracketed.contains('\n'))
        }

        // End-to-end PasteGuard -> confirm/deliver -> formatPastePayload preserves indentation verbatim
        var deliveredPayload: String? = null
        var pendingConfirm: Pair<String, PasteInspection>? = null
        requestClipboardPaste(
            clip = pySnippetCrLf,
            guardEnabled = true,
            bracketedPaste = true,
            onEmptyToast = {},
            onDeliver = { deliveredPayload = formatPastePayload(it, bracketedPaste = true) },
            onConfirmNeeded = { raw, insp -> pendingConfirm = raw to insp }
        )
        assertNull(pendingConfirm)
        assertEquals(expectedBracketed, deliveredPayload)

        // Unbracketed multi-line paste triggers PasteGuard confirmation, and confirming preserves indent + CR wire bytes
        deliveredPayload = null
        requestClipboardPaste(
            clip = pySnippetCrLf,
            guardEnabled = true,
            bracketedPaste = false,
            onEmptyToast = {},
            onDeliver = { deliveredPayload = formatPastePayload(it, bracketedPaste = false) },
            onConfirmNeeded = { raw, insp -> pendingConfirm = raw to insp }
        )
        assertNull(deliveredPayload)
        assertTrue(pendingConfirm != null && pendingConfirm!!.second.needsConfirm)
        val confirmedWire = formatPastePayload(pendingConfirm!!.first, bracketedPaste = false)
        assertEquals(expectedUnbracketed, confirmedWire)
        assertFalse(confirmedWire.contains('\n'))

        // Nested bracketed-paste breakout markers are loop-stripped while preserving indent and CR normalization
        val breakoutAttempt = "    \u001B[20\u001B[201~1~def bar():\r\n\t\t\u009B200~pass"
        val safeBracketed = formatPastePayload(breakoutAttempt, bracketedPaste = true)
        assertEquals("\u001B[200~    def bar():\r\t\tpass\u001B[201~", safeBracketed)
        assertFalse(safeBracketed.contains('\n'))

        // Empty or breakout-only string emits empty payload rather than empty bracketed markers
        assertEquals("", formatPastePayload("", bracketedPaste = true))
        assertEquals("", formatPastePayload("\u001B[201~", bracketedPaste = true))
    }

    @Test
    fun sshRuntimeAutoExecAndSafeFillPayloadsNormalizeCrBeforeBracketedPasteWrap() {
        val indentedScript = "    def foo():\r\n\t\treturn 1\r\n    foo()\r\n"

        val fillBracketed = TerminalScriptFormat.formatSafeFillPayload(indentedScript, bracketedPasteEnabled = true)
        assertEquals("\u001B[200~    def foo():\r\t\treturn 1\r    foo()\u001B[201~", fillBracketed)
        assertFalse(fillBracketed.contains('\n'))

        val execBracketed = TerminalScriptFormat.formatAutoExecImmediatePayload(indentedScript, bracketedPasteEnabled = true)
        assertEquals("\u001B[200~    def foo():\r\t\treturn 1\r    foo()\u001B[201~\r", execBracketed)
        assertFalse(execBracketed!!.contains('\n'))
    }

    @Test
    fun imePasteRoutingCatchesMultilineControlAndHiddenPayloadsDuringActiveCjkComposition() {
        // Multi-line clipboard chips tapped while CJK IME is actively composing MUST route through PasteGuard + bracketed paste
        assertTrue(shouldRouteImeDeltaAsPaste("  a\n  b", wasComposing = true))
        assertTrue(shouldRouteImeDeltaAsPaste("    def foo():\r\n\t\treturn 1", wasComposing = true))
        assertTrue(shouldRouteImeDeltaAsPaste("ls -la\r", wasComposing = true))

        // ESC, C0, full C1 (\u0080-\u009F), and hidden BiDi/zero-width chars while composing MUST route as paste
        assertTrue(shouldRouteImeDeltaAsPaste("\u001B[201~id", wasComposing = true))
        assertTrue(shouldRouteImeDeltaAsPaste("rm\u200B -rf /", wasComposing = true))
        assertTrue(shouldRouteImeDeltaAsPaste("\u202Etxt.sh", wasComposing = true))
        assertTrue(shouldRouteImeDeltaAsPaste("echo\u0085id", wasComposing = true))
        assertTrue(shouldRouteImeDeltaAsPaste("\u009B201~", wasComposing = true))
        assertTrue(shouldRouteImeDeltaAsPaste("\u009D52;c;evil", wasComposing = true))

        // Ordinary CJK composition commits (including runes whose UTF-8 bytes contain 0x9B/0x9C) must NOT misroute as paste
        assertFalse(shouldRouteImeDeltaAsPaste("你好", wasComposing = true))
        assertFalse(shouldRouteImeDeltaAsPaste("终端测试", wasComposing = true))
        assertFalse(shouldRouteImeDeltaAsPaste("牛中全国四图果", wasComposing = true))

        // Single-character normal typing, Tab completion, and single surrogate-pair emoji must NOT misroute as paste
        assertFalse(shouldRouteImeDeltaAsPaste("a", wasComposing = false))
        assertFalse(shouldRouteImeDeltaAsPaste("\t", wasComposing = false))
        assertFalse(shouldRouteImeDeltaAsPaste("\uD83D\uDE80", wasComposing = false))

        // Multi-character non-composing clipboard insertion routes as paste
        assertTrue(shouldRouteImeDeltaAsPaste("    return 1", wasComposing = false))
    }

    @Test
    fun pasteGuardCoversFullC1ControlRangeWithoutBlockingTabsOrNewlines() {
        for (cp in 0x80..0x9F) {
            val ch = cp.toChar()
            val payload = "echo ${ch}test"
            val insp = PasteGuard.inspect(payload, bracketedPasteActive = true)
            assertTrue("Expected C1 U+${cp.toString(16).uppercase()} to require confirm", insp.needsConfirm)
            assertTrue(
                "Expected C1 U+${cp.toString(16).uppercase()} to flag DANGER",
                insp.warnings.any { it.kind == PasteWarningKind.DANGER }
            )
        }

        // Tabs, LF, CR, and non-C1 Unicode (>= U+00A0) must not trigger control-character DANGER
        val cleanIndented = PasteGuard.inspect("    if True:\r\n\t\tprint('ok')\n", bracketedPasteActive = true)
        assertFalse(cleanIndented.needsConfirm)
        assertTrue(cleanIndented.warnings.isEmpty())

        val nbspText = PasteGuard.inspect("hello\u00A0world 牛中全国四图果", bracketedPasteActive = true)
        assertFalse(nbspText.warnings.any { it.kind == PasteWarningKind.DANGER })
    }

    @Test
    fun altScreenScrollModeEmitsDecckmArrowsOrSgrMouseWheelInsteadOfNoOp() {
        val emitted = mutableListOf<String>()
        val ctrl = TerminalSessionController(
            sessionId = "nano-scroll",
            initialCols = 80,
            initialRows = 24,
            keywordHighlightEnabled = { false },
            onSendInput = { emitted.add(it) }
        )

        // 1. Normal screen: dispatchTouchScrollSteps adjusts scrollback offset without emitting remote sequences
        var scrollOffset = 2
        dispatchTouchScrollSteps(
            stepsUp = 3,
            isAltScreen = false,
            currentScrollOffset = scrollOffset,
            scrollbackSize = 20,
            row = 5,
            col = 10,
            onScrollOffsetChange = { scrollOffset = it },
            onAltScreenScroll = { linesUp, r, c -> ctrl.sendAltScreenScroll(linesUp, col0Based = c, row0Based = r) }
        )
        assertEquals(5, scrollOffset)
        assertTrue(emitted.isEmpty())

        // 2. Enter nano alt-screen (?1049h) WITHOUT DECCKM or mouse tracking -> emits CSI arrows
        ctrl.onRemoteOutput("\u001B[?1049h")
        assertTrue(ctrl.isAlternateScreen())
        dispatchTouchScrollSteps(
            stepsUp = -2,
            isAltScreen = ctrl.isAlternateScreen(),
            currentScrollOffset = 0,
            scrollbackSize = 0,
            row = 7,
            col = 5,
            onScrollOffsetChange = { scrollOffset = it },
            onAltScreenScroll = { linesUp, r, c -> ctrl.sendAltScreenScroll(linesUp, col0Based = c, row0Based = r) }
        )
        assertEquals("\u001B[B\u001B[B", emitted.last())

        // 3. Enable DECCKM (?1h, standard GNU nano mode) -> emits SS3 \u001BOA / \u001BOB arrows
        ctrl.onRemoteOutput("\u001B[?1h")
        assertTrue(ctrl.isApplicationCursorKeys())
        dispatchTouchScrollSteps(
            stepsUp = 2,
            isAltScreen = ctrl.isAlternateScreen(),
            currentScrollOffset = 0,
            scrollbackSize = 0,
            row = 7,
            col = 5,
            onScrollOffsetChange = {},
            onAltScreenScroll = { linesUp, r, c -> ctrl.sendAltScreenScroll(linesUp, col0Based = c, row0Based = r) }
        )
        assertEquals("\u001BOA\u001BOA", emitted.last())

        dispatchTouchScrollSteps(
            stepsUp = -1,
            isAltScreen = ctrl.isAlternateScreen(),
            currentScrollOffset = 0,
            scrollbackSize = 0,
            row = 7,
            col = 5,
            onScrollOffsetChange = {},
            onAltScreenScroll = { linesUp, r, c -> ctrl.sendAltScreenScroll(linesUp, col0Based = c, row0Based = r) }
        )
        assertEquals("\u001BOB", emitted.last())

        // 4. Mouse tracking WITHOUT SGR (?1000h only) -> still emits DECCKM arrows, never malformed SGR
        ctrl.onRemoteOutput("\u001B[?1000h")
        assertTrue(ctrl.isMouseTrackingEnabled() && !ctrl.isSgrMouseMode())
        assertEquals("\u001BOB", ctrl.sendAltScreenScroll(-1, col0Based = 5, row0Based = 7))

        // 5. Mouse tracking WITH SGR (?1006h, e.g. nano -m / tmux / htop) -> emits SGR wheel 64 (up) / 65 (down)
        ctrl.onRemoteOutput("\u001B[?1006h")
        assertTrue(ctrl.isMouseTrackingEnabled() && ctrl.isSgrMouseMode())
        assertEquals("\u001B[<64;6;8M", ctrl.sendAltScreenScroll(1, col0Based = 5, row0Based = 7))
        assertEquals("\u001B[<65;6;8M\u001B[<65;6;8M", ctrl.sendAltScreenScroll(-2, col0Based = 5, row0Based = 7))
        assertEquals("\u001B[<64;1;1M", ctrl.sendAltScreenScroll(1, col0Based = -4, row0Based = -9))
        assertEquals("\u001B[<65;80;24M", ctrl.sendAltScreenScroll(-1, col0Based = 500, row0Based = 500))
    }
}
