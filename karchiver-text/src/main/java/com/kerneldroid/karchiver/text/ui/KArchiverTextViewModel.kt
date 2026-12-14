package com.kerneldroid.karchiver.text.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kerneldroid.karchiver.text.api.TextDocumentSource
import com.kerneldroid.karchiver.text.api.TextSessionStore

internal data class UndoPatch(
    val offset: Int,
    val removed: String,
    val added: String,
    val selBefore: TextRange,
    val selAfter: TextRange
) {
    val costChars: Int get() = removed.length + added.length
}

class KArchiverTextViewModel : ViewModel() {
    var resolvedSource: TextDocumentSource? = null
    private var initialPassword: CharArray? = null
    var archiveSaved: Boolean = false
    var sessionLoadedInVm: Boolean = false

    internal val retainedView = RetainedEditorView()

    internal val saveOperation = TextSaveOperation(viewModelScope)

    internal val undoStack = mutableStateListOf<UndoPatch>()
    internal val redoStack = mutableStateListOf<UndoPatch>()
    internal var lastUndoEditMillis: Long = 0L

    var previewMode by mutableStateOf(false)
    var showSearchBar by mutableStateOf(false)
    var showReplaceRow by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var replaceQuery by mutableStateOf("")
    var searchCaseSensitive by mutableStateOf(false)

    fun setInitialPassword(chars: CharArray?) {
        initialPassword?.fill('\u0000')
        initialPassword = chars
    }

    fun consumeInitialPassword(): CharArray? {
        val out = initialPassword
        initialPassword = null
        return out
    }

    override fun onCleared() {
        resolvedSource?.sessionKey?.let { TextSessionStore.remove(it) }
        initialPassword?.fill('\u0000')
        initialPassword = null
        super.onCleared()
    }
}
