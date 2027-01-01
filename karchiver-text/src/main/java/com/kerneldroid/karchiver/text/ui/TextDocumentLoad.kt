package com.kerneldroid.karchiver.text.ui

import com.kerneldroid.karchiver.text.api.closeQuietly
import com.kerneldroid.karchiver.text.api.DecodedText
import com.kerneldroid.karchiver.text.api.DocumentTooLarge
import com.kerneldroid.karchiver.text.api.LoadedTextDocument
import com.kerneldroid.karchiver.text.api.PagedTextEngine
import com.kerneldroid.karchiver.text.api.TextAccessMode
import com.kerneldroid.karchiver.text.api.TextDocumentBackend
import com.kerneldroid.karchiver.text.api.TextDocumentSource
import com.kerneldroid.karchiver.text.api.TEXT_EDITOR_BYTE_BUDGET
import com.kerneldroid.karchiver.text.api.decodeText
import com.kerneldroid.karchiver.text.api.needsPagedLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class DecodedDocument(val metadata: LoadedTextDocument, val content: DecodedText)

/** A backend is allowed to throw or return Result.failure. Never publish a cancelled read. */
internal suspend fun TextDocumentBackend.loadDecoded(
    source: TextDocumentSource,
    password: CharArray?,
    charsetOverride: String? = null
): Result<DecodedDocument> {
    return try {
        val doc = loadDocument(source, password).getOrThrow()
        var pages = doc.pages
        var transferred = false
        try {
            currentCoroutineContext().ensureActive()
            val content = withContext(Dispatchers.Default) {
                if (pages == null) {
                    val decoded = doc.decodeText(charsetOverride)
                    if (doc.bytes.size > TEXT_EDITOR_BYTE_BUDGET || needsPagedLayout(decoded.text)) {
                        if (charsetOverride != null) throw DocumentTooLarge()
                        pages = PagedTextEngine.fromBytes(doc.bytes)
                    }
                    decoded
                } else {
                    if (charsetOverride != null) throw DocumentTooLarge()
                    DecodedText("", checkNotNull(pages).charset.name(), false, false)
                }
            }
            currentCoroutineContext().ensureActive()
            val paged = pages
            val result = if (paged == null) {
                DecodedDocument(doc.copy(bytes = byteArrayOf()), content)
            } else {
                DecodedDocument(
                    doc.copy(
                        source = when (val original = doc.source) {
                            is TextDocumentSource.LocalFile -> original.copy(accessMode = TextAccessMode.SAF_READ_ONLY)
                            is TextDocumentSource.ArchiveEntry -> original.copy(editable = false)
                            is TextDocumentSource.UriDocument -> original.copy(canWrite = false)
                            is TextDocumentSource.Scratch -> original
                        },
                        bytes = byteArrayOf(), accessMode = TextAccessMode.SAF_READ_ONLY, pages = paged
                    ),
                    DecodedText("", paged.charset.name(), false, false)
                )
            }
            transferred = true
            Result.success(result)
        } finally {
            doc.bytes.fill(0)
            if (!transferred) pages?.closeQuietly()
        }
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        Result.failure(e)
    }
}
