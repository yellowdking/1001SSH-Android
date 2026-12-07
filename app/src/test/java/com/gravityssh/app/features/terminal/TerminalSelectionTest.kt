package com.gravityssh.app.features.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalSelectionTest {

    @Test
    fun webStyleWordSelectionAndMultiLineExtraction() {
        val sh = TerminalSelectionHelper
        val ctrl = TerminalSessionController("sel1", initialCols = 40, initialRows = 6, keywordHighlightEnabled = { false })
        ctrl.onRemoteOutput("addr 198.51.100.10:54843 ok   \r\nsecond line   \r\nthird")
        val snap = ctrl.snapshot(0)

        val w = sh.selectWordAt(snap, row = 0, col = 12)
        assertEquals(CellPos(0, 5), w.start)
        assertEquals(CellPos(0, 23), w.end)
        assertEquals("198.51.100.10:54843", sh.extractText(snap, w))
        assertEquals("198.51.100.10:54843 ok\nsecond", sh.extractText(snap, TextSelection(CellPos(0, 5), CellPos(1, 5))))

        val cw = 10f
        val ch = 20f
        val px = 12f
        val py = 4f
        val r = 30f
        assertEquals(SelectionHandle.START, sh.hitTestHandle(px + 5 * cw - r * 0.25f, py + ch + r * 0.45f, w, cw, ch, px, py, r))
        assertEquals(SelectionHandle.END, sh.hitTestHandle(px + 24 * cw + r * 0.25f, py + ch + r * 0.45f, w, cw, ch, px, py, r))
        assertEquals(SelectionHandle.NONE, sh.hitTestHandle(390f, 150f, w, cw, ch, px, py, r))

        // CJK wide selection skips continuation cells and left-snaps when starting on continuation cell
        val cjkCtrl = TerminalSessionController("sel2", initialCols = 20, initialRows = 4, keywordHighlightEnabled = { false })
        cjkCtrl.onRemoteOutput("日志 警告中文 test")
        val cjkSnap = cjkCtrl.snapshot(0)
        val cjkWord = sh.selectWordAt(cjkSnap, row = 0, col = 6)
        assertEquals("警告中文", sh.extractText(cjkSnap, cjkWord))
        assertEquals("警告中", sh.extractText(cjkSnap, TextSelection(CellPos(0, 6), CellPos(0, 10))))
        assertEquals("日", sh.extractText(cjkSnap, TextSelection(CellPos(0, 1), CellPos(0, 1))))
    }
}
