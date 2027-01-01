package com.kerneldroid.karchiver.text.api

import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.PushbackInputStream
import java.io.SequenceInputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The editable Compose field is a single paragraph layout, not a virtual
 * document. Keep its input bounded independently of the save/archive limit.
 * Larger documents are read in fixed-size, read-only windows.
 */
const val TEXT_EDITOR_BYTE_BUDGET = 128 * 1024
const val TEXT_PAGE_BYTES = 32 * 1024

/** Used during cancellation and handoff so a close failure cannot replace the original result. */
internal fun Closeable.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
        // The caller no longer owns a usable stream.
    }
}

data class TextInputPayload(val bytes: ByteArray, val pages: PagedTextEngine? = null)

data class TextPage(
    val start: Long,
    val endExclusive: Long,
    val text: String,
    val hasNext: Boolean,
    val malformed: Boolean
)

/**
 * One authorized input, no temporary files, mmap, full-file index or unbounded
 * cache. File descriptors that support seek allow jump/tail; pipes are strictly
 * sequential. One caller owns the engine and must close it, even on failure.
 * All read/navigation methods are blocking and must run on an IO dispatcher.
 */
class PagedTextEngine private constructor(
    private val input: InputStream,
    private val fileInput: FileInputStream?,
    val size: Long?,
    val charset: Charset,
    private val bomLength: Int,
    private val ownedBytes: ByteArray?,
    private val memoryInput: ByteArrayInputStream? = null
) : Closeable {
    private val closed = AtomicBoolean(false)
    private val stream = PushbackInputStream(input, 8)
    private var cursor = 0L
    val canSeek: Boolean get() = (fileInput != null || memoryInput != null) && size != null
    val firstOffset: Long get() = bomLength.toLong()

    fun first(): TextPage = read(firstOffset)

    /** A seek aligns past a partial Unicode character; sequential reads never skip one. */
    fun read(offset: Long): TextPage = readWindow(offset, null)

    /** A prior window must end exactly at the retained boundary, even when
     * aligning its start skipped part of a UTF-8 character or UTF-16 pair. */
    internal fun before(boundary: Long): TextPage {
        require(canSeek && boundary > firstOffset && boundary <= checkNotNull(size))
        var offset = (boundary - TEXT_PAGE_BYTES).coerceAtLeast(firstOffset)
        if ((charset == Charsets.UTF_16LE || charset == Charsets.UTF_16BE) &&
            (offset - firstOffset) % 2L != 0L && offset < boundary
        ) {
            offset++
        }
        return readWindow(offset, boundary)
    }

    private fun readWindow(offset: Long, stop: Long?): TextPage {
        check(!closed.get()) { "Document closed" }
        require(offset >= firstOffset && (size == null || offset <= size)) { "Invalid document offset" }
        var start = offset
        if (canSeek) {
            if (charset == Charsets.UTF_16LE || charset == Charsets.UTF_16BE) {
                // Align to whole UTF-16 code units, relative to the BOM.
                start -= (start - firstOffset) % 2
            }
            // Discard previous pushback by using the direct file stream for
            // seekable inputs. No other descriptor is reopened by pathname.
            if (fileInput != null) {
                fileInput.channel.position(start)
            } else {
                val memory = checkNotNull(memoryInput)
                memory.reset()
                if (memory.skip(start) != start) throw IOException("Document changed while reading")
            }
        } else {
            if (cursor == 0L && offset == firstOffset) {
                repeat(bomLength) { if (stream.read() == -1) throw IOException("Incomplete byte order mark") }
                cursor = firstOffset
            }
            if (offset != cursor) throw IOException("This source is sequential")
        }
        val source = if (canSeek) input else stream
        val buffer = ByteArray(TEXT_PAGE_BYTES + 4)
        try {
            val maximum = (stop ?: size)?.let { (it - start).coerceIn(0L, TEXT_PAGE_BYTES.toLong()).toInt() }
                ?: TEXT_PAGE_BYTES
            var count = 0
            while (count < maximum) {
                val n = source.read(buffer, count, maximum - count)
                if (n < 0) break
                if (n == 0 || n > maximum - count) throw IOException("Invalid text stream read length")
                count += n
            }
            val actualEnd = Math.addExact(start, count.toLong())
            val more = if (size != null) actualEnd < size && count == maximum
            else if (count == maximum) {
                val next = stream.read()
                if (next >= 0) stream.unread(next)
                next >= 0
            } else false
            // If a supposedly stable descriptor shortened, surface the change.
            if (size != null && count != maximum) throw IOException("Document changed while reading")
            var from = 0
            if (canSeek && start > firstOffset && start != cursor) {
                if (charset == Charsets.UTF_8) {
                    while (from < minOf(count, 3) && (buffer[from].toInt() and 0xc0) == 0x80) from++
                } else if ((charset == Charsets.UTF_16LE || charset == Charsets.UTF_16BE) &&
                    count >= 2 && codeUnit(buffer, 0, charset) in 0xdc00..0xdfff) {
                    from = 2
                }
            }
            var end = if (more && stop == null) completePrefix(buffer, count, charset) else count
            if (end < from) end = from
            // Prefer keeping CRLF together; never split a surrogate pair.
            if (more && stop == null && end > from) {
                val wide = charset == Charsets.UTF_16LE || charset == Charsets.UTF_16BE
                if (wide && end - from >= 2 && codeUnit(buffer, end - 2, charset) == 13) end -= 2
                else if (!wide && buffer[end - 1] == 13.toByte()) end--
            }
            if (count > 0 && end <= 0) throw IOException("Text window made no progress")
            if (!canSeek && end < count) stream.unread(buffer, end, count - end)
            val pageEnd = Math.addExact(start, end.toLong())
            cursor = pageEnd
            val decoded = try {
                charset.newDecoder().decode(ByteBuffer.wrap(buffer, from, end - from)).toString() to false
            } catch (_: CharacterCodingException) {
                String(buffer, from, end - from, charset) to true
            }
            return TextPage(
                Math.addExact(start, from.toLong()), pageEnd,
                decoded.first.replace("\r\n", "\n"), more || end < count, decoded.second
            )
        } finally {
            buffer.fill(0)
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            try { stream.close() } finally { ownedBytes?.fill(0) }
        }
    }

    companion object {
        /** Transfer ownership of the input. On every failure the descriptor is closed. */
        internal fun open(input: InputStream, prefix: ByteArray, declaredSize: Long?, allowSeek: Boolean): PagedTextEngine {
            var owned: ByteArray? = null
            try {
                val (encoding, bom) = pageEncoding(prefix)
                val file = if (allowSeek) input as? FileInputStream else null
                val seekSize = file?.let {
                    try {
                        val length = it.channel.size()
                        if (length > 0 && length >= prefix.size && (declaredSize == null || declaredSize == length)) {
                            it.channel.position(0)
                            length
                        } else null
                    } catch (_: IOException) { null }
                }
                if (seekSize != null) {
                    return PagedTextEngine(input, file, seekSize, encoding, bom, null)
                }
                // The probe bytes have already been consumed from a pipe.
                // The engine keeps one private bounded copy, wiped on close.
                owned = prefix.copyOf()
                val combined = SequenceInputStream(ByteArrayInputStream(owned), input)
                return PagedTextEngine(combined, null, declaredSize?.takeIf { it >= prefix.size }, encoding, bom, owned)
            } catch (e: Throwable) {
                owned?.fill(0)
                input.closeQuietly()
                throw e
            }
        }

        /** Used only for already bounded archive entries and legacy backends. */
        fun fromBytes(bytes: ByteArray): PagedTextEngine {
            val (encoding, bom) = pageEncoding(bytes, incompleteAllowed = false)
            val owned = bytes.copyOf()
            val memory = ByteArrayInputStream(owned)
            return PagedTextEngine(memory, null, owned.size.toLong(), encoding, bom, owned, memory)
        }
    }
}

/**
 * Read no more than the editable budget plus one byte, regardless of metadata.
 * Only the caller's own whole regular-file stream may opt in to seeking.
 * An Android content-provider asset can expose just a slice of a descriptor;
 * seeking such an input's underlying channel would escape that slice.
 */
fun readTextForEditor(
    input: InputStream,
    declaredSize: Long? = null,
    allowSeek: Boolean = false
): TextInputPayload {
    val buffer = ByteArray(TEXT_EDITOR_BYTE_BUDGET + 1)
    var transferred = false
    try {
        var count = 0
        while (count < buffer.size) {
            val n = input.read(buffer, count, buffer.size - count)
            if (n < 0) break
            if (n == 0 || n > buffer.size - count) throw IOException("Invalid text stream read length")
            count += n
        }
        val bytes = buffer.copyOf(count)
        if (count <= TEXT_EDITOR_BYTE_BUDGET) {
            if (declaredSize != null && declaredSize >= 0 && declaredSize != count.toLong()) {
                bytes.fill(0)
                throw IOException("Document changed while reading")
            }
            return TextInputPayload(bytes)
        }
        if (declaredSize != null && declaredSize >= 0 && declaredSize < count.toLong()) {
            bytes.fill(0)
            throw IOException("Document changed while reading")
        }
        return try {
            val engine = PagedTextEngine.open(input, bytes, declaredSize, allowSeek)
            transferred = true
            TextInputPayload(bytes, engine)
        } catch (e: Throwable) {
            bytes.fill(0)
            throw e
        }
    } finally {
        buffer.fill(0)
        if (!transferred) input.close()
    }
}

/**
 * Use from an IO dispatcher. Cancellation closes the descriptor even while a
 * provider blocks inside read, and also disposes a result cancelled in transit.
 */
suspend fun readTextForEditorCancellable(
    input: InputStream,
    declaredSize: Long? = null,
    allowSeek: Boolean = false
): TextInputPayload = suspendCancellableCoroutine { continuation ->
    val pending = AtomicReference<TextInputPayload?>()
    fun discard() {
        pending.getAndSet(null)?.let {
            it.pages?.closeQuietly()
            it.bytes.fill(0)
        }
    }
    continuation.invokeOnCancellation {
        input.closeQuietly()
        discard()
    }
    try {
        val result = readTextForEditor(input, declaredSize, allowSeek)
        pending.set(result)
        if (!continuation.isActive) {
            discard()
            return@suspendCancellableCoroutine
        }
        continuation.resumeWith(Result.success(result))
    } catch (e: Exception) {
        discard()
        continuation.resumeWith(Result.failure(e))
    }
}

/** Avoid platform paragraph constraints even for small but adversarially dense text. */
internal fun needsPagedLayout(text: String): Boolean {
    var lines = 1
    var lineLength = 0
    var estimatedWrappedLines = 1
    for (ch in text) {
        if (ch == '\n' || ch == '\r' || ch == '\u2028' || ch == '\u2029') {
            lines++
            estimatedWrappedLines++
            lineLength = 0
        } else {
            val previous = lineLength
            lineLength += when {
                ch == '\t' -> 8
                ch.code >= 0x2e80 -> 2
                else -> 1
            }
            estimatedWrappedLines += lineLength / 24 - previous / 24
        }
        if (lines > 700 || lineLength > 2048 || estimatedWrappedLines > 900) return true
    }
    return false
}

private fun codeUnit(bytes: ByteArray, i: Int, charset: Charset): Int {
    val a = bytes[i].toInt() and 255
    val b = bytes[i + 1].toInt() and 255
    return if (charset == Charsets.UTF_16LE) a or (b shl 8) else (a shl 8) or b
}

/** Preserve incomplete sequences at the end of a window, even if invalid input follows. */
private fun completePrefix(bytes: ByteArray, length: Int, charset: Charset): Int {
    if (charset == Charsets.UTF_16LE || charset == Charsets.UTF_16BE) {
        var end = length - length % 2
        if (end >= 2 && codeUnit(bytes, end - 2, charset) in 0xd800..0xdbff) end -= 2
        return end
    }
    if (charset != Charsets.UTF_8 || length == 0) return length
    var lead = length - 1
    while (lead > 0 && length - lead <= 3 && bytes[lead].toInt() and 0xc0 == 0x80) lead--
    val first = bytes[lead].toInt() and 255
    val needed = when (first) {
        in 0xc2..0xdf -> 2
        in 0xe0..0xef -> 3
        in 0xf0..0xf4 -> 4
        else -> 1
    }
    return if (needed > length - lead) lead else length
}

private fun pageEncoding(bytes: ByteArray, incompleteAllowed: Boolean = true): Pair<Charset, Int> {
    fun at(i: Int, value: Int) = i < bytes.size && bytes[i].toInt() and 255 == value
    if ((at(0,255) && at(1,254) && at(2,0) && at(3,0)) ||
        (at(0,0) && at(1,0) && at(2,254) && at(3,255))) throw IOException("UTF-32 documents are not supported")
    if (at(0,239) && at(1,187) && at(2,191)) return Charsets.UTF_8 to 3
    if (at(0,255) && at(1,254)) return Charsets.UTF_16LE to 2
    if (at(0,254) && at(1,255)) return Charsets.UTF_16BE to 2
    val prefix = if (incompleteAllowed) completePrefix(bytes, bytes.size, Charsets.UTF_8) else bytes.size
    return try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, 0, prefix))
        Charsets.UTF_8 to 0
    } catch (_: CharacterCodingException) {
        Charsets.ISO_8859_1 to 0
    }
}

/** At most 512 UTF-16 units or 16 rows per layout; no huge paragraph or split surrogate. */
internal fun splitTextPage(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val blocks = ArrayList<String>()
    var start = 0
    var lines = 0
    var i = 0
    while (i < text.length) {
        val width = if (Character.isHighSurrogate(text[i]) && i + 1 < text.length &&
            Character.isLowSurrogate(text[i + 1])) 2 else 1
        if (i - start + width > 512 || lines >= 16) {
            blocks.add(text.substring(start, i))
            start = i
            lines = 0
        }
        if (text[i] == '\n') lines++
        i += width
    }
    if (start < text.length) blocks.add(text.substring(start))
    return blocks
}
