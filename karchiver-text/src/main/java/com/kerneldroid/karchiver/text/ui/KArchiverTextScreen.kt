package com.kerneldroid.karchiver.text.ui

import android.content.Context
import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kerneldroid.karchiver.text.R
import com.kerneldroid.karchiver.text.api.KArchiverTextRuntime
import com.kerneldroid.karchiver.text.api.LineEnding
import com.kerneldroid.karchiver.text.api.LoadedTextDocument
import com.kerneldroid.karchiver.text.api.TextAccessMode
import com.kerneldroid.karchiver.text.api.TextDocumentSource
import com.kerneldroid.karchiver.text.api.TextEditorSession
import com.kerneldroid.karchiver.text.api.TextFormat
import com.kerneldroid.karchiver.text.api.TextSessionStore
import com.kerneldroid.karchiver.text.api.encodeTextWithBom
import com.kerneldroid.karchiver.text.format.JsonTools
import com.kerneldroid.karchiver.text.format.SyntaxHighlightVisualTransformation
import com.kerneldroid.karchiver.text.format.TextPreviewPane
import com.kerneldroid.karchiver.text.format.detectTextFormat
import com.kerneldroid.karchiver.text.theme.LocalTextAppearance
import java.nio.charset.Charset
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TopCornerRadius = 32.dp
private val WideScreenThreshold = 840.dp
private val WideContentMaxWidth = 840.dp
private const val BAR_TINT_MILLIS = 600
private const val MAX_UNDO_STEPS = 200
private const val MAX_UNDO_DELTA_CHARS = 2_000_000
private const val UNDO_COALESCE_WINDOW_MS = 800L
private const val MAX_SEARCH_MATCHES = 2_000
private const val LOAD_ATTEMPTS = 20
private const val LOAD_RETRY_DELAY_MS = 250L
private const val PREFS_NAME = "karchiver_text_prefs"
private const val PREF_LINE_NUMBERS = "show_line_numbers"
private const val PREF_WORD_WRAP = "word_wrap"
private const val PREF_SYMBOL_BAR = "show_symbol_bar"
private const val PREF_MONOSPACE = "monospace"
private const val PREF_FONT_SIZE = "font_size_sp"

private enum class PendingPasswordAction { OPEN, SAVE }

private fun computeUndoPatch(before: TextFieldValue, after: TextFieldValue): UndoPatch {
    val a = before.text
    val b = after.text
    val minLen = minOf(a.length, b.length)
    var prefix = 0
    while (prefix < minLen && a[prefix] == b[prefix]) {
        prefix++
    }
    var suffix = 0
    while (suffix < minLen - prefix && a[a.length - 1 - suffix] == b[b.length - 1 - suffix]) {
        suffix++
    }
    return UndoPatch(
        offset = prefix,
        removed = a.substring(prefix, a.length - suffix),
        added = b.substring(prefix, b.length - suffix),
        selBefore = before.selection,
        selAfter = after.selection
    )
}

private fun tryCoalescePatch(prev: UndoPatch, next: UndoPatch, elapsedMs: Long): UndoPatch? {
    if (elapsedMs > UNDO_COALESCE_WINDOW_MS) return null
    if (prev.removed.isEmpty() && next.removed.isEmpty() && prev.added.isNotEmpty() && next.added.length == 1) {
        val ch = next.added[0]
        if (!ch.isWhitespace() && !prev.added.last().isWhitespace() && next.offset == prev.offset + prev.added.length) {
            return prev.copy(
                added = prev.added + next.added,
                selAfter = next.selAfter
            )
        }
    }
    if (prev.added.isEmpty() && next.added.isEmpty() && prev.removed.isNotEmpty() && next.removed.length == 1) {
        val ch = next.removed[0]
        if (!ch.isWhitespace() && !prev.removed.first().isWhitespace() && next.offset + next.removed.length == prev.offset) {
            return prev.copy(
                offset = next.offset,
                removed = next.removed + prev.removed,
                selAfter = next.selAfter
            )
        }
    }
    return null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KArchiverTextScreen(
    initialSource: TextDocumentSource?,
    viewModel: KArchiverTextViewModel = remember { KArchiverTextViewModel() },
    onArchiveSaved: () -> Unit = {},
    onExit: () -> Unit
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val appearance = LocalTextAppearance.current
    val backend = KArchiverTextRuntime.backend
    val colors = MaterialTheme.colorScheme
    val prefs = remember(context) { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    var activeSessionKey by remember { mutableStateOf(initialSource?.sessionKey) }
    val ownedAtEntry = remember { viewModel.retainedView.session }
    fun restoredSession(key: String?): TextEditorSession? =
        key?.let { k -> viewModel.retainedView.session?.takeIf { it.key == k } }
    var currentSession by remember(activeSessionKey) {
        mutableStateOf(restoredSession(activeSessionKey))
    }
    fun ownSession(session: TextEditorSession?) {
        viewModel.retainedView.publish(session)
        currentSession = session
    }
    var loading by remember { mutableStateOf(initialSource != null && currentSession == null) }
    var savingAs by remember { mutableStateOf(false) }
    val savePending by viewModel.saveOperation.pending.collectAsState()
    val saveOutcome by viewModel.saveOperation.outcome.collectAsState()
    val saving = savingAs || savePending != null || saveOutcome != null
    var loadError by remember { mutableStateOf<String?>(null) }

    var pendingPasswordAction by remember { mutableStateOf<Pair<TextDocumentSource, PendingPasswordAction>?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var pendingCloseAfterSave by remember { mutableStateOf(false) }
    val passwordState = rememberTextFieldState()

    var showUnsavedDialog by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var showGoToLineDialog by remember { mutableStateOf(false) }
    var showSaveAsDialog by remember { mutableStateOf(false) }
    var pendingOverwrite by remember { mutableStateOf<Pair<String, String>?>(null) }

    var showLineNumbers by remember { mutableStateOf(prefs.getBoolean(PREF_LINE_NUMBERS, true)) }
    var wordWrap by remember { mutableStateOf(prefs.getBoolean(PREF_WORD_WRAP, true)) }
    var showSymbolBar by remember { mutableStateOf(prefs.getBoolean(PREF_SYMBOL_BAR, true)) }
    var monospace by remember { mutableStateOf(prefs.getBoolean(PREF_MONOSPACE, true)) }
    var fontSizeSp by remember { mutableFloatStateOf(prefs.getFloat(PREF_FONT_SIZE, 14f).coerceIn(11f, 22f)) }

    val undoStack = viewModel.undoStack
    val redoStack = viewModel.redoStack
    val editorVScroll = rememberScrollState()
    val editorHScroll = rememberScrollState()
    var textLayoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }

    var fieldValue by remember(activeSessionKey) {
        val s = restoredSession(activeSessionKey)
        mutableStateOf(
            TextFieldValue(
                text = s?.text.orEmpty(),
                selection = TextRange(
                    (s?.cursorStart ?: 0).coerceIn(0, (s?.text?.length ?: 0)),
                    (s?.cursorEnd ?: 0).coerceIn(0, (s?.text?.length ?: 0))
                )
            )
        )
    }

    fun scrollToOffset(offset: Int) {
        val layout = textLayoutResult ?: return
        val safe = offset.coerceIn(0, layout.layoutInput.text.length)
        val rect = layout.getCursorRect(safe)
        val marginPx = with(density) { 96.dp.toPx() }
        val targetY = (rect.top - marginPx).coerceAtLeast(0f).roundToInt()
        val targetX = if (!wordWrap) (rect.left - marginPx).coerceAtLeast(0f).roundToInt() else null
        scope.launch {
            editorVScroll.animateScrollTo(targetY)
            if (targetX != null) {
                editorHScroll.animateScrollTo(targetX)
            }
        }
    }

    fun openSource(
        source: TextDocumentSource,
        passwordChars: CharArray? = null,
        forceReload: Boolean = false,
        fromPasswordPrompt: Boolean = false
    ) {
        if (viewModel.saveOperation.isBusy) {
            passwordChars?.fill('\u0000')
            return
        }
        if (source is TextDocumentSource.Scratch) {
            passwordChars?.fill('\u0000')
            val existing = TextSessionStore.get(source.sessionKey)
            val session = existing ?: TextEditorSession(
                key = source.sessionKey,
                source = source,
                accessMode = TextAccessMode.LOCAL_WRITABLE,
                format = detectTextFormat(source.displayName),
                text = "",
                originalText = "",
                charsetName = "UTF-8",
                lineEnding = LineEnding.LF,
                baseline = TextSessionStore.newBaseline(source.sessionKey)
            ).also { TextSessionStore.put(it) }
            activeSessionKey = session.key
            ownSession(session)
            fieldValue = TextFieldValue(
                text = session.text,
                selection = TextRange(
                    session.cursorStart.coerceIn(0, session.text.length),
                    session.cursorEnd.coerceIn(0, session.text.length)
                )
            )
            loading = false
            loadError = null
            return
        }

        val b = backend
        if (b == null) {
            passwordChars?.fill('\u0000')
            loading = false
            loadError = "Backend unavailable"
            return
        }

        loading = true
        loadError = null
        scope.launch {
            try {
                val existing = TextSessionStore.get(source.sessionKey)
                if (!forceReload && existing != null) {
                    val diskMod = b.getSourceModifiedMillis(source)
                    val isFresh = existing.isDirty ||
                        (if (diskMod > 0L) diskMod == existing.sourceModifiedMillis else viewModel.sessionLoadedInVm)
                    if (isFresh) {
                        if (passwordChars != null) {
                            TextSessionStore.setPassword(existing.key, passwordChars)
                        }
                        viewModel.sessionLoadedInVm = true
                        activeSessionKey = existing.key
                        ownSession(existing)
                        fieldValue = TextFieldValue(
                            text = existing.text,
                            selection = TextRange(
                                existing.cursorStart.coerceIn(0, existing.text.length),
                                existing.cursorEnd.coerceIn(0, existing.text.length)
                            )
                        )
                        loading = false
                        loadError = null
                        return@launch
                    }
                }

                var res: Result<LoadedTextDocument>
                var installed: Long? = null
                var attempts = 0
                do {
                    if (attempts > 0) delay(LOAD_RETRY_DELAY_MS)
                    val ticket = TextSessionStore.loadTicket(source.sessionKey)
                    res = b.loadDocument(source, passwordChars)
                    val doc = res.getOrNull() ?: break
                    installed = TextSessionStore.completeLoad(source.sessionKey, ticket)
                    if (installed == null) doc.bytes.fill(0)
                    attempts++
                } while (installed == null && attempts < LOAD_ATTEMPTS)
                loading = false
                if (res.isSuccess && installed == null) {
                    loadError = "Document changed while loading"
                    return@launch
                }
                res.onSuccess { doc ->
                    val normalized = try {
                        val charset = runCatching { Charset.forName(doc.charsetName) }.getOrElse { Charsets.UTF_8 }
                        val bomOffset = doc.bomLength.coerceIn(0, doc.bytes.size)
                        String(doc.bytes, bomOffset, doc.bytes.size - bomOffset, charset).replace("\r\n", "\n")
                    } finally {
                        doc.bytes.fill(0)
                    }
                    if (passwordChars != null) {
                        TextSessionStore.setPassword(source.sessionKey, passwordChars)
                    }
                    val session = TextEditorSession(
                        key = source.sessionKey,
                        source = doc.source,
                        accessMode = doc.accessMode,
                        format = detectTextFormat(doc.source.displayName),
                        text = normalized,
                        originalText = normalized,
                        charsetName = doc.charsetName,
                        lineEnding = doc.lineEnding,
                        hasBom = doc.bomLength > 0 && doc.charsetName.equals("UTF-8", ignoreCase = true),
                        isEncryptedArchive = (doc.source as? TextDocumentSource.ArchiveEntry)?.isEncrypted == true ||
                            passwordChars != null,
                        sourceModifiedMillis = doc.lastModifiedMillis,
                        baseline = installed!!
                    )
                    TextSessionStore.put(session)
                    viewModel.sessionLoadedInVm = true
                    activeSessionKey = session.key
                    ownSession(session)
                    fieldValue = TextFieldValue(normalized)
                    passwordError = null
                    undoStack.clear()
                    redoStack.clear()
                    viewModel.previewMode = false
                }.onFailure { err ->
                    val msg = err.message.orEmpty()
                    if (msg.contains("password", ignoreCase = true) ||
                        msg.contains("encrypted", ignoreCase = true)
                    ) {
                        passwordError = if (fromPasswordPrompt || msg.contains("incorrect", ignoreCase = true) || msg.contains("wrong", ignoreCase = true)) {
                            resources.getString(R.string.kt_password_incorrect)
                        } else {
                            null
                        }
                        pendingPasswordAction = source to PendingPasswordAction.OPEN
                    } else {
                        loadError = msg.ifBlank { "Error" }
                    }
                }
            } finally {
                passwordChars?.fill('\u0000')
            }
        }
    }

    fun finishCloseIfRequested() {
        val session = viewModel.retainedView.takeCloseRequest() ?: return
        TextSessionStore.remove(session.key)
        activeSessionKey = null
        ownSession(null)
        onExit()
    }

    LaunchedEffect(Unit) {
        viewModel.saveOperation.outcome.collect { pending ->
            if (pending == null) return@collect
            val done = viewModel.saveOperation.consume() ?: return@collect
            val saved = done.session
            val updated = viewModel.retainedView.applyOutcome(done)
            val mine = updated != null
            if (updated != null) {
                TextSessionStore.put(updated)
                currentSession = updated
            }
            done.result.onSuccess {
                if (done.isArchiveSave) {
                    onArchiveSaved()
                }
                if (!mine) return@onSuccess
                passwordError = null
                snackbar.showSnackbar(done.notice ?: resources.getString(R.string.kt_saved))
                finishCloseIfRequested()
            }.onFailure { err ->
                if (!mine) return@onFailure
                val msg = err.message.orEmpty()
                if (msg.contains("password", ignoreCase = true) ||
                    msg.contains("encrypted", ignoreCase = true)
                ) {
                    pendingCloseAfterSave = done.closeAfter
                    passwordError = if (done.fromPasswordPrompt || msg.contains("incorrect", ignoreCase = true) || msg.contains("wrong", ignoreCase = true)) {
                        resources.getString(R.string.kt_password_incorrect)
                    } else {
                        null
                    }
                    pendingPasswordAction = saved.source to PendingPasswordAction.SAVE
                } else {
                    snackbar.showSnackbar(resources.getString(R.string.kt_save_failed, msg.ifBlank { "Error" }))
                }
            }
        }
    }

    LaunchedEffect(initialSource) {
        if (initialSource == null) {
            viewModel.consumeInitialPassword()?.fill('\u0000')
            onExit()
        } else if (viewModel.retainedView.closeRequested) {
            viewModel.consumeInitialPassword()?.fill('\u0000')
            finishCloseIfRequested()
        } else if (ownedAtEntry?.key == initialSource.sessionKey) {
            viewModel.consumeInitialPassword()?.fill('\u0000')
        } else {
            openSource(initialSource, viewModel.consumeInitialPassword())
        }
    }

    DisposableEffect(activeSessionKey) {
        onDispose {
            val s = activeSessionKey?.let { TextSessionStore.get(it) } ?: return@onDispose
            val updated = s.copy(
                cursorStart = fieldValue.selection.start,
                cursorEnd = fieldValue.selection.end
            )
            TextSessionStore.put(updated)
        }
    }

    fun pushUndoPatch(before: TextFieldValue, after: TextFieldValue) {
        val now = System.currentTimeMillis()
        val patch = computeUndoPatch(before, after)
        val merged = if (undoStack.isNotEmpty()) {
            tryCoalescePatch(undoStack.last(), patch, now - viewModel.lastUndoEditMillis)
        } else {
            null
        }
        if (merged != null) {
            undoStack[undoStack.lastIndex] = merged
        } else {
            undoStack.add(patch)
        }
        viewModel.lastUndoEditMillis = now
        var totalChars = undoStack.sumOf { it.costChars }
        while (undoStack.size > MAX_UNDO_STEPS || (undoStack.size > 1 && totalChars > MAX_UNDO_DELTA_CHARS)) {
            val removed = undoStack.removeAt(0)
            totalChars -= removed.costChars
        }
        redoStack.clear()
    }

    fun updateSessionText(newValue: TextFieldValue, recordUndo: Boolean = true) {
        val s = currentSession ?: return
        if (newValue.text == fieldValue.text) {
            fieldValue = newValue
            return
        }
        if (s.accessMode.isReadOnly) return
        if (recordUndo) {
            pushUndoPatch(fieldValue, newValue)
        }
        fieldValue = newValue
        val updated = s.copy(
            text = newValue.text,
            cursorStart = newValue.selection.start,
            cursorEnd = newValue.selection.end,
            updatedAtMillis = System.currentTimeMillis()
        )
        TextSessionStore.put(updated)
        ownSession(updated)
    }

    fun performUndo() {
        if (undoStack.isEmpty()) return
        val patch = undoStack.removeAt(undoStack.lastIndex)
        redoStack.add(patch)
        val cur = fieldValue.text
        val end = (patch.offset + patch.added.length).coerceAtMost(cur.length)
        val start = patch.offset.coerceIn(0, end)
        val nextText = cur.replaceRange(start, end, patch.removed)
        val safeSel = TextRange(
            patch.selBefore.start.coerceIn(0, nextText.length),
            patch.selBefore.end.coerceIn(0, nextText.length)
        )
        updateSessionText(TextFieldValue(nextText, safeSel), recordUndo = false)
        scrollToOffset(safeSel.start)
    }

    fun performRedo() {
        if (redoStack.isEmpty()) return
        val patch = redoStack.removeAt(redoStack.lastIndex)
        undoStack.add(patch)
        val cur = fieldValue.text
        val end = (patch.offset + patch.removed.length).coerceAtMost(cur.length)
        val start = patch.offset.coerceIn(0, end)
        val nextText = cur.replaceRange(start, end, patch.added)
        val safeSel = TextRange(
            patch.selAfter.start.coerceIn(0, nextText.length),
            patch.selAfter.end.coerceIn(0, nextText.length)
        )
        updateSessionText(TextFieldValue(nextText, safeSel), recordUndo = false)
        scrollToOffset(safeSel.start)
    }

    fun performSave(closeAfter: Boolean = false, fromPasswordPrompt: Boolean = false) {
        val s = currentSession ?: return
        val b = backend ?: return
        if (s.accessMode.isReadOnly) return
        if (s.source is TextDocumentSource.Scratch) {
            showSaveAsDialog = true
            return
        }
        if (saving) return
        val outText = if (s.lineEnding == LineEnding.CRLF) {
            s.text.replace("\n", "\r\n")
        } else {
            s.text
        }
        val started = viewModel.saveOperation.start(
            backend = b,
            session = s,
            bytes = encodeTextWithBom(outText, s.charsetName, s.hasBom),
            password = TextSessionStore.passwordCopy(s.key),
            closeAfter = closeAfter,
            fromPasswordPrompt = fromPasswordPrompt,
            onArchiveSaved = { viewModel.archiveSaved = true }
        )
        if (!started) {
            scope.launch {
                snackbar.showSnackbar(
                    resources.getString(R.string.kt_save_failed, resources.getString(R.string.kt_save_stale_view))
                )
            }
        }
    }

    fun performSaveAs(dirPath: String, fileName: String, overwrite: Boolean) {
        val s = currentSession ?: return
        val b = backend ?: return
        if (saving) return
        savingAs = true
        scope.launch {
            val outText = if (s.lineEnding == LineEnding.CRLF) s.text.replace("\n", "\r\n") else s.text
            val bytes = encodeTextWithBom(outText, s.charsetName, s.hasBom)
            val res = try {
                b.saveAsLocal(fileName, bytes, dirPath, overwrite = overwrite)
            } finally {
                bytes.fill(0)
            }
            savingAs = false
            res.onSuccess { local ->
                val modMillis = b.getSourceModifiedMillis(local)
                val updated = s.copy(
                    baseline = TextSessionStore.newBaseline(local.sessionKey),
                    key = local.sessionKey,
                    source = local,
                    accessMode = local.accessMode,
                    originalText = s.text,
                    originalCharsetName = s.charsetName,
                    originalLineEnding = s.lineEnding,
                    hasBom = s.hasBom,
                    format = detectTextFormat(local.displayName),
                    isEncryptedArchive = false,
                    sourceModifiedMillis = modMillis
                )
                TextSessionStore.remove(s.key)
                TextSessionStore.put(updated)
                viewModel.resolvedSource = local
                activeSessionKey = updated.key
                ownSession(updated)
                snackbar.showSnackbar(resources.getString(R.string.kt_saved))
            }.onFailure { err ->
                snackbar.showSnackbar(resources.getString(R.string.kt_save_failed, err.message.orEmpty()))
            }
        }
    }

    fun handleBack() {
        if (saving) return
        val s = currentSession
        when {
            viewModel.showSearchBar -> {
                viewModel.showSearchBar = false
                viewModel.showReplaceRow = false
            }
            viewModel.previewMode -> viewModel.previewMode = false
            s == null -> onExit()
            s.isDirty && !s.accessMode.isReadOnly -> showUnsavedDialog = true
            else -> {
                TextSessionStore.remove(s.key)
                activeSessionKey = null
                ownSession(null)
                onExit()
            }
        }
    }

    BackHandler(onBack = ::handleBack)

    val session = currentSession
    val searchMatches by produceState(
        initialValue = emptyList<IntRange>(),
        fieldValue.text,
        viewModel.searchQuery,
        viewModel.searchCaseSensitive,
        viewModel.showSearchBar
    ) {
        val q = viewModel.searchQuery
        val caseSensitive = viewModel.searchCaseSensitive
        value = if (!viewModel.showSearchBar || q.isEmpty()) {
            emptyList()
        } else {
            withContext(Dispatchers.Default) {
                val text = fieldValue.text
                val list = ArrayList<IntRange>()
                var idx = 0
                val step = q.length.coerceAtLeast(1)
                while (idx <= text.length - q.length && list.size < MAX_SEARCH_MATCHES) {
                    val found = text.indexOf(q, idx, ignoreCase = !caseSensitive)
                    if (found < 0) break
                    list.add(found until (found + q.length))
                    idx = found + step
                }
                list
            }
        }
    }
    val currentMatchIdx = remember(searchMatches, fieldValue.selection) {
        val sel = fieldValue.selection
        searchMatches.indexOfFirst { it.first == sel.min && (it.last + 1) == sel.max }
    }

    fun jumpToMatch(targetIdx: Int) {
        if (searchMatches.isEmpty()) return
        val wrapped = ((targetIdx % searchMatches.size) + searchMatches.size) % searchMatches.size
        val range = searchMatches[wrapped]
        fieldValue = fieldValue.copy(selection = TextRange(range.first, range.last + 1))
        scrollToOffset(range.first)
    }

    val bandColor by animateColorAsState(
        targetValue = if (appearance.barLifted) colors.surfaceContainer else colors.surface,
        animationSpec = if (appearance.microAnimations) tween(BAR_TINT_MILLIS) else snap(),
        label = "textBarBand"
    )

    Scaffold(
        containerColor = bandColor,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            KtDismissibleSnackbarHost(
                snackbar,
                Modifier.navigationBarsPadding().imePadding()
            )
        },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = ::handleBack) {
                        Icon(KtIcons.ArrowBack, contentDescription = null)
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = session?.source?.displayName ?: stringResource(R.string.karchiver_text_app_name),
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (session != null) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = session.format.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.primary
                                )
                                if (session.isEncryptedArchive) {
                                    Text(
                                        text = "· ${stringResource(R.string.kt_encrypted_archive)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.tertiary
                                    )
                                }
                                if (session.accessMode == TextAccessMode.SHIZUKU_WRITABLE) {
                                    Text(
                                        text = "· ${stringResource(R.string.kt_shizuku_mode)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.secondary
                                    )
                                }
                                if (session.isDirty) {
                                    Text(
                                        text = "· ${stringResource(R.string.kt_modified_badge)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.error
                                    )
                                }
                            }
                        }
                    }

                    if (session != null) {
                        if (!viewModel.previewMode && !session.accessMode.isReadOnly && !showSymbolBar) {
                            IconButton(
                                onClick = ::performUndo,
                                enabled = undoStack.isNotEmpty()
                            ) {
                                Icon(
                                    KtIcons.Undo,
                                    contentDescription = stringResource(R.string.kt_undo)
                                )
                            }
                            IconButton(
                                onClick = ::performRedo,
                                enabled = redoStack.isNotEmpty()
                            ) {
                                Icon(
                                    KtIcons.Redo,
                                    contentDescription = stringResource(R.string.kt_redo)
                                )
                            }
                        }
                        if (session.format.supportsPreview) {
                            IconButton(onClick = { viewModel.previewMode = !viewModel.previewMode }) {
                                Icon(
                                    imageVector = if (viewModel.previewMode) KtIcons.Edit else KtIcons.Visibility,
                                    contentDescription = stringResource(
                                        if (viewModel.previewMode) R.string.kt_edit else R.string.kt_preview
                                    )
                                )
                            }
                        }
                        if (!viewModel.previewMode) {
                            IconButton(
                                onClick = {
                                    viewModel.showSearchBar = !viewModel.showSearchBar
                                    if (!viewModel.showSearchBar) viewModel.showReplaceRow = false
                                }
                            ) {
                                Icon(KtIcons.Search, contentDescription = stringResource(R.string.kt_search))
                            }
                        }
                        if (!session.accessMode.isReadOnly) {
                            FilledTonalIconButton(
                                onClick = { performSave(closeAfter = false) },
                                enabled = !saving && (session.isDirty || session.source is TextDocumentSource.Scratch)
                            ) {
                                if (saving) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(KtIcons.Save, contentDescription = stringResource(R.string.kt_save))
                                }
                            }
                        }
                        IconButton(onClick = { showToolsSheet = true }) {
                            Icon(KtIcons.MoreVert, contentDescription = stringResource(R.string.kt_tools))
                        }
                    }
                }

                AnimatedVisibility(
                    visible = session != null && viewModel.showSearchBar && !viewModel.previewMode,
                    enter = expandVertically(tween(150)) + fadeIn(tween(120)),
                    exit = shrinkVertically(tween(140)) + fadeOut(tween(100))
                ) {
                    FindReplaceBar(
                        query = viewModel.searchQuery,
                        onQueryChange = { q ->
                            viewModel.searchQuery = q
                            if (q.isNotEmpty()) {
                                val idx = fieldValue.text.indexOf(q, 0, ignoreCase = !viewModel.searchCaseSensitive)
                                if (idx >= 0) {
                                    fieldValue = fieldValue.copy(selection = TextRange(idx, idx + q.length))
                                    scrollToOffset(idx)
                                }
                            }
                        },
                        replaceQuery = viewModel.replaceQuery,
                        onReplaceChange = { viewModel.replaceQuery = it },
                        caseSensitive = viewModel.searchCaseSensitive,
                        onToggleCase = { viewModel.searchCaseSensitive = !viewModel.searchCaseSensitive },
                        showReplace = viewModel.showReplaceRow && session?.accessMode?.isReadOnly != true,
                        onToggleReplace = { viewModel.showReplaceRow = !viewModel.showReplaceRow },
                        matchCount = searchMatches.size,
                        currentMatchIndex = currentMatchIdx,
                        onFindPrev = {
                            val prev = if (currentMatchIdx >= 0) currentMatchIdx - 1 else searchMatches.lastIndex
                            jumpToMatch(prev)
                        },
                        onFindNext = {
                            val next = if (currentMatchIdx >= 0) currentMatchIdx + 1 else 0
                            jumpToMatch(next)
                        },
                        onReplaceOne = {
                            val q = viewModel.searchQuery
                            val rep = viewModel.replaceQuery
                            if (q.isNotEmpty() && session != null && !session.accessMode.isReadOnly) {
                                val selStart = fieldValue.selection.min
                                val selEnd = fieldValue.selection.max
                                val selected = fieldValue.text.substring(selStart, selEnd)
                                if (selected.equals(q, ignoreCase = !viewModel.searchCaseSensitive)) {
                                    val nextText = fieldValue.text.replaceRange(selStart, selEnd, rep)
                                    val afterOffset = selStart + rep.length
                                    val nextMatch = nextText.indexOf(
                                        q,
                                        afterOffset,
                                        ignoreCase = !viewModel.searchCaseSensitive
                                    ).takeIf { it >= 0 } ?: nextText.indexOf(
                                        q,
                                        0,
                                        ignoreCase = !viewModel.searchCaseSensitive
                                    )
                                    val nextRange = if (nextMatch >= 0) {
                                        TextRange(nextMatch, nextMatch + q.length)
                                    } else {
                                        TextRange(afterOffset)
                                    }
                                    updateSessionText(TextFieldValue(nextText, nextRange))
                                    if (nextMatch >= 0) {
                                        scrollToOffset(nextMatch)
                                    }
                                } else if (searchMatches.isNotEmpty()) {
                                    jumpToMatch(0)
                                }
                            }
                        },
                        onReplaceAll = {
                            val q = viewModel.searchQuery
                            val rep = viewModel.replaceQuery
                            if (q.isNotEmpty() && session != null && !session.accessMode.isReadOnly) {
                                val nextText = fieldValue.text.replace(
                                    q,
                                    rep,
                                    ignoreCase = !viewModel.searchCaseSensitive
                                )
                                if (nextText != fieldValue.text) {
                                    updateSessionText(TextFieldValue(nextText, TextRange(0)))
                                }
                            }
                        },
                        onClose = {
                            viewModel.showSearchBar = false
                            viewModel.showReplaceRow = false
                        },
                        readOnly = session?.accessMode?.isReadOnly == true
                    )
                }
            }
        }
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
        ) {
            val maxContentWidth: Dp =
                if (maxWidth >= WideScreenThreshold) WideContentMaxWidth else Dp.Unspecified
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = maxContentWidth),
                    shape = RoundedCornerShape(topStart = TopCornerRadius, topEnd = TopCornerRadius),
                    color = colors.surface
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding()
                            .imePadding()
                    ) {
                        if (session != null && session.accessMode.isReadOnly) {
                            val badgeText = when (session.accessMode) {
                                TextAccessMode.ROOT_READ_ONLY -> stringResource(R.string.kt_read_only_root)
                                TextAccessMode.ARCHIVE_READ_ONLY -> stringResource(R.string.kt_read_only_archive)
                                else -> stringResource(R.string.kt_read_only_saf)
                            }
                            Surface(
                                color = colors.secondaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = KtIcons.Shield,
                                        contentDescription = null,
                                        tint = colors.onSecondaryContainer,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = badgeText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.onSecondaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = { showSaveAsDialog = true },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                    ) {
                                        Text(stringResource(R.string.kt_save_as))
                                    }
                                }
                            }
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            when {
                                loading -> {
                                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                                }
                                loadError != null && session == null -> {
                                    Column(
                                        modifier = Modifier
                                            .align(Alignment.Center)
                                            .padding(24.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.kt_load_failed, loadError.orEmpty()),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = colors.error
                                        )
                                        FilledTonalButton(onClick = onExit) {
                                            Text(stringResource(R.string.kt_cancel))
                                        }
                                    }
                                }
                                session == null -> {
                                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                                }
                                viewModel.previewMode -> {
                                    TextPreviewPane(
                                        text = fieldValue.text,
                                        format = session.format,
                                        modifier = Modifier.fillMaxSize(),
                                        onFormatJson = if (session.format == TextFormat.JSON && !session.accessMode.isReadOnly) {
                                            {
                                                JsonTools.format(fieldValue.text).onSuccess { formatted ->
                                                    updateSessionText(TextFieldValue(formatted, TextRange(0)))
                                                }
                                            }
                                        } else null,
                                        onMinifyJson = if (session.format == TextFormat.JSON && !session.accessMode.isReadOnly) {
                                            {
                                                JsonTools.minify(fieldValue.text).onSuccess { minified ->
                                                    updateSessionText(TextFieldValue(minified, TextRange(0)))
                                                }
                                            }
                                        } else null
                                    )
                                }
                                else -> {
                                    EditorCanvas(
                                        value = fieldValue,
                                        onValueChange = { updateSessionText(it) },
                                        format = session.format,
                                        readOnly = session.accessMode.isReadOnly,
                                        showLineNumbers = showLineNumbers,
                                        wordWrap = wordWrap,
                                        monospace = monospace,
                                        fontSizeSp = fontSizeSp,
                                        searchQuery = if (viewModel.showSearchBar) viewModel.searchQuery else "",
                                        searchCaseSensitive = viewModel.searchCaseSensitive,
                                        searchMatches = if (viewModel.showSearchBar) searchMatches else emptyList(),
                                        currentMatchIndex = if (viewModel.showSearchBar) currentMatchIdx else -1,
                                        vScroll = editorVScroll,
                                        hScroll = editorHScroll,
                                        textLayoutResult = textLayoutResult,
                                        onTextLayout = { textLayoutResult = it }
                                    )
                                }
                            }
                        }

                        if (session != null && !viewModel.previewMode && !session.accessMode.isReadOnly && showSymbolBar) {
                            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.35f))
                            Surface(
                                color = colors.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    IconButton(
                                        onClick = ::performUndo,
                                        enabled = undoStack.isNotEmpty()
                                    ) {
                                        Icon(
                                            KtIcons.Undo,
                                            contentDescription = stringResource(R.string.kt_undo),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = ::performRedo,
                                        enabled = redoStack.isNotEmpty()
                                    ) {
                                        Icon(
                                            KtIcons.Redo,
                                            contentDescription = stringResource(R.string.kt_redo),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    val symbols = remember(session.format) {
                                        when (session.format) {
                                            TextFormat.MARKDOWN -> listOf("#", "*", "`", "-", ">", "[", "]", "(", ")")
                                            TextFormat.LATEX -> listOf("\\", "{", "}", "$", "%", "_", "^", "[", "]")
                                            TextFormat.JSON -> listOf("{", "}", "[", "]", "\"", ":", ",")
                                            else -> listOf("  ", "{", "}", "(", ")", "[", "]", "\"", "=", ";")
                                        }
                                    }
                                    for (sym in symbols) {
                                        TextButton(
                                            onClick = {
                                                val start = fieldValue.selection.min
                                                val end = fieldValue.selection.max
                                                val next = fieldValue.text.replaceRange(start, end, sym)
                                                updateSessionText(
                                                    TextFieldValue(next, TextRange(start + sym.length))
                                                )
                                            },
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(34.dp)
                                        ) {
                                            Text(
                                                text = if (sym == "  ") "Tab" else sym,
                                                fontFamily = FontFamily.Monospace,
                                                style = MaterialTheme.typography.labelLarge
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val pendingPw = pendingPasswordAction
    if (pendingPw != null) {
        val (target, action) = pendingPw
        AlertDialog(
            onDismissRequest = {
                pendingPasswordAction = null
                passwordError = null
                passwordState.edit { replace(0, length, "") }
                if (session == null) onExit()
            },
            icon = { Icon(KtIcons.Lock, contentDescription = null) },
            title = { Text(stringResource(R.string.kt_password_title)) },
            text = {
                OutlinedSecureTextField(
                    state = passwordState,
                    label = { Text(stringResource(R.string.kt_password_hint)) },
                    isError = passwordError != null,
                    supportingText = passwordError?.let { err -> { Text(err) } },
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        val seq = passwordState.text
                        val chars = CharArray(seq.length) { i -> seq[i] }
                        passwordState.edit { replace(0, length, "") }
                        pendingPasswordAction = null
                        passwordError = null
                        when (action) {
                            PendingPasswordAction.OPEN -> openSource(target, chars, forceReload = true, fromPasswordPrompt = true)
                            PendingPasswordAction.SAVE -> {
                                TextSessionStore.setPassword(target.sessionKey, chars)
                                chars.fill('\u0000')
                                performSave(closeAfter = pendingCloseAfterSave, fromPasswordPrompt = true)
                            }
                        }
                    }
                ) {
                    Text(stringResource(R.string.kt_unlock))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        passwordState.edit { replace(0, length, "") }
                        pendingPasswordAction = null
                        passwordError = null
                        if (session == null) onExit()
                    }
                ) {
                    Text(stringResource(R.string.kt_cancel))
                }
            }
        )
    }

    if (showUnsavedDialog && session != null) {
        AlertDialog(
            onDismissRequest = { showUnsavedDialog = false },
            title = { Text(stringResource(R.string.kt_unsaved_title)) },
            text = { Text(stringResource(R.string.kt_unsaved_message)) },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        showUnsavedDialog = false
                        performSave(closeAfter = true)
                    }
                ) {
                    Text(stringResource(R.string.kt_save))
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            showUnsavedDialog = false
                            TextSessionStore.remove(session.key)
                            activeSessionKey = null
                            ownSession(null)
                            onExit()
                        }
                    ) {
                        Text(stringResource(R.string.kt_discard))
                    }
                    TextButton(
                        onClick = { showUnsavedDialog = false }
                    ) {
                        Text(stringResource(R.string.kt_cancel))
                    }
                }
            }
        )
    }

    if (showToolsSheet && session != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        val linesCount = remember(fieldValue.text) { fieldValue.text.count { it == '\n' } + 1 }
        val wordsCount = remember(fieldValue.text) {
            var count = 0
            var inWord = false
            for (ch in fieldValue.text) {
                if (ch.isWhitespace()) {
                    inWord = false
                } else if (!inWord) {
                    inWord = true
                    count++
                }
            }
            count
        }
        ModalBottomSheet(
            onDismissRequest = { showToolsSheet = false },
            sheetState = sheetState,
            containerColor = colors.surfaceContainerLow,
            modifier = Modifier
                .statusBarsPadding()
                .padding(top = 48.dp)
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text(stringResource(R.string.kt_tools), style = MaterialTheme.typography.titleLarge)
                }
                item {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = colors.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.kt_stats), style = MaterialTheme.typography.labelLarge, color = colors.primary)
                            Text(
                                text = stringResource(R.string.kt_stats_summary, linesCount, wordsCount, fieldValue.text.length),
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }

                if (session.format == TextFormat.JSON && !session.accessMode.isReadOnly) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(
                                onClick = {
                                    JsonTools.format(fieldValue.text).onSuccess {
                                        updateSessionText(TextFieldValue(it, TextRange(0)))
                                        showToolsSheet = false
                                    }.onFailure { e ->
                                        scope.launch { snackbar.showSnackbar(resources.getString(R.string.kt_json_invalid, e.message.orEmpty())) }
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.kt_json_format))
                            }
                            OutlinedButton(
                                onClick = {
                                    JsonTools.minify(fieldValue.text).onSuccess {
                                        updateSessionText(TextFieldValue(it, TextRange(0)))
                                        showToolsSheet = false
                                    }.onFailure { e ->
                                        scope.launch { snackbar.showSnackbar(resources.getString(R.string.kt_json_invalid, e.message.orEmpty())) }
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(stringResource(R.string.kt_json_minify))
                            }
                        }
                    }
                }

                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(TextFormat.entries) { fmt ->
                            FilterChip(
                                selected = session.format == fmt,
                                onClick = {
                                    val updated = session.copy(format = fmt)
                                    TextSessionStore.put(updated)
                                    ownSession(updated)
                                    if (!fmt.supportsPreview && viewModel.previewMode) {
                                        viewModel.previewMode = false
                                    }
                                },
                                label = { Text(fmt.label) }
                            )
                        }
                    }
                }

                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    sheetState.hide()
                                    showToolsSheet = false
                                    showGoToLineDialog = true
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.kt_go_to_line))
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    sheetState.hide()
                                    showToolsSheet = false
                                    showSaveAsDialog = true
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.kt_save_as))
                        }
                    }
                }

                item {
                    ToolSwitchRow(stringResource(R.string.kt_line_numbers), showLineNumbers) {
                        showLineNumbers = it
                        prefs.edit().putBoolean(PREF_LINE_NUMBERS, it).apply()
                    }
                }
                item {
                    ToolSwitchRow(stringResource(R.string.kt_word_wrap), wordWrap) {
                        wordWrap = it
                        prefs.edit().putBoolean(PREF_WORD_WRAP, it).apply()
                    }
                }
                item {
                    ToolSwitchRow(stringResource(R.string.kt_symbol_bar), showSymbolBar) {
                        showSymbolBar = it
                        prefs.edit().putBoolean(PREF_SYMBOL_BAR, it).apply()
                    }
                }
                item {
                    ToolSwitchRow(stringResource(R.string.kt_monospace), monospace) {
                        monospace = it
                        prefs.edit().putBoolean(PREF_MONOSPACE, it).apply()
                    }
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${stringResource(R.string.kt_font_size)}: ${fontSizeSp.roundToInt()}sp", style = MaterialTheme.typography.labelLarge)
                        Slider(
                            value = fontSizeSp,
                            onValueChange = {
                                fontSizeSp = it
                                prefs.edit().putFloat(PREF_FONT_SIZE, it).apply()
                            },
                            valueRange = 11f..22f,
                            steps = 10
                        )
                    }
                }

                item {
                    Text(stringResource(R.string.kt_encoding), style = MaterialTheme.typography.labelLarge)
                }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(listOf("UTF-8", "UTF-16LE", "Windows-1251", "ISO-8859-1")) { cs ->
                            FilterChip(
                                selected = session.charsetName.equals(cs, ignoreCase = true),
                                onClick = {
                                    if (!session.isDirty && session.source !is TextDocumentSource.Scratch && backend != null) {
                                        scope.launch {
                                            val pw = TextSessionStore.passwordCopy(session.key)
                                            val res = try {
                                                backend.loadDocument(session.source, pw)
                                            } finally {
                                                pw?.fill('\u0000')
                                            }
                                            res.onSuccess { doc ->
                                                val reDecoded = try {
                                                    val charset = runCatching { Charset.forName(cs) }.getOrElse { Charsets.UTF_8 }
                                                    val bomOffset = if (cs.equals(doc.charsetName, ignoreCase = true)) {
                                                        doc.bomLength.coerceIn(0, doc.bytes.size)
                                                    } else {
                                                        0
                                                    }
                                                    String(doc.bytes, bomOffset, doc.bytes.size - bomOffset, charset)
                                                        .replace("\r\n", "\n")
                                                } finally {
                                                    doc.bytes.fill(0)
                                                }
                                                val updated = session.copy(
                                                    text = reDecoded,
                                                    originalText = reDecoded,
                                                    charsetName = cs,
                                                    originalCharsetName = cs,
                                                    hasBom = doc.bomLength > 0 && cs.equals(doc.charsetName, ignoreCase = true),
                                                    cursorStart = 0,
                                                    cursorEnd = 0
                                                )
                                                undoStack.clear()
                                                redoStack.clear()
                                                TextSessionStore.put(updated)
                                                ownSession(updated)
                                                fieldValue = TextFieldValue(reDecoded)
                                            }.onFailure { err ->
                                                snackbar.showSnackbar(err.message ?: "Error")
                                            }
                                        }
                                    } else if (!session.accessMode.isReadOnly) {
                                        val updated = session.copy(charsetName = cs)
                                        TextSessionStore.put(updated)
                                        ownSession(updated)
                                    }
                                },
                                label = { Text(cs) }
                            )
                        }
                    }
                }

                item {
                    Text(stringResource(R.string.kt_line_endings), style = MaterialTheme.typography.labelLarge)
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LineEnding.entries.forEach { le ->
                            FilterChip(
                                selected = session.lineEnding == le,
                                enabled = !session.accessMode.isReadOnly,
                                onClick = {
                                    if (!session.accessMode.isReadOnly) {
                                        val updated = session.copy(lineEnding = le)
                                        TextSessionStore.put(updated)
                                        ownSession(updated)
                                    }
                                },
                                label = { Text(le.label) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showGoToLineDialog) {
        val totalLines = remember(fieldValue.text) { fieldValue.text.count { it == '\n' } + 1 }
        var lineInput by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showGoToLineDialog = false },
            title = { Text(stringResource(R.string.kt_go_to_line)) },
            text = {
                OutlinedTextField(
                    value = lineInput,
                    onValueChange = { lineInput = it.filter { ch -> ch.isDigit() } },
                    label = { Text(stringResource(R.string.kt_line_number_hint, totalLines)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
            },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        val target = (lineInput.toIntOrNull() ?: 1).coerceIn(1, totalLines)
                        var offset = 0
                        var curLine = 1
                        val text = fieldValue.text
                        while (curLine < target && offset < text.length) {
                            if (text[offset] == '\n') curLine++
                            offset++
                        }
                        fieldValue = fieldValue.copy(selection = TextRange(offset))
                        scrollToOffset(offset)
                        showGoToLineDialog = false
                    }
                ) {
                    Text(stringResource(R.string.kt_go))
                }
            },
            dismissButton = {
                TextButton(onClick = { showGoToLineDialog = false }) {
                    Text(stringResource(R.string.kt_cancel))
                }
            }
        )
    }

    if (showSaveAsDialog && backend != null && session != null) {
        val startDir = remember { Environment.getExternalStorageDirectory().absolutePath }
        KArchiverFolderPickerDialog(
            startPath = startDir,
            title = stringResource(R.string.kt_select_folder),
            confirmLabel = stringResource(R.string.kt_save),
            cancelLabel = stringResource(R.string.kt_cancel),
            emptyLabel = stringResource(R.string.kt_empty_dir),
            upContentDescription = null,
            initialFileName = session.source.displayName,
            fileNameLabel = stringResource(R.string.kt_file_name),
            listSubfolders = { path ->
                backend.listDirectory(path).getOrNull()?.second
                    ?.filter { it.isDirectory }
                    ?.map { FolderPickerItem(it.path, it.name) }
                    ?: emptyList()
            },
            onDismiss = { showSaveAsDialog = false },
            onPick = { dirPath, fileName ->
                showSaveAsDialog = false
                scope.launch {
                    val exists = backend.checkLocalFileExists(dirPath, fileName)
                    if (exists) {
                        pendingOverwrite = dirPath to fileName
                    } else {
                        performSaveAs(dirPath, fileName, overwrite = false)
                    }
                }
            }
        )
    }

    val overwriteTarget = pendingOverwrite
    if (overwriteTarget != null) {
        val (dirPath, fileName) = overwriteTarget
        AlertDialog(
            onDismissRequest = { pendingOverwrite = null },
            title = { Text(stringResource(R.string.kt_overwrite_title)) },
            text = { Text(stringResource(R.string.kt_overwrite_message, fileName)) },
            confirmButton = {
                FilledTonalButton(
                    onClick = {
                        pendingOverwrite = null
                        performSaveAs(dirPath, fileName, overwrite = true)
                    }
                ) {
                    Text(stringResource(R.string.kt_overwrite))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingOverwrite = null }) {
                    Text(stringResource(R.string.kt_cancel))
                }
            }
        )
    }
}

@Composable
private fun EditorCanvas(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    format: TextFormat,
    readOnly: Boolean,
    showLineNumbers: Boolean,
    wordWrap: Boolean,
    monospace: Boolean,
    fontSizeSp: Float,
    searchQuery: String,
    searchCaseSensitive: Boolean,
    searchMatches: List<IntRange>,
    currentMatchIndex: Int,
    vScroll: ScrollState,
    hScroll: ScrollState,
    textLayoutResult: TextLayoutResult?,
    onTextLayout: (TextLayoutResult) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val visual = remember(format, colors, searchQuery, searchCaseSensitive) {
        SyntaxHighlightVisualTransformation(format, colors, searchQuery, searchCaseSensitive)
    }
    val textStyle = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
        fontSize = fontSizeSp.sp,
        lineHeight = (fontSizeSp * 1.45f).sp,
        color = colors.onSurface
    )

    var pressedScroll by remember { mutableIntStateOf(-1) }
    var restoreTarget by remember { mutableIntStateOf(-1) }
    LaunchedEffect(restoreTarget) {
        val target = restoreTarget
        if (target >= 0) {
            repeat(12) {
                withFrameNanos { }
                if (vScroll.value != target) vScroll.scrollTo(target.coerceAtMost(vScroll.maxValue))
            }
            restoreTarget = -1
        }
    }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val minFieldHeight = (maxHeight - 24.dp).coerceAtLeast(120.dp)
        Row(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Press) pressedScroll = vScroll.value
                        }
                    }
                }
                .verticalScroll(vScroll)
                .padding(vertical = 12.dp)
        ) {
            if (showLineNumbers) {
                val gutterText = remember(value.text, textLayoutResult, wordWrap) {
                    buildGutterText(value.text, if (wordWrap) textLayoutResult else null)
                }
                Text(
                    text = gutterText,
                    style = textStyle.copy(
                        fontFamily = FontFamily.Monospace,
                        color = colors.onSurfaceVariant.copy(alpha = 0.55f)
                    ),
                    modifier = Modifier
                        .widthIn(min = 38.dp)
                        .padding(start = 10.dp, end = 8.dp)
                )
            }
            val fieldModifier = Modifier
                .weight(1f)
                .heightIn(min = minFieldHeight)
                .padding(start = 10.dp, end = 14.dp)
                .let { if (wordWrap) it else it.horizontalScroll(hScroll) }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                readOnly = readOnly,
                textStyle = textStyle,
                cursorBrush = SolidColor(colors.primary),
                visualTransformation = visual,
                onTextLayout = onTextLayout,
                modifier = fieldModifier.onFocusChanged { state ->
                    if (state.isFocused && pressedScroll >= 0) restoreTarget = pressedScroll
                }
            )
        }
        KtSmartEditorScrollbar(
            scrollState = vScroll,
            text = value.text,
            textLayoutResult = textLayoutResult,
            searchMatches = searchMatches,
            currentMatchIndex = currentMatchIndex,
            modifier = Modifier.fillMaxSize()
        )
    }
}

private fun buildGutterText(text: String, layout: TextLayoutResult?): String {
    if (layout == null || layout.layoutInput.text.text != text) {
        val lineCount = text.count { it == '\n' } + 1
        return (1..lineCount).joinToString("\n")
    }
    val sb = StringBuilder()
    var lineNum = 1
    var pos = 0
    val len = text.length
    val totalVisualLines = layout.lineCount
    while (true) {
        val nextNl = text.indexOf('\n', pos)
        val lineEnd = if (nextNl >= 0) nextNl else len
        val startVisual = layout.getLineForOffset(pos.coerceIn(0, len))
        val endVisual = if (nextNl >= 0 && lineEnd + 1 <= len) {
            (layout.getLineForOffset(lineEnd + 1) - 1).coerceAtLeast(startVisual)
        } else {
            (totalVisualLines - 1).coerceAtLeast(startVisual)
        }
        if (lineNum > 1) sb.append('\n')
        sb.append(lineNum)
        val extraVisual = (endVisual - startVisual).coerceAtLeast(0)
        repeat(extraVisual) { sb.append('\n') }
        if (nextNl < 0) break
        lineNum++
        pos = nextNl + 1
    }
    return sb.toString()
}

@Composable
private fun FindReplaceBar(
    query: String,
    onQueryChange: (String) -> Unit,
    replaceQuery: String,
    onReplaceChange: (String) -> Unit,
    caseSensitive: Boolean,
    onToggleCase: () -> Unit,
    showReplace: Boolean,
    onToggleReplace: () -> Unit,
    matchCount: Int,
    currentMatchIndex: Int,
    onFindPrev: () -> Unit,
    onFindNext: () -> Unit,
    onReplaceOne: () -> Unit,
    onReplaceAll: () -> Unit,
    onClose: () -> Unit,
    readOnly: Boolean
) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.surfaceContainerHigh,
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                        cursorBrush = SolidColor(colors.primary),
                        modifier = Modifier.weight(1f),
                        decorationBox = { inner ->
                            if (query.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.kt_find_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.onSurfaceVariant
                                )
                            }
                            inner()
                        }
                    )
                    if (query.isNotEmpty()) {
                        val displayIdx = if (matchCount == 0) 0 else if (currentMatchIndex >= 0) currentMatchIndex + 1 else 0
                        Text(
                            text = "$displayIdx/$matchCount",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (matchCount == 0) colors.error else colors.onSurfaceVariant,
                            modifier = Modifier.padding(start = 6.dp)
                        )
                    }
                }
            }
            IconButton(
                onClick = onToggleCase,
                modifier = Modifier.size(36.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (caseSensitive) colors.secondaryContainer else colors.surface.copy(alpha = 0f)
                ) {
                    Text(
                        text = "Aa",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (caseSensitive) colors.onSecondaryContainer else colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
                    )
                }
            }
            IconButton(
                onClick = onFindPrev,
                enabled = matchCount > 0,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(KtIcons.KeyboardArrowUp, contentDescription = null, modifier = Modifier.size(20.dp))
            }
            IconButton(
                onClick = onFindNext,
                enabled = matchCount > 0,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(KtIcons.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(20.dp))
            }
            if (!readOnly) {
                IconButton(
                    onClick = onToggleReplace,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        KtIcons.FindReplace,
                        contentDescription = null,
                        tint = if (showReplace) colors.primary else colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            IconButton(
                onClick = onClose,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(KtIcons.Close, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
        AnimatedVisibility(
            visible = showReplace && !readOnly,
            enter = expandVertically(tween(150)) + fadeIn(tween(120)),
            exit = shrinkVertically(tween(140)) + fadeOut(tween(100))
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.surfaceContainerHigh,
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        BasicTextField(
                            value = replaceQuery,
                            onValueChange = onReplaceChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
                            cursorBrush = SolidColor(colors.primary),
                            modifier = Modifier.fillMaxWidth(),
                            decorationBox = { inner ->
                                if (replaceQuery.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.kt_replace_hint),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = colors.onSurfaceVariant
                                    )
                                }
                                inner()
                            }
                        )
                    }
                }
                TextButton(
                    onClick = onReplaceOne,
                    enabled = matchCount > 0,
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Text(stringResource(R.string.kt_replace))
                }
                TextButton(
                    onClick = onReplaceAll,
                    enabled = matchCount > 0,
                    contentPadding = PaddingValues(horizontal = 10.dp)
                ) {
                    Text(stringResource(R.string.kt_replace_all))
                }
            }
        }
    }
}

@Composable
private fun ToolSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
