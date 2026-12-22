package com.kerneldroid.karchiver.text

import com.kerneldroid.karchiver.text.format.ParsedPreviewCache
import com.kerneldroid.karchiver.text.format.PreviewBlock
import com.kerneldroid.karchiver.text.format.charOffsetForLogicalLine
import com.kerneldroid.karchiver.text.format.findPreviewBlockIndexForLine
import com.kerneldroid.karchiver.text.format.findSourceLineForPreviewBlock
import com.kerneldroid.karchiver.text.format.logicalLineAtOffset
import com.kerneldroid.karchiver.text.format.parseLatexBlocksIndexed
import com.kerneldroid.karchiver.text.format.parseMarkdownBlocksIndexed
import com.kerneldroid.karchiver.text.ui.DocumentPosition
import com.kerneldroid.karchiver.text.ui.ReadingPositionStore
import com.kerneldroid.karchiver.text.ui.RestorePositionMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingPositionAndPreviewSyncTest {

    @Test
    fun restorePositionModeDefaultsToReading() {
        assertEquals(RestorePositionMode.READING, RestorePositionMode.fromPref(null))
        assertEquals(RestorePositionMode.READING, RestorePositionMode.fromPref("unknown"))
        assertEquals(RestorePositionMode.CURSOR, RestorePositionMode.fromPref("cursor"))
        assertEquals(RestorePositionMode.OFF, RestorePositionMode.fromPref("off"))
    }

    @Test
    fun readingPositionStoreRoundTripsUtf8KeysAndIgnoresScratch() {
        val entries = LinkedHashMap<String, DocumentPosition>()
        val key = "archive:/storage/emulated/0/архив test.zip::docs/заметка\t1.md"
        val pos = DocumentPosition(
            editLine = 1234,
            editLineOffsetPx = 17,
            previewBlockIndex = 42,
            previewBlockOffsetPx = 8,
            cursorStart = 555,
            cursorEnd = 560,
            updatedAtMillis = 123456789L
        )
        ReadingPositionStore.putEntry(entries, "scratch:abc", pos)
        assertTrue(entries.isEmpty())
        assertFalse(ReadingPositionStore.isTrackableKey("scratch:abc"))

        ReadingPositionStore.putEntry(entries, key, pos)
        val raw = ReadingPositionStore.serialize(entries)
        val decoded = ReadingPositionStore.loadAll(raw + "\ncorrupted\tline\n%ZZ\t1\t2\t3\t4\t5\t6\t7")
        assertEquals(1, decoded.size)
        assertEquals(pos, decoded[key])
    }

    @Test
    fun readingPositionStoreEnforcesLruLimit() {
        val entries = LinkedHashMap<String, DocumentPosition>()
        for (i in 0 until 120) {
            ReadingPositionStore.putEntry(
                entries,
                "local:/doc/$i.md",
                DocumentPosition(editLine = i, updatedAtMillis = i.toLong()),
                maxEntries = 100
            )
        }
        assertEquals(100, entries.size)
        assertNull(entries["local:/doc/0.md"])
        assertNull(entries["local:/doc/19.md"])
        assertEquals(20, entries["local:/doc/20.md"]?.editLine)
        assertEquals(119, entries["local:/doc/119.md"]?.editLine)

        ReadingPositionStore.putEntry(
            entries,
            "local:/doc/20.md",
            DocumentPosition(editLine = 999, updatedAtMillis = 200L),
            maxEntries = 100
        )
        ReadingPositionStore.putEntry(
            entries,
            "local:/doc/120.md",
            DocumentPosition(editLine = 120, updatedAtMillis = 201L),
            maxEntries = 100
        )
        assertEquals(100, entries.size)
        assertNull(entries["local:/doc/21.md"])
        assertEquals(999, entries["local:/doc/20.md"]?.editLine)
    }

    @Test
    fun markdownBlocksPreserveAccurateSourceLineRanges() {
        val md = """
            # Title

            Intro paragraph
            ```kotlin
            val a = 1
            val b = 2
            ```
            - Item one
            > Quote
            ---
            Outro
        """.trimIndent()
        val blocks = parseMarkdownBlocksIndexed(md)
        assertEquals(7, blocks.size)
        assertEquals(0..0, blocks[0].startLine..blocks[0].endLine)
        assertTrue(blocks[0].block is PreviewBlock.Heading)
        assertEquals(2..2, blocks[1].startLine..blocks[1].endLine)
        assertEquals(3..6, blocks[2].startLine..blocks[2].endLine)
        assertTrue(blocks[2].block is PreviewBlock.CodeBlock)
        assertEquals(7..7, blocks[3].startLine..blocks[3].endLine)
        assertEquals(8..8, blocks[4].startLine..blocks[4].endLine)
        assertEquals(9..9, blocks[5].startLine..blocks[5].endLine)
        assertEquals(10..10, blocks[6].startLine..blocks[6].endLine)

        assertEquals(0, findPreviewBlockIndexForLine(blocks, 0))
        assertEquals(1, findPreviewBlockIndexForLine(blocks, 1))
        assertEquals(2, findPreviewBlockIndexForLine(blocks, 5))
        assertEquals(3, findPreviewBlockIndexForLine(blocks, 7))
        assertEquals(6, findPreviewBlockIndexForLine(blocks, 99))

        assertEquals(0, findSourceLineForPreviewBlock(blocks, 0))
        assertEquals(3, findSourceLineForPreviewBlock(blocks, 2))
        assertEquals(10, findSourceLineForPreviewBlock(blocks, 99))
    }

    @Test
    fun latexBlocksPreserveSourceLinesAcrossCommentsAndMathBlocks() {
        val tex = """
            % comment 0
            % comment 1
            \section{Intro}
            $$
            x^2 + 1
            $$
            Body line
        """.trimIndent()
        val blocks = parseLatexBlocksIndexed(tex)
        assertEquals(3, blocks.size)
        assertEquals(2..2, blocks[0].startLine..blocks[0].endLine)
        assertEquals(3..5, blocks[1].startLine..blocks[1].endLine)
        assertEquals(6..6, blocks[2].startLine..blocks[2].endLine)
    }

    @Test
    fun previewCacheReusesParsedListUntilSourceChanges() {
        val cache = ParsedPreviewCache()
        val src = "# Hello\n\nWorld"
        val first = cache.getOrParseMarkdown(src)
        val second = cache.getOrParseMarkdown(src)
        assertSame(first, second)
        assertSame(first, cache.peekMarkdown(src))
        assertNull(cache.peekMarkdown(src + "!"))
        val third = cache.getOrParseMarkdown(src + "!")
        assertNotSame(first, third)
    }

    @Test
    fun logicalLineAndCharOffsetRoundTrip() {
        val text = "zero\none\ntwo\nthree"
        assertEquals(0, charOffsetForLogicalLine(text, 0))
        assertEquals(5, charOffsetForLogicalLine(text, 1))
        assertEquals(9, charOffsetForLogicalLine(text, 2))
        assertEquals(13, charOffsetForLogicalLine(text, 3))
        assertEquals(0, logicalLineAtOffset(text, 0))
        assertEquals(0, logicalLineAtOffset(text, 4))
        assertEquals(1, logicalLineAtOffset(text, 5))
        assertEquals(2, logicalLineAtOffset(text, 10))
        assertEquals(3, logicalLineAtOffset(text, 18))
    }
}
