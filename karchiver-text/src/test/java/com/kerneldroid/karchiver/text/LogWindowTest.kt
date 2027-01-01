package com.kerneldroid.karchiver.text

import com.kerneldroid.karchiver.text.api.TextPage
import com.kerneldroid.karchiver.text.ui.LogWindow
import org.junit.Assert.*
import org.junit.Test

class LogWindowTest {
    private fun page(start: Long, text: String, hasNext: Boolean = true, malformed: Boolean = false) =
        TextPage(start, start + text.length, text, hasNext, malformed)

    @Test fun emptyWindowIsSafe() {
        val window = LogWindow(listOf(page(0, "", hasNext = false)))
        assertEquals(0, window.count)
        assertEquals(0, window.rowAt(0))
        assertEquals(1L, window.lastLineNumber)
        assertFalse(window.hasNext)
        assertFalse(window.malformed)
        assertEquals(0L, window.startByte)
        assertEquals(0L, window.endByte)
    }

    @Test fun appendCapsAtFourPagesAndTracksLineNumbersAndOrigin() {
        val p0 = page(0, "a0\na1\n")
        val p1 = page(6, "b0\nb1\n")
        val p2 = page(12, "c0\nc1\n")
        val p3 = page(18, "d0\nd1\n")
        val p4 = page(24, "e0\ne1", hasNext = false)

        val w = LogWindow(listOf(p0))
            .append(p1)
            .append(p2)
            .append(p3)
            .append(p4)

        assertEquals(4, w.pages.size)
        assertEquals(6L, w.startByte)
        assertEquals(29L, w.endByte)
        assertFalse(w.hasNext)
        assertEquals(p0.text.length.toLong(), w.origin)
        assertEquals(3L, w.line(0))
        assertEquals("b0", w.rowText(0))
        assertEquals(10L, w.lastLineNumber)
    }

    @Test fun prependRestoresExactLineNumbersAtFirstOffsetAndKeepsStableKeys() {
        val p0 = page(3, "first\nsecond\n")
        val p1 = page(16, "third\nfourth\n")
        val p2 = page(29, "fifth\n")
        val p3 = page(35, "sixth\n")
        val p4 = page(41, "seventh", hasNext = false)

        // Start from a mid-file jump (no line numbers yet).
        val jumped = LogWindow(listOf(p2), origin = 0L, firstLine = null)
        assertFalse(jumped.hasLineNumbers)
        assertNull(jumped.line(0))
        val anchorDocKey = jumped.origin + jumped.start(0)

        val backOne = jumped.prepend(p1, firstOffset = 3L)
        assertFalse(backOne.hasLineNumbers)
        assertEquals(anchorDocKey, backOne.origin + backOne.start(backOne.rowAt((anchorDocKey - backOne.origin).toInt())))

        val backToStart = backOne.prepend(p0, firstOffset = 3L)
        assertTrue(backToStart.hasLineNumbers)
        assertEquals(1L, backToStart.line(0))
        assertEquals(3L, backToStart.line(2))
        assertEquals(5L, backToStart.line(4))
        assertEquals(anchorDocKey, backToStart.origin + backToStart.start(backToStart.rowAt((anchorDocKey - backToStart.origin).toInt())))

        // Prepending into a full 4-page window drops the tail page.
        val full = backToStart.append(p3).append(p4)
        assertEquals(4, full.pages.size)
        val prependedFull = LogWindow(listOf(p1, p2, p3, p4), origin = 16L, firstLine = 3L)
            .prepend(p0, firstOffset = 3L)
        assertEquals(4, prependedFull.pages.size)
        assertEquals(3L, prependedFull.startByte)
        assertEquals(41L, prependedFull.endByte)
        assertEquals(1L, prependedFull.line(0))
    }

    @Test fun straddlingLinesAndLongSurrogateChunksStayIntact() {
        val p0 = page(0, "hel")
        val p1 = page(3, "lo\n" + "x".repeat(511) + "😀tail")
        val w = LogWindow(listOf(p0)).append(p1)
        assertEquals(3, w.count)
        assertEquals("hello", w.rowText(0))
        assertEquals(1L, w.line(0))
        assertEquals(2L, w.line(1))
        assertNull(w.line(2)) // continuation of long line
        assertFalse(w.rowText(1).last().isHighSurrogate())
        assertTrue(w.rowText(2).startsWith("😀tail"))
        assertEquals(1, w.rowAt(6))
        assertEquals(2, w.rowAt(w.start(2)))
    }
}
