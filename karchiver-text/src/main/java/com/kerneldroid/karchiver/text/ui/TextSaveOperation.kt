package com.kerneldroid.karchiver.text.ui

import com.kerneldroid.karchiver.text.api.TextAccessMode
import com.kerneldroid.karchiver.text.api.TextDocumentBackend
import com.kerneldroid.karchiver.text.api.TextDocumentSource
import com.kerneldroid.karchiver.text.api.TextEditorSession
import com.kerneldroid.karchiver.text.api.TextSessionStore
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class TextSaveOperation(private val scope: CoroutineScope) {

    class Outcome(
        val claim: Long,
        val session: TextEditorSession,
        val baseline: Long,
        val result: Result<TextAccessMode>,
        val modifiedMillis: Long,
        val notice: String?,
        val closeAfter: Boolean,
        val fromPasswordPrompt: Boolean
    ) {
        val isArchiveSave: Boolean
            get() = result.isSuccess && session.source is TextDocumentSource.ArchiveEntry
    }

    private val _pending = MutableStateFlow<TextEditorSession?>(null)
    val pending: StateFlow<TextEditorSession?> = _pending.asStateFlow()

    private val _outcome = MutableStateFlow<Outcome?>(null)
    val outcome: StateFlow<Outcome?> = _outcome.asStateFlow()

    val isBusy: Boolean
        get() = _pending.value != null || _outcome.value != null

    fun start(
        backend: TextDocumentBackend,
        session: TextEditorSession,
        bytes: ByteArray,
        password: CharArray?,
        closeAfter: Boolean = false,
        fromPasswordPrompt: Boolean = false,
        onArchiveSaved: () -> Unit = {}
    ): Boolean {
        val claim = if (isBusy) null else TextSessionStore.tryBeginSave(session.key, session.baseline)
        if (claim == null) {
            bytes.fill(0)
            password?.fill('\u0000')
            return false
        }
        _pending.value = session
        scope.launch(start = CoroutineStart.ATOMIC) {
            withContext(NonCancellable) {
                var result: Result<TextAccessMode> = Result.failure(IllegalStateException("Save interrupted"))
                var modified = 0L
                var notice: String? = null
                try {
                    result = try {
                        backend.saveDocument(session.source, bytes, password)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    notice = runCatching { backend.consumeLastSaveNotice() }.getOrNull()
                    if (result.isSuccess) {
                        modified = runCatching { backend.getSourceModifiedMillis(session.source) }.getOrDefault(0L)
                    }
                } finally {
                    bytes.fill(0)
                    password?.fill('\u0000')
                    val next = TextSessionStore.finishSave(session.key, claim) ?: session.baseline
                    val done = Outcome(claim, session, next, result, modified, notice, closeAfter, fromPasswordPrompt)
                    if (done.isArchiveSave) {
                        onArchiveSaved()
                    }
                    _outcome.value = done
                    _pending.value = null
                }
            }
        }
        return true
    }

    fun consume(): Outcome? {
        val done = _outcome.value ?: return null
        return if (_outcome.compareAndSet(done, null)) done else null
    }
}
