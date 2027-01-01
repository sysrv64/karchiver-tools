package com.kerneldroid.karchiver.text.ui

import com.kerneldroid.karchiver.text.api.closeQuietly
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.kerneldroid.karchiver.text.api.PagedTextEngine
import com.kerneldroid.karchiver.text.api.TEXT_PAGE_BYTES
import com.kerneldroid.karchiver.text.api.TextPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible

/** ViewModel-owned, so rotation neither reopens the source nor loses the current window. */
internal class PagedTextController(
    val displayName: String,
    private val engine: PagedTextEngine,
    private val scope: CoroutineScope
) {
    private val history = ArrayList<TextPage>(4)
    private var index = -1
    private var job: Job? = null
    var page by mutableStateOf<TextPage?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    val size: Long? get() = engine.size
    val canSeek: Boolean get() = engine.canSeek
    val firstOffset: Long get() = engine.firstOffset
    val encoding: String get() = engine.charset.name()
    val canPrevious: Boolean get() = index > 0 || (canSeek && (page?.start ?: firstOffset) > firstOffset)
    val canNext: Boolean get() = index + 1 < history.size || page?.hasNext == true

    fun begin() { if (page == null && !busy && !failed) load(firstOffset, reset = true) }

    fun next() {
        if (busy || failed) return
        if (index + 1 < history.size) {
            page = history[++index]
        } else {
            val current = page ?: return
            if (current.hasNext) load(current.endExclusive)
        }
    }

    fun previous() {
        if (busy || failed) return
        if (index > 0) {
            page = history[--index]
        } else if (canSeek) {
            page?.let { load((it.start - TEXT_PAGE_BYTES).coerceAtLeast(firstOffset), reset = true) }
        }
    }

    fun jump(offset: Long) {
        if (!canSeek || busy || failed) return
        val end = size ?: return
        load(offset.coerceIn(firstOffset, end.coerceAtLeast(firstOffset)), reset = true)
    }

    fun tail() {
        if (!canSeek) return
        size?.let { jump((it - TEXT_PAGE_BYTES).coerceAtLeast(firstOffset)) }
    }

    private fun load(offset: Long, reset: Boolean = false) {
        if (busy || failed) return
        busy = true
        job = scope.launch {
            try {
                val next = runInterruptible(Dispatchers.IO) { engine.read(offset) }
                if (reset) history.clear()
                history.add(next)
                if (history.size > 4) history.removeAt(0)
                index = history.lastIndex
                page = next
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Never publish partial bytes or retry a pipe from an uncertain offset.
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
        history.clear()
        index = -1
        page = null
    }
}

