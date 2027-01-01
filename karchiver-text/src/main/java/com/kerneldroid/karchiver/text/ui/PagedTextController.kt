package com.kerneldroid.karchiver.text.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kerneldroid.karchiver.text.api.PagedTextEngine
import com.kerneldroid.karchiver.text.api.TextFormat
import com.kerneldroid.karchiver.text.api.TextPage
import com.kerneldroid.karchiver.text.api.closeQuietly
import com.kerneldroid.karchiver.text.format.detectTextFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

internal enum class WindowTransition {
    INITIAL,
    APPEND,
    PREPEND,
    JUMP_START,
    JUMP_END
}

/** A bounded index over contiguous decoded pages. Only visible rows become
 * strings and text layouts. Long lines split without breaking a surrogate. */
internal class LogWindow(
    val pages: List<TextPage>,
    val origin: Long = 0,
    private val firstLine: Long? = 1
) {
    val text = pages.joinToString("") { it.text }
    val startByte: Long get() = pages.first().start
    val endByte: Long get() = pages.last().endExclusive
    val hasNext: Boolean get() = pages.last().hasNext
    val malformed: Boolean get() = pages.any { it.malformed }
    val hasLineNumbers: Boolean get() = firstLine != null
    private val offsets: IntArray
    private val numbers: IntArray
    val count: Int
    val lastLineNumber: Long?

    init {
        if (text.isEmpty()) {
            offsets = intArrayOf(0)
            numbers = IntArray(0)
            count = 0
            lastLineNumber = firstLine
        } else {
            var cap = (text.length / 32).coerceIn(64, 4096)
            var offBuf = IntArray(cap + 1)
            var numBuf = IntArray(cap)
            var rowCount = 0
            var line = 0
            var start = 0
            while (start < text.length) {
                var end = start
                while (end < text.length && end - start < 512 && text[end] != '\n') end++
                if (end < text.length && text[end] == '\n') end++
                else if (end < text.length && text[end].isLowSurrogate() && text[end - 1].isHighSurrogate()) end--
                if (rowCount == cap) {
                    cap *= 2
                    offBuf = offBuf.copyOf(cap + 1)
                    numBuf = numBuf.copyOf(cap)
                }
                offBuf[rowCount] = start
                numBuf[rowCount++] = if (start == 0 || text[start - 1] == '\n') line else -1
                if (text[end - 1] == '\n') line++
                start = end
            }
            offBuf[rowCount] = text.length
            offsets = offBuf.copyOf(rowCount + 1)
            numbers = numBuf.copyOf(rowCount)
            count = rowCount
            val maxLineOffset = if (text.endsWith('\n')) (line - 1).coerceAtLeast(0) else line
            lastLineNumber = firstLine?.plus(maxLineOffset)
        }
    }

    fun start(row: Int): Int = offsets[row]
    fun end(row: Int): Int = offsets[row + 1].let { if (text[it - 1] == '\n') it - 1 else it }
    fun line(row: Int): Long? = if (numbers[row] < 0) null else firstLine?.plus(numbers[row])
    fun rowText(row: Int): String = text.substring(start(row), end(row))

    fun rowAt(offset: Int): Int {
        if (count == 0) return 0
        val i = offsets.binarySearch(offset.coerceIn(0, text.length), 0, count)
        return (if (i >= 0) i else -i - 2).coerceIn(0, count - 1)
    }

    fun append(page: TextPage): LogWindow {
        check(page.start == pages.last().endExclusive)
        if (pages.size < 4) return LogWindow(pages + page, origin, firstLine)
        val dropped = pages.first().text
        return LogWindow(
            pages.drop(1) + page,
            origin + dropped.length,
            firstLine?.plus(dropped.count { it == '\n' })
        )
    }

    fun prepend(page: TextPage, firstOffset: Long): LogWindow {
        check(page.endExclusive == pages.first().start)
        val newFirstLine = when {
            page.start == firstOffset -> 1L
            firstLine != null -> (firstLine - page.text.count { it == '\n' }).coerceAtLeast(1L)
            else -> null
        }
        return LogWindow(listOf(page) + pages.take(3), origin - page.text.length, newFirstLine)
    }
}

/** ViewModel-owned. Never reopen a path or issue concurrent reads against a pipe. */
internal class PagedTextController(
    val displayName: String,
    private val engine: PagedTextEngine,
    private val scope: CoroutineScope
) {
    private var job: Job? = null
    val format: TextFormat = detectTextFormat(displayName)
    var window by mutableStateOf<LogWindow?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var transition by mutableStateOf(WindowTransition.INITIAL)
        private set
    var transitionVersion by mutableLongStateOf(0L)
        private set

    val size: Long? get() = engine.size
    val canSeek: Boolean get() = engine.canSeek
    val firstOffset: Long get() = engine.firstOffset
    val encoding: String get() = engine.charset.name()
    val canPrevious: Boolean get() = canSeek && (window?.startByte ?: firstOffset) > firstOffset
    val canNext: Boolean get() = window?.hasNext == true

    fun begin() {
        if (window == null) load(WindowTransition.INITIAL) { LogWindow(listOf(engine.first())) }
    }

    fun next() {
        val current = window ?: return
        val last = current.pages.last()
        if (last.hasNext) load(WindowTransition.APPEND) { current.append(engine.read(last.endExclusive)) }
    }

    fun previous() {
        val current = window ?: return
        val start = current.startByte
        if (canSeek && start > firstOffset) {
            load(WindowTransition.PREPEND) { current.prepend(engine.before(start), firstOffset) }
        }
    }

    fun jump(offset: Long, end: Boolean = false) {
        val length = size ?: return
        if (!canSeek || offset !in firstOffset..length) return
        val kind = if (end) WindowTransition.JUMP_END else WindowTransition.JUMP_START
        load(kind) {
            val page = if (end && length > firstOffset) engine.before(length) else engine.read(offset)
            LogWindow(listOf(page), firstLine = if (page.start == firstOffset) 1L else null)
        }
    }

    private fun load(kind: WindowTransition, read: () -> LogWindow) {
        if (busy || failed) return
        busy = true
        job = scope.launch {
            try {
                val loaded = runInterruptible(Dispatchers.IO) { read() }
                transition = kind
                window = loaded
                transitionVersion++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failed = true
                engine.closeQuietly()
            } finally {
                busy = false
            }
        }
    }

    fun close() {
        job?.cancel()
        engine.closeQuietly()
        window = null
    }
}
