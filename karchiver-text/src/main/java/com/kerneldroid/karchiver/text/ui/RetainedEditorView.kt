package com.kerneldroid.karchiver.text.ui

import com.kerneldroid.karchiver.text.api.TextEditorSession

internal class RetainedEditorView {

    var session: TextEditorSession? = null
        private set

    var closeRequested: Boolean = false
        private set

    fun publish(session: TextEditorSession?) {
        this.session = session
    }

    fun owns(done: TextSaveOperation.Outcome): Boolean {
        val current = session ?: return false
        return current.key == done.session.key && current.baseline == done.session.baseline
    }

    fun applyOutcome(done: TextSaveOperation.Outcome): TextEditorSession? {
        val current = session ?: return null
        if (!owns(done)) return null
        val saved = done.session
        val updated = done.result.fold(
            onSuccess = { newMode ->
                current.copy(
                    baseline = done.baseline,
                    originalText = saved.text,
                    originalCharsetName = saved.charsetName,
                    originalLineEnding = saved.lineEnding,
                    accessMode = newMode,
                    sourceModifiedMillis = done.modifiedMillis,
                    updatedAtMillis = System.currentTimeMillis()
                )
            },
            onFailure = { current.copy(baseline = done.baseline) }
        )
        session = updated
        if (done.result.isSuccess && done.closeAfter) {
            closeRequested = true
        }
        return updated
    }
}
