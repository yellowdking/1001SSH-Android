package com.gravityssh.app.features.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalBufferCowAndHighlightTest {

    @Test
    fun terminalBufferDirtyRowCowSnapshotsReuseCleanRowsAndIsolateEdits() {
        val buf = TerminalBuffer(initialCols = 20, initialRows = 5)
        val parser = AnsiParser(buf)
        parser.feed("Row0\r\nRow1\r\nRow2\r\nRow3")

        val snap1 = buf.snapshot()
        val snap2 = buf.snapshot()
        // Zero mutations between frames -> every row reuses its cached immutable snapshot array
        for (r in 0 until 5) {
            assertSame("Clean row $r should reuse cached snapshot", snap1.lines[r], snap2.lines[r])
        }

        // Mutate ONLY row 1 -> row 1 gets a fresh snapshot array without mutating snap1.lines[1], clean rows stay shared
        parser.feed("\u001B[2;1HEdited1")
        val snap3 = buf.snapshot()
        assertSame(snap1.lines[0], snap3.lines[0])
        assertNotSame(snap1.lines[1], snap3.lines[1])
        assertSame(snap1.lines[2], snap3.lines[2])
        assertSame(snap1.lines[3], snap3.lines[3])
        assertSame(snap1.lines[4], snap3.lines[4])
        assertEquals("Row1", rowText(snap1.lines[1]))
        assertEquals("Edited1", rowText(snap3.lines[1]))

        // Scroll up shifts cached snapshots cleanly without invalidating shifted clean rows
        parser.feed("\u001B[5;1HRow4\r\nRow5")
        val snap4 = buf.snapshot()
        assertSame("Shifted row 0 should reuse previous row 1 snapshot", snap3.lines[1], snap4.lines[0])
        assertSame("Shifted row 1 should reuse previous row 2 snapshot", snap3.lines[2], snap4.lines[1])
        assertEquals("Edited1", rowText(snap4.lines[0]))
        assertEquals("Row5", rowText(snap4.lines[4]))
        // Scrollback holds immutable Row0
        val scrolled = buf.snapshot(scrollOffset = 1)
        assertEquals("Row0", rowText(scrolled.lines[0]))
        assertSame(snap4.lines[0], scrolled.lines[1])

        // Erase line invalidates only cursorRow
        parser.feed("\u001B[2;1H\u001B[2K")
        val snap5 = buf.snapshot()
        assertSame(snap4.lines[0], snap5.lines[0])
        assertNotSame(snap4.lines[1], snap5.lines[1])
        assertEquals("Row2", rowText(snap4.lines[1]))
        assertEquals("", rowText(snap5.lines[1]))

        // Alternate screen maintains independent snapshot cache and restores clean main rows on exit
        parser.feed("\u001B[?1049hAltLine")
        val altSnap = buf.snapshot()
        assertTrue(altSnap.altScreen)
        assertEquals("AltLine", rowText(altSnap.lines[0]))
        parser.feed("\u001B[?1049l")
        val restored = buf.snapshot()
        assertFalse(restored.altScreen)
        assertSame(snap5.lines[0], restored.lines[0])
        assertEquals("Edited1", rowText(restored.lines[0]))
    }

    @Test
    fun keywordHighlighterSinglePassMatchesAllBucketsAndZeroAllocFastPath() {
        val plain = "just ordinary shell output 12345"
        assertSame(plain, KeywordHighlighter.highlight(plain))

        val allBuckets = KeywordHighlighter.highlight(
            "ERROR panic denied WARN deprecated timeout retry OK passed healthy active (running) 192.168.1.10"
        )
        assertTrue(allBuckets.contains("\u001B[38;5;203mERROR\u001B[39m"))
        assertTrue(allBuckets.contains("\u001B[38;5;203mpanic\u001B[39m"))
        assertTrue(allBuckets.contains("\u001B[38;5;203mdenied\u001B[39m"))
        assertTrue(allBuckets.contains("\u001B[38;5;221mWARN\u001B[39m"))
        assertTrue(allBuckets.contains("\u001B[38;5;221mdeprecated\u001B[39m"))
        assertTrue(allBuckets.contains("\u001B[38;5;221mtimeout\u001B[39m"))
        assertTrue(allBuckets.contains("\u001B[38;5;221mretry\u001B[39m"))
        assertTrue(allBuckets.contains("\u001B[38;5;114mOK\u001B[39m"))
        assertTrue(allBuckets.contains("\u001B[38;5;114mpassed\u001B[39m"))
        assertTrue(allBuckets.contains("\u001B[38;5;114mhealthy\u001B[39m"))
        assertTrue(allBuckets.contains("\u001B[38;5;114mactive (running)\u001B[39m"))
        assertTrue(allBuckets.contains("\u001B[38;5;117m192.168.1.10\u001B[39m"))

        // Remote foreground color (including colon-SGR) suppresses highlighting until reset
        val colored = KeywordHighlighter.highlight("\u001B[38:2:255:0:0mERROR\u001B[39m OK")
        assertEquals("\u001B[38:2:255:0:0mERROR\u001B[39m \u001B[38;5;114mOK\u001B[39m", colored)

        // Streaming session reuses buffer cleanly across chunks with split ANSI
        val sess = KeywordHighlighter.Session()
        assertEquals("hello ", sess.highlight("hello \u001B[38;5;"))
        assertEquals("\u001B[38;5;196mERROR\u001B[0m \u001B[38;5;221mWARN\u001B[39m", sess.highlight("196mERROR\u001B[0m WARN"))
    }

    @Test
    fun bulkScrollUpAndDownPreserveCowSnapshotsScrollbackCapAndAltScreenFastPath() {
        // 1. Multi-line CSI 3 S scrollUp with capped maxScrollback = 2
        val buf = TerminalBuffer(initialCols = 16, initialRows = 5, maxScrollback = 2)
        val parser = AnsiParser(buf)
        parser.feed("L0\r\nL1\r\nL2\r\nL3\r\nL4")
        val snapBefore = buf.snapshot()

        parser.feed("\u001B[3S") // scroll up 3 lines: L0 evicted, L1 & L2 retained in scrollback, L3->0, L4->1
        val snapAfterUp = buf.snapshot()
        assertEquals("L3", rowText(snapAfterUp.lines[0]))
        assertEquals("L4", rowText(snapAfterUp.lines[1]))
        assertEquals("", rowText(snapAfterUp.lines[2]))
        assertEquals("", rowText(snapAfterUp.lines[4]))
        assertSame("Clean shifted row L3 must reuse cached snapshot", snapBefore.lines[3], snapAfterUp.lines[0])
        assertSame("Clean shifted row L4 must reuse cached snapshot", snapBefore.lines[4], snapAfterUp.lines[1])
        assertEquals(2, snapAfterUp.scrollbackSize)

        val sbSnap = buf.snapshot(scrollOffset = 2)
        assertEquals("L1", rowText(sbSnap.lines[0]))
        assertEquals("L2", rowText(sbSnap.lines[1]))

        // 2. Multi-line CSI 2 T scrollDown within DECSTBM scroll region [rows 2..4] (1-based) = indices 1..3
        parser.feed("\u001B[1;1HTopKeep\u001B[2;1HMidA\u001B[3;1HMidB\u001B[4;1HMidC\u001B[5;1HBotKeep")
        val snapPreRegion = buf.snapshot()
        parser.feed("\u001B[2;4r\u001B[2T\u001B[r")
        val snapPostRegion = buf.snapshot()
        assertEquals("TopKeep", rowText(snapPostRegion.lines[0]))
        assertEquals("", rowText(snapPostRegion.lines[1]))
        assertEquals("", rowText(snapPostRegion.lines[2]))
        assertEquals("MidA", rowText(snapPostRegion.lines[3]))
        assertEquals("BotKeep", rowText(snapPostRegion.lines[4]))
        assertSame(snapPreRegion.lines[0], snapPostRegion.lines[0])
        assertSame(snapPreRegion.lines[1], snapPostRegion.lines[3])
        assertSame(snapPreRegion.lines[4], snapPostRegion.lines[4])

        // 3. Oversized CSI 99 S clears entire viewport without bounds error
        parser.feed("\u001B[99S")
        val cleared = buf.snapshot()
        for (r in 0 until 5) assertEquals("", rowText(cleared.lines[r]))

        // 4. Alt-screen enter fast-path skips non-DECSET ANSI while catching standard & combined DECSET
        assertFalse(TerminalModes.containsAltScreenEnter("plain text without escape"))
        assertFalse(TerminalModes.containsAltScreenEnter("\u001B[38;5;196mERROR\u001B[0m \u001B[2J"))
        assertFalse(TerminalModes.containsAltScreenEnter("\u001B[?25l\u001B[?2004h"))
        assertTrue(TerminalModes.containsAltScreenEnter("\u001B[?1049h"))
        assertTrue(TerminalModes.containsAltScreenEnter("\u001B[?1047h"))
        assertTrue(TerminalModes.containsAltScreenEnter("\u001B[?47h"))
        assertTrue(TerminalModes.containsAltScreenEnter("\u001B[?1;1049h"))
    }

    private fun rowText(row: Array<TerminalCell>): String {
        val sb = StringBuilder(row.size)
        for (cell in row) cell.appendTo(sb)
        return sb.toString().trimEnd()
    }
}
