package com.kerneldroid.karchiver.text.api

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class PagedTextEngineTest {
    private fun readAll(engine: PagedTextEngine): String = engine.use {
        val out = StringBuilder()
        var page = it.first()
        while (true) {
            out.append(page.text)
            if (!page.hasNext) break
            val next = it.read(page.endExclusive)
            assertEquals(page.endExclusive, next.start)
            assertTrue(next.endExclusive > page.endExclusive)
            page = next
        }
        out.toString()
    }

    @Test fun boundedProbeAndSequentialRoundTrip() {
        val text = ("line α 😀\r\n" + "x".repeat(17)).repeat(20_000)
        val bytes = text.toByteArray()
        var consumed = 0
        val input = object : ByteArrayInputStream(bytes) {
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                super.read(b, off, minOf(len, 733)).also { if (it > 0) consumed += it }
            override fun read(): Int = super.read().also { if (it >= 0) consumed++ }
        }
        val result = readTextForEditor(input)
        assertEquals(TEXT_EDITOR_BYTE_BUDGET + 1, consumed)
        assertEquals(TEXT_EDITOR_BYTE_BUDGET + 1, result.bytes.size)
        val engine = checkNotNull(result.pages)
        assertFalse(engine.canSeek)
        result.bytes.fill(0)
        assertEquals(text.replace("\r\n", "\n"), readAll(engine))
        assertEquals(bytes.size, consumed)
    }

    @Test fun boundaryUtf8AndCrLfAndSurrogates() {
        for (prefix in TEXT_PAGE_BYTES - 5..TEXT_PAGE_BYTES + 1) {
            val text = "x".repeat(prefix) + "😀\r\nЖé尾\n" + "z".repeat(TEXT_PAGE_BYTES + 1)
            for (encoding in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE)) {
                val bom = when (encoding) {
                    Charsets.UTF_16LE -> byteArrayOf(-1, -2)
                    Charsets.UTF_16BE -> byteArrayOf(-2, -1)
                    else -> byteArrayOf(-17, -69, -65)
                }
                val bytes = bom + text.toByteArray(encoding)
                assertEquals(text.replace("\r\n", "\n"), readAll(PagedTextEngine.fromBytes(bytes)))
            }
        }
    }

    @Test fun seekableHugeFileUsesLongOffsetsAndDoesNotReadWholeFile() {
        val file = File.createTempFile("paged-text", ".log")
        try {
            val length = 5L * 1024 * 1024 * 1024 + 123
            RandomAccessFile(file, "rw").use {
                it.setLength(length)
                it.seek(length - 7)
                it.write("THE END".toByteArray())
            }
            val result = readTextForEditor(file.inputStream(), length, allowSeek = true)
            assertEquals(TEXT_EDITOR_BYTE_BUDGET + 1, result.bytes.size)
            checkNotNull(result.pages).use { engine ->
                assertTrue(engine.canSeek)
                assertEquals(length, engine.size)
                val last = engine.read(length - TEXT_PAGE_BYTES)
                assertTrue(last.text.endsWith("THE END"))
                assertFalse(last.hasNext)
                assertEquals(length, last.endExclusive)
                val first = engine.first()
                assertEquals(0L, first.start)
                assertTrue(first.hasNext)
                assertTrue(first.text.length <= TEXT_PAGE_BYTES)
            }
        } finally { file.delete() }
    }

    @Test fun seekableNextPagesReconstructAllText() {
        val file = File.createTempFile("paged-text", ".log")
        try {
            val text = ("😀\r\n" + "x".repeat(33) + "é").repeat(9000)
            file.writeText(text)
            val payload = readTextForEditor(file.inputStream(), file.length(), allowSeek = true)
            val reader = checkNotNull(payload.pages)
            assertTrue(reader.canSeek)
            assertEquals(text.replace("\r\n", "\n"), readAll(reader))
        } finally { file.delete() }
    }

    @Test fun providerDescriptorIsSequentialUnlessExplicitlyAuthorized() {
        val file = File.createTempFile("paged-slice", ".log")
        try {
            val allowed = "a".repeat(TEXT_EDITOR_BYTE_BUDGET + 19)
            file.writeText("secret-prefix" + allowed)
            val fd = file.inputStream()
            fd.channel.position("secret-prefix".length.toLong())
            val payload = readTextForEditor(fd)
            val reader = checkNotNull(payload.pages)
            assertFalse(reader.canSeek)
            assertEquals(allowed, readAll(reader))
        } finally { file.delete() }
    }

    @Test fun malformedAndUnknownEncodingAreExplicit() {
        val bytes = ByteArray(TEXT_PAGE_BYTES * 2 + 10) { 'X'.code.toByte() }
        bytes[bytes.lastIndex] = 0xff.toByte()
        // A valid probe and malformed later page must flag replacement.
        val file = File.createTempFile("paged-text", ".log")
        try {
            val expanded = ByteArray(TEXT_EDITOR_BYTE_BUDGET + TEXT_PAGE_BYTES + 10) { 'X'.code.toByte() }
            expanded[expanded.lastIndex] = 0xff.toByte()
            file.writeBytes(expanded)
            checkNotNull(readTextForEditor(file.inputStream(), allowSeek = true).pages).use {
                val page = it.read(file.length() - 10)
                assertTrue(page.malformed)
                assertTrue(page.text.endsWith("�"))
            }
        } finally { file.delete() }
        PagedTextEngine.fromBytes(bytes).use { assertEquals(Charsets.ISO_8859_1, it.charset) }
    }

    @Test fun declaredSequentialLengthIsEnforcedWithoutSeeking() {
        val bytes = ByteArray(TEXT_EDITOR_BYTE_BUDGET + 19) { 'q'.code.toByte() }
        val reader = checkNotNull(readTextForEditor(
            ByteArrayInputStream(bytes), bytes.size.toLong() + TEXT_PAGE_BYTES
        ).pages)
        assertFalse(reader.canSeek)
        reader.use {
            var page = it.first()
            assertThrows(IOException::class.java) {
                while (page.hasNext) page = it.read(page.endExclusive)
            }
        }
    }

    @Test fun visualBlocksAreBoundedAndDoNotSplitUnicode() {
        val text = ("x".repeat(511) + "😀\n" + "\n".repeat(31)).repeat(60)
        val blocks = splitTextPage(text)
        assertEquals(text, blocks.joinToString(""))
        assertTrue(blocks.all { it.length <= 512 && it.count { ch -> ch == '\n' } <= 16 })
        assertTrue(blocks.none { it.lastOrNull()?.let(Character::isHighSurrogate) == true ||
            it.firstOrNull()?.let(Character::isLowSurrogate) == true })
    }

    @Test fun smallFileAndLayoutBudgets() {
        val data = "ordinary text\n".toByteArray()
        val payload = readTextForEditor(ByteArrayInputStream(data), data.size.toLong())
        assertArrayEquals(data, payload.bytes)
        assertNull(payload.pages)
        assertFalse(needsPagedLayout("line\n".repeat(100)))
        assertTrue(needsPagedLayout("x".repeat(3000)))
        assertTrue(needsPagedLayout("\n".repeat(5000)))
        assertTrue(needsPagedLayout("\t".repeat(1000)))
        assertTrue(needsPagedLayout("\u2028".repeat(1000)))
        assertTrue(needsPagedLayout(("x".repeat(100) + "\n").repeat(500)))
    }

    @Test fun cancellationClosesBlockedProbe() = runBlocking {
        val entered = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val blocked = object : InputStream() {
            override fun read(): Int = error("Unexpected single-byte read")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                entered.countDown()
                check(closed.await(5, TimeUnit.SECONDS))
                throw IOException("Closed")
            }
            override fun close() { closed.countDown() }
        }
        val job = launch(Dispatchers.IO) { readTextForEditorCancellable(blocked); fail("Cancelled probe returned") }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        withTimeout(5000) { job.cancelAndJoin() }
        assertEquals(0L, closed.count)
    }

    @Test fun invalidLengthsNonProgressAndClose() {
        var closed = false
        val stalled = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int) = 0
            override fun close() { closed = true }
        }
        assertThrows(IOException::class.java) { readTextForEditor(stalled) }
        assertTrue(closed)
        assertThrows(IOException::class.java) { readTextForEditor(ByteArrayInputStream(byteArrayOf(1)), 2) }
        val reader = checkNotNull(readTextForEditor(
            ByteArrayInputStream(ByteArray(TEXT_EDITOR_BYTE_BUDGET + 4))
        ).pages)
        assertThrows(IOException::class.java) { reader.read(99) }
        reader.close()
        reader.close()
        assertThrows(IllegalStateException::class.java) { reader.first() }
    }

    @Test fun beforeReconstructsContiguouslyBackToFirstOffset() {
        for (prefix in TEXT_PAGE_BYTES - 5..TEXT_PAGE_BYTES + 1) {
            val text = "a".repeat(prefix) + "😀\r\nЖé尾\n" + "b".repeat(TEXT_PAGE_BYTES + 17)
            for (encoding in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE)) {
                val bom = when (encoding) {
                    Charsets.UTF_16LE -> byteArrayOf(-1, -2)
                    Charsets.UTF_16BE -> byteArrayOf(-2, -1)
                    else -> byteArrayOf(-17, -69, -65)
                }
                val bytes = bom + text.toByteArray(encoding)
                PagedTextEngine.fromBytes(bytes).use { engine ->
                    val pages = ArrayDeque<TextPage>()
                    var boundary = checkNotNull(engine.size)
                    while (boundary > engine.firstOffset) {
                        val page = engine.before(boundary)
                        assertEquals(boundary, page.endExclusive)
                        assertTrue(page.start < boundary)
                        pages.addFirst(page)
                        boundary = page.start
                    }
                    assertEquals(engine.firstOffset, pages.first().start)
                    for (i in 0 until pages.size - 1) {
                        assertEquals(pages[i].endExclusive, pages[i + 1].start)
                    }
                    assertEquals(text.replace("\r\n", "\n"), pages.joinToString("") { it.text })
                }
            }
        }
    }

    @Test fun beforeHandlesOddLengthUtf16File() {
        val body = "x".repeat(TEXT_PAGE_BYTES / 2 + 5)
        val bom = byteArrayOf(-2, -1) // UTF-16BE
        val bytes = bom + body.toByteArray(Charsets.UTF_16BE) + byteArrayOf(0x00)
        PagedTextEngine.fromBytes(bytes).use { engine ->
            val size = checkNotNull(engine.size)
            assertEquals(1L, (size - engine.firstOffset) % 2L)
            val tail = engine.before(size)
            assertEquals(size, tail.endExclusive)
            assertEquals(0L, (tail.start - engine.firstOffset) % 2L)
            assertTrue(tail.malformed)
            val head = engine.before(tail.start)
            assertEquals(engine.firstOffset, head.start)
            assertEquals(tail.start, head.endExclusive)
            assertFalse(head.malformed)
            assertTrue((head.text + tail.text).startsWith(body))
        }
    }
}
