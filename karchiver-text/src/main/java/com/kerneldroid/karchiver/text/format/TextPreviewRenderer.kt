package com.kerneldroid.karchiver.text.format

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.kerneldroid.karchiver.text.R
import com.kerneldroid.karchiver.text.api.DocumentTooLarge
import com.kerneldroid.karchiver.text.api.TextFormat
import com.kerneldroid.karchiver.text.ui.KtSmartLazyScrollbar
import com.kerneldroid.karchiver.text.ui.buildLineStarts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal sealed interface PreviewBlock {
    data class Heading(val level: Int, val text: String) : PreviewBlock
    data class CodeBlock(val lang: String, val code: String) : PreviewBlock
    data object Divider : PreviewBlock
    data class Quote(val text: String) : PreviewBlock
    data class Bullet(val text: String) : PreviewBlock
    data class Paragraph(val text: String) : PreviewBlock
    data class LatexHeading(val level: Int, val text: String) : PreviewBlock
    data class MathBlock(val expr: String) : PreviewBlock
}

internal data class IndexedPreviewBlock(
    val startLine: Int,
    val endLine: Int,
    val block: PreviewBlock
)

/**
 * Only short JSON previews precompute highlighting. For larger documents use
 * compact line offsets; creating an AnnotatedString per newline can exhaust
 * the heap for a valid-size, malformed document with millions of empty lines.
 */
internal class JsonPreviewLines(private val raw: String, colors: ColorScheme) {
    private val starts = buildLineStarts(raw)
    private val styled = if (raw.length <= SyntaxHighlightVisualTransformation.HIGHLIGHT_CHAR_LIMIT) {
        List(starts.size) { index -> highlightText(lineAt(index), TextFormat.JSON, colors) }
    } else null

    val size: Int get() = starts.size

    private fun lineAt(index: Int): String {
        val start = starts[index]
        val end = if (index == starts.lastIndex) raw.length else starts[index + 1] - 1
        return raw.substring(start, end)
    }

    operator fun get(index: Int): AnnotatedString = styled?.get(index) ?: AnnotatedString(lineAt(index))
}

private class JsonPreview(val formatted: Result<String>, val lines: JsonPreviewLines)

internal class ParsedPreviewCache {
    private data class Entry(val source: String, val blocks: List<IndexedPreviewBlock>)

    @Volatile
    private var markdown: Entry? = null

    @Volatile
    private var latex: Entry? = null

    fun peekMarkdown(raw: String): List<IndexedPreviewBlock>? =
        markdown?.takeIf { it.source == raw }?.blocks

    fun peekLatex(raw: String): List<IndexedPreviewBlock>? =
        latex?.takeIf { it.source == raw }?.blocks

    fun getOrParseMarkdown(raw: String): List<IndexedPreviewBlock> {
        peekMarkdown(raw)?.let { return it }
        return parseMarkdownBlocksIndexed(raw).also { markdown = Entry(raw, it) }
    }

    fun getOrParseLatex(raw: String): List<IndexedPreviewBlock> {
        peekLatex(raw)?.let { return it }
        return parseLatexBlocksIndexed(raw).also { latex = Entry(raw, it) }
    }
}

internal fun findPreviewBlockIndexForLine(blocks: List<IndexedPreviewBlock>, sourceLine: Int): Int {
    if (blocks.isEmpty()) return 0
    val target = sourceLine.coerceAtLeast(0)
    var low = 0
    var high = blocks.lastIndex
    var answer = blocks.lastIndex
    while (low <= high) {
        val mid = (low + high) ushr 1
        if (blocks[mid].endLine >= target) {
            answer = mid
            high = mid - 1
        } else {
            low = mid + 1
        }
    }
    return answer
}

internal fun findSourceLineForPreviewBlock(blocks: List<IndexedPreviewBlock>, blockIndex: Int): Int {
    if (blocks.isEmpty()) return 0
    return blocks[blockIndex.coerceIn(0, blocks.lastIndex)].startLine
}

internal fun logicalLineAtOffset(text: String, offset: Int): Int {
    val safeEnd = offset.coerceIn(0, text.length)
    var lines = 0
    for (i in 0 until safeEnd) {
        if (text[i] == '\n') lines++
    }
    return lines
}

internal fun charOffsetForLogicalLine(text: String, targetLine: Int): Int {
    if (targetLine <= 0 || text.isEmpty()) return 0
    var line = 0
    var i = 0
    while (i < text.length && line < targetLine) {
        if (text[i] == '\n') line++
        i++
    }
    return i
}

@Composable
internal fun TextPreviewPane(
    text: String,
    format: TextFormat,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    previewCache: ParsedPreviewCache = remember { ParsedPreviewCache() },
    initialSourceLine: Int? = null,
    initialBlockRestore: Pair<Int, Int>? = null,
    onInitialScrollApplied: () -> Unit = {},
    onSyntaxNotice: ((message: String, isValid: Boolean?) -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val openUrlSafely: (String) -> Unit = remember(uriHandler) {
        { url ->
            try {
                uriHandler.openUri(url)
            } catch (_: IllegalArgumentException) {
                // No installed activity can handle this link.
            } catch (_: SecurityException) {
                // The selected handler is inaccessible to this app.
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        when (format) {
            TextFormat.MARKDOWN -> {
                val cachedNow = previewCache.peekMarkdown(text)
                val blocksState by produceState<List<IndexedPreviewBlock>?>(
                    initialValue = cachedNow,
                    key1 = text,
                    key2 = previewCache
                ) {
                    val fresh = previewCache.peekMarkdown(text)
                    if (fresh != null) {
                        value = fresh
                    } else {
                        value = null
                        value = withContext(Dispatchers.Default) {
                            previewCache.getOrParseMarkdown(text)
                        }
                    }
                }
                val blocks = blocksState
                LaunchedEffect(blocks, initialSourceLine, initialBlockRestore) {
                    if (blocks == null) return@LaunchedEffect
                    val restore = initialBlockRestore
                    val srcLine = initialSourceLine
                    if (restore != null) {
                        val safeIdx = restore.first.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
                        listState.scrollToItem(safeIdx, restore.second.coerceAtLeast(0))
                        onInitialScrollApplied()
                    } else if (srcLine != null) {
                        val idx = findPreviewBlockIndexForLine(blocks, srcLine)
                        listState.scrollToItem(idx)
                        onInitialScrollApplied()
                    }
                }
                if (blocks == null) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                itemsIndexed(blocks, key = { idx, b -> "${idx}_${b.block.javaClass.simpleName}" }) { _, indexed ->
                    val block = indexed.block
                    when (block) {
                        is PreviewBlock.CodeBlock -> {
                            var copied by remember(block.code) { mutableStateOf(false) }
                            LaunchedEffect(copied) {
                                if (copied) {
                                    delay(1500)
                                    copied = false
                                }
                            }
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = colors.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = block.lang.ifEmpty { "code" },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.onSurfaceVariant
                                        )
                                        TextButton(
                                            onClick = {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                cm?.setPrimaryClip(ClipData.newPlainText("code", block.code))
                                                copied = true
                                            }
                                        ) {
                                            Text(
                                                text = stringResource(if (copied) R.string.kt_copied else R.string.kt_copy),
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                    SelectionContainer {
                                        Text(
                                            text = block.code,
                                            fontFamily = FontFamily.Monospace,
                                            style = MaterialTheme.typography.bodyMedium,
                                            modifier = Modifier.horizontalScroll(rememberScrollState())
                                        )
                                    }
                                }
                            }
                        }
                        PreviewBlock.Divider -> HorizontalDivider(color = colors.outlineVariant)
                        is PreviewBlock.Heading -> {
                            val rendered = remember(block.text, colors, openUrlSafely) {
                                parseMarkdownInline(block.text, colors, openUrlSafely)
                            }
                            val style = when (block.level) {
                                1 -> MaterialTheme.typography.displayLarge
                                2 -> MaterialTheme.typography.headlineSmall
                                3 -> MaterialTheme.typography.titleLarge
                                4 -> MaterialTheme.typography.titleMedium
                                else -> MaterialTheme.typography.titleSmall
                            }
                            SelectionContainer {
                                Text(text = rendered, style = style, color = colors.onSurface)
                            }
                        }
                        is PreviewBlock.Quote -> {
                            val rendered = remember(block.text, colors, openUrlSafely) {
                                parseMarkdownInline(block.text, colors, openUrlSafely)
                            }
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = colors.surfaceContainerLow,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                SelectionContainer {
                                    Text(
                                        text = rendered,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontStyle = FontStyle.Italic),
                                        color = colors.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                        is PreviewBlock.Bullet -> {
                            val rendered = remember(block.text, colors, openUrlSafely) {
                                parseMarkdownInline(block.text, colors, openUrlSafely)
                            }
                            SelectionContainer {
                                Row(
                                    modifier = Modifier.padding(start = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text("•", color = colors.primary, style = MaterialTheme.typography.bodyLarge)
                                    Text(text = rendered, style = MaterialTheme.typography.bodyLarge)
                                }
                            }
                        }
                        is PreviewBlock.Paragraph -> {
                            val rendered = remember(block.text, colors, openUrlSafely) {
                                parseMarkdownInline(block.text, colors, openUrlSafely)
                            }
                            SelectionContainer {
                                Text(text = rendered, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                        else -> Unit
                    }
                }
            }
            }
        }
        TextFormat.LATEX -> {
            val cachedNow = previewCache.peekLatex(text)
            val blocksState by produceState<List<IndexedPreviewBlock>?>(
                initialValue = cachedNow,
                key1 = text,
                key2 = previewCache
            ) {
                val fresh = previewCache.peekLatex(text)
                if (fresh != null) {
                    value = fresh
                } else {
                    value = null
                    value = withContext(Dispatchers.Default) {
                        previewCache.getOrParseLatex(text)
                    }
                }
            }
            val blocks = blocksState
            LaunchedEffect(blocks, initialSourceLine, initialBlockRestore) {
                if (blocks == null) return@LaunchedEffect
                val restore = initialBlockRestore
                val srcLine = initialSourceLine
                if (restore != null) {
                    val safeIdx = restore.first.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))
                    listState.scrollToItem(safeIdx, restore.second.coerceAtLeast(0))
                    onInitialScrollApplied()
                } else if (srcLine != null) {
                    val idx = findPreviewBlockIndexForLine(blocks, srcLine)
                    listState.scrollToItem(idx)
                    onInitialScrollApplied()
                }
            }
            if (blocks == null) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(blocks, key = { idx, b -> "${idx}_${b.block.javaClass.simpleName}" }) { _, indexed ->
                    val block = indexed.block
                    when (block) {
                        is PreviewBlock.MathBlock -> SelectionContainer { MathBlockCard(block.expr) }
                        is PreviewBlock.LatexHeading -> {
                            val (style, color) = when (block.level) {
                                1 -> MaterialTheme.typography.headlineSmall to colors.primary
                                2 -> MaterialTheme.typography.titleLarge to colors.onSurface
                                else -> MaterialTheme.typography.titleMedium to colors.onSurface
                            }
                            SelectionContainer {
                                Text(block.text, style = style, color = color)
                            }
                        }
                        is PreviewBlock.Bullet -> {
                            SelectionContainer {
                                Row(
                                    modifier = Modifier.padding(start = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text("•", color = colors.primary, style = MaterialTheme.typography.bodyLarge)
                                    Text(block.text, style = MaterialTheme.typography.bodyLarge)
                                }
                            }
                        }
                        is PreviewBlock.Paragraph -> {
                            SelectionContainer {
                                Text(block.text, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                        else -> Unit
                    }
                }
            }
            }
        }
        TextFormat.JSON -> {
            val resources = LocalResources.current
            val jsonPreview by produceState<JsonPreview?>(
                initialValue = null,
                key1 = text,
                key2 = colors
            ) {
                value = withContext(Dispatchers.Default) {
                    val formatted = JsonTools.format(text)
                    val pretty = formatted.getOrNull() ?: text
                    JsonPreview(formatted, JsonPreviewLines(pretty, colors))
                }
            }
            val current = jsonPreview
            LaunchedEffect(text, current?.formatted, resources.configuration) {
                val res = current?.formatted ?: return@LaunchedEffect
                val err = res.exceptionOrNull()
                when {
                    err is DocumentTooLarge -> onSyntaxNotice?.invoke(
                        resources.getString(R.string.kt_preview_limit),
                        null
                    )
                    err != null -> onSyntaxNotice?.invoke(
                        resources.getString(R.string.kt_json_invalid, err.message ?: "Invalid JSON"),
                        false
                    )
                    else -> onSyntaxNotice?.invoke(
                        resources.getString(R.string.kt_json_valid),
                        true
                    )
                }
            }
            LaunchedEffect(current, initialBlockRestore, initialSourceLine) {
                val lineCount = current?.lines?.size ?: return@LaunchedEffect
                val restore = initialBlockRestore
                val srcLine = initialSourceLine
                if (restore != null) {
                    val safeIdx = restore.first.coerceIn(0, (lineCount - 1).coerceAtLeast(0))
                    listState.scrollToItem(safeIdx, restore.second.coerceAtLeast(0))
                    onInitialScrollApplied()
                } else if (srcLine != null) {
                    val safeIdx = srcLine.coerceIn(0, (lineCount - 1).coerceAtLeast(0))
                    listState.scrollToItem(safeIdx)
                    onInitialScrollApplied()
                }
            }
            if (current == null) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else {
                val highlightedLines = current.lines
                val jsonHScroll = rememberScrollState()
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(highlightedLines.size, key = { it }) { index ->
                        val line = remember(highlightedLines, index) { highlightedLines[index] }
                        SelectionContainer {
                            Text(
                                text = line,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodyMedium,
                                softWrap = false,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(jsonHScroll)
                            )
                        }
                    }
                }
            }
        }
        else -> {
            val paragraphs = remember(text) { text.split('\n') }
            LaunchedEffect(paragraphs, initialSourceLine, initialBlockRestore) {
                val restore = initialBlockRestore
                val srcLine = initialSourceLine
                if (restore != null) {
                    val safeIdx = restore.first.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
                    listState.scrollToItem(safeIdx, restore.second.coerceAtLeast(0))
                    onInitialScrollApplied()
                } else if (srcLine != null) {
                    val safeIdx = srcLine.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
                    listState.scrollToItem(safeIdx)
                    onInitialScrollApplied()
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                itemsIndexed(paragraphs, key = { idx, _ -> idx }) { _, line ->
                    SelectionContainer {
                        Text(text = line, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        }
        KtSmartLazyScrollbar(
            listState = listState,
            modifier = Modifier.fillMaxSize()
        )
    }
}

internal fun parseMarkdownBlocksIndexed(raw: String): List<IndexedPreviewBlock> {
    val lines = raw.lines()
    val out = ArrayList<IndexedPreviewBlock>(lines.size)
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()
        when {
            trimmed.startsWith("```") -> {
                val startLine = i
                val lang = trimmed.removePrefix("```").trim()
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines += lines[i]
                    i++
                }
                val endLine = if (i < lines.size) i else (lines.size - 1).coerceAtLeast(startLine)
                out += IndexedPreviewBlock(startLine, endLine, PreviewBlock.CodeBlock(lang, codeLines.joinToString("\n")))
            }
            trimmed == "---" || trimmed == "***" || trimmed == "___" ->
                out += IndexedPreviewBlock(i, i, PreviewBlock.Divider)
            trimmed.startsWith("#") -> {
                val level = trimmed.takeWhile { it == '#' }.length.coerceIn(1, 6)
                out += IndexedPreviewBlock(i, i, PreviewBlock.Heading(level, trimmed.drop(level).trim()))
            }
            trimmed.startsWith(">") ->
                out += IndexedPreviewBlock(i, i, PreviewBlock.Quote(trimmed.removePrefix(">").trim()))
            trimmed.startsWith("- ") || trimmed.startsWith("* ") ->
                out += IndexedPreviewBlock(i, i, PreviewBlock.Bullet(trimmed.drop(2)))
            trimmed.isNotEmpty() ->
                out += IndexedPreviewBlock(i, i, PreviewBlock.Paragraph(line))
        }
        i++
    }
    return out
}

internal fun parseLatexBlocksIndexed(raw: String): List<IndexedPreviewBlock> {
    val out = ArrayList<IndexedPreviewBlock>()
    val lines = raw.lines()
    var inMathBlock = false
    var mathStartLine = 0
    val mathBuf = StringBuilder()

    for (i in lines.indices) {
        val line = lines[i]
        if (line.trimStart().startsWith("%")) continue
        val trimmed = line.trim()
        if (trimmed == "$$" || trimmed.startsWith("\\[") || trimmed.startsWith("\\begin{equation") || trimmed.startsWith("\\begin{align")) {
            if (!inMathBlock) {
                inMathBlock = true
                mathStartLine = i
                mathBuf.clear()
                continue
            } else {
                inMathBlock = false
                out += IndexedPreviewBlock(mathStartLine, i, PreviewBlock.MathBlock(renderLatexMath(mathBuf.toString())))
                continue
            }
        }
        if (trimmed == "\\]" || trimmed.startsWith("\\end{equation") || trimmed.startsWith("\\end{align")) {
            inMathBlock = false
            out += IndexedPreviewBlock(mathStartLine, i, PreviewBlock.MathBlock(renderLatexMath(mathBuf.toString())))
            continue
        }
        if (inMathBlock) {
            if (mathBuf.isNotEmpty()) mathBuf.append('\n')
            mathBuf.append(trimmed)
            continue
        }
        if (trimmed.startsWith("$$") && trimmed.endsWith("$$") && trimmed.length > 4) {
            out += IndexedPreviewBlock(i, i, PreviewBlock.MathBlock(renderLatexMath(trimmed.removeSurrounding("$$"))))
            continue
        }
        when {
            trimmed.startsWith("\\section{") || trimmed.startsWith("\\section*{") ->
                out += IndexedPreviewBlock(i, i, PreviewBlock.LatexHeading(1, extractBraceArg(trimmed)))
            trimmed.startsWith("\\subsection{") || trimmed.startsWith("\\subsection*{") ->
                out += IndexedPreviewBlock(i, i, PreviewBlock.LatexHeading(2, extractBraceArg(trimmed)))
            trimmed.startsWith("\\subsubsection{") ->
                out += IndexedPreviewBlock(i, i, PreviewBlock.LatexHeading(3, extractBraceArg(trimmed)))
            trimmed.startsWith("\\item") ->
                out += IndexedPreviewBlock(i, i, PreviewBlock.Bullet(renderLatexInline(trimmed.removePrefix("\\item").trim())))
            trimmed.startsWith("\\begin{") || trimmed.startsWith("\\end{") ||
                trimmed.startsWith("\\documentclass") || trimmed.startsWith("\\usepackage") -> Unit
            trimmed.isNotEmpty() ->
                out += IndexedPreviewBlock(i, i, PreviewBlock.Paragraph(renderLatexInline(trimmed)))
        }
    }
    if (inMathBlock && mathBuf.isNotEmpty()) {
        val endLine = (lines.size - 1).coerceAtLeast(mathStartLine)
        out += IndexedPreviewBlock(mathStartLine, endLine, PreviewBlock.MathBlock(renderLatexMath(mathBuf.toString())))
    }
    return out
}

// Inline spans and repeated delimiter searches run during composition.
// Long lines remain selectable as plain text rather than doing expensive rich rendering.
private const val MAX_MARKDOWN_INLINE_CHARS = SyntaxHighlightVisualTransformation.HIGHLIGHT_CHAR_LIMIT

internal fun parseMarkdownInline(
    input: String,
    colors: ColorScheme,
    onOpenUrl: (String) -> Unit
): AnnotatedString = if (input.length > MAX_MARKDOWN_INLINE_CHARS) {
    AnnotatedString(input)
} else {
    parseMarkdownInlineRich(input, colors, onOpenUrl)
}

private fun parseMarkdownInlineRich(
    input: String,
    colors: ColorScheme,
    onOpenUrl: (String) -> Unit
): AnnotatedString = buildAnnotatedString {
    var i = 0
    var nextBracket = -2
    var nextParen = -2
    var richSpans = 0
    while (i < input.length) {
        if (richSpans >= SyntaxHighlightVisualTransformation.MAX_HIGHLIGHT_SPANS) {
            append(input.substring(i))
            break
        }
        when {
            input.startsWith("**", i) -> {
                val end = input.indexOf("**", i + 2)
                if (end > i + 2) {
                    richSpans++
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(input.substring(i + 2, end))
                    pop()
                    i = end + 2
                } else {
                    append(input[i]); i++
                }
            }
            input.startsWith("__", i) -> {
                val end = input.indexOf("__", i + 2)
                if (end > i + 2) {
                    richSpans++
                    pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    append(input.substring(i + 2, end))
                    pop()
                    i = end + 2
                } else {
                    append(input[i]); i++
                }
            }
            input.startsWith("~~", i) -> {
                val end = input.indexOf("~~", i + 2)
                if (end > i + 2) {
                    richSpans++
                    pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                    append(input.substring(i + 2, end))
                    pop()
                    i = end + 2
                } else {
                    append(input[i]); i++
                }
            }
            input[i] == '[' -> {
                if (nextBracket == -2 || nextBracket in 0..i) {
                    nextBracket = input.indexOf(']', i + 1)
                }
                val closeBracket = nextBracket
                if (closeBracket > i + 1 && closeBracket + 1 < input.length && input[closeBracket + 1] == '(') {
                    if (nextParen == -2 || nextParen in 0..(closeBracket + 1)) {
                        nextParen = input.indexOf(')', closeBracket + 2)
                    }
                    val closeParen = nextParen
                    if (closeParen > closeBracket + 2) {
                        val label = input.substring(i + 1, closeBracket)
                        val url = input.substring(closeBracket + 2, closeParen).trim()
                        val isWebUrl = url.startsWith("https://", ignoreCase = true) ||
                            url.startsWith("http://", ignoreCase = true)
                        if (isWebUrl) {
                            richSpans++
                            pushLink(
                                LinkAnnotation.Url(
                                    url = url,
                                    styles = TextLinkStyles(
                                        style = SpanStyle(
                                            color = colors.primary,
                                            textDecoration = TextDecoration.Underline
                                        )
                                    ),
                                    linkInteractionListener = { onOpenUrl(url) }
                                )
                            )
                            append(label)
                            pop()
                        } else {
                            richSpans++
                            pushStyle(SpanStyle(color = colors.primary, textDecoration = TextDecoration.Underline))
                            append(label)
                            pop()
                        }
                        i = closeParen + 1
                        continue
                    }
                }
                append(input[i]); i++
            }
            input[i] == '`' -> {
                val end = input.indexOf('`', i + 1)
                if (end > i + 1) {
                    richSpans++
                    pushStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            background = colors.surfaceContainerHighest,
                            color = colors.secondary
                        )
                    )
                    append(input.substring(i + 1, end))
                    pop()
                    i = end + 1
                } else {
                    append(input[i]); i++
                }
            }
            input[i] == '*' -> {
                val end = input.indexOf('*', i + 1)
                if (end > i + 1) {
                    richSpans++
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(input.substring(i + 1, end))
                    pop()
                    i = end + 1
                } else {
                    append(input[i]); i++
                }
            }
            else -> {
                append(input[i]); i++
            }
        }
    }
}

@Composable
private fun MathBlockCard(rendered: String) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = rendered,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.tertiary,
            modifier = Modifier
                .padding(horizontal = 14.dp, vertical = 12.dp)
                .horizontalScroll(rememberScrollState())
        )
    }
}

private val LATEX_TEXTBF_RE = Regex("\\\\textbf\\{([^}]*)\\}")
private val LATEX_TEXTIT_RE = Regex("\\\\textit\\{([^}]*)\\}")
private val LATEX_TEXTTT_RE = Regex("\\\\texttt\\{([^}]*)\\}")
private val LATEX_INLINE_DOLLAR_RE = Regex("\\$([^$]+)\\$")
private val LATEX_FRAC_RE = Regex("\\\\frac\\{([^}]*)\\}\\{([^}]*)\\}")
private val LATEX_SQRT_RE = Regex("\\\\sqrt\\{([^}]*)\\}")
private val LATEX_CMD_TOKEN_RE = Regex("\\\\([A-Za-z]+)")

private val LATEX_SYMBOL_MAP = mapOf(
    "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ",
    "epsilon" to "ε", "theta" to "θ", "lambda" to "λ", "mu" to "μ",
    "pi" to "π", "sigma" to "σ", "phi" to "φ", "omega" to "ω",
    "Sigma" to "Σ", "Omega" to "Ω", "Delta" to "Δ",
    "sum" to "∑", "prod" to "∏", "int" to "∫", "infty" to "∞",
    "leq" to "≤", "geq" to "≥", "neq" to "≠", "approx" to "≈",
    "times" to "×", "cdot" to "·", "pm" to "±", "div" to "÷",
    "rightarrow" to "→", "to" to "→", "leftarrow" to "←", "Rightarrow" to "⇒",
    "forall" to "∀", "exists" to "∃", "in" to "∈", "notin" to "∉",
    "partial" to "∂", "nabla" to "∇"
)

internal fun extractBraceArg(line: String): String {
    val start = line.indexOf('{')
    if (start < 0) return line
    var depth = 0
    var end = -1
    for (idx in start until line.length) {
        when (line[idx]) {
            '{' -> depth++
            '}' -> {
                depth--
                if (depth == 0) {
                    end = idx
                    break
                }
            }
        }
    }
    return if (end > start) renderLatexInline(line.substring(start + 1, end)) else line
}

private fun renderLatexInline(input: String): String {
    val out = input
        .replace(LATEX_TEXTBF_RE, "$1")
        .replace(LATEX_TEXTIT_RE, "$1")
        .replace(LATEX_TEXTTT_RE, "`$1`")
        .replace(LATEX_INLINE_DOLLAR_RE) { renderLatexMath(it.groupValues[1]) }
    return renderLatexMath(out)
}

private fun renderLatexMath(expr: String): String {
    var s = expr.trim()
    s = s.replace(LATEX_FRAC_RE, "($1)/($2)")
    s = s.replace(LATEX_SQRT_RE, "√($1)")
    return LATEX_CMD_TOKEN_RE.replace(s) { m ->
        LATEX_SYMBOL_MAP[m.groupValues[1]] ?: m.value
    }
}
