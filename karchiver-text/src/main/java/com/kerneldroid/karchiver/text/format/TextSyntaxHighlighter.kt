package com.kerneldroid.karchiver.text.format

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import com.kerneldroid.karchiver.text.api.TextFormat
import java.util.Locale

fun detectTextFormat(fileName: String): TextFormat {
    val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
    return when (ext) {
        "md", "markdown", "mdx" -> TextFormat.MARKDOWN
        "tex", "latex", "sty", "cls", "bib" -> TextFormat.LATEX
        "json", "geojson" -> TextFormat.JSON
        "xml", "html", "htm", "svg", "xhtml" -> TextFormat.XML_HTML
        "yml", "yaml", "ini", "conf", "cfg", "toml", "prop", "properties", "env" -> TextFormat.YAML_INI
        "kt", "kts", "java", "rs", "py", "js", "ts", "tsx", "jsx", "c", "cpp", "h", "hpp",
        "sh", "bash", "zsh", "sql", "css", "scss", "go", "dart", "lua", "smali",
        "gradle", "json5" -> TextFormat.CODE
        else -> TextFormat.PLAIN
    }
}

/**
 * Zero-work VisualTransformation that applies a background-computed [AnnotatedString]
 * whenever its text matches the live editor buffer, keeping the UI thread free of regexes.
 */
// The public transformation is retained for callers using TextFieldValue, which
// preserves the editor IME composition and selection contract.
@Suppress("DEPRECATION")
class PrecomputedHighlightVisualTransformation(
    private val highlightedRaw: String?,
    private val highlighted: AnnotatedString?
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val pre = highlighted
        val raw = text.text
        if (pre != null && (raw === highlightedRaw || (raw.length == highlightedRaw?.length && raw == highlightedRaw))) {
            return TransformedText(pre, OffsetMapping.Identity)
        }
        return TransformedText(text, OffsetMapping.Identity)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PrecomputedHighlightVisualTransformation) return false
        return highlightedRaw === other.highlightedRaw && highlighted === other.highlighted
    }

    override fun hashCode(): Int {
        var result = highlightedRaw?.hashCode() ?: 0
        result = 31 * result + (highlighted?.hashCode() ?: 0)
        return result
    }
}

// The existing public API also supports clients with the value-based text field.
@Suppress("DEPRECATION")
class SyntaxHighlightVisualTransformation(
    private val format: TextFormat,
    private val colors: ColorScheme,
    private val searchQuery: String = "",
    private val searchCaseSensitive: Boolean = false
) : VisualTransformation {

    private var cachedRaw: String? = null
    private var cachedResult: TransformedText? = null

    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        if (format == TextFormat.PLAIN && searchQuery.isEmpty()) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        if (cachedResult != null && (raw === cachedRaw || (raw.length == cachedRaw?.length && raw == cachedRaw))) {
            return cachedResult!!
        }
        val highlighted = if (raw.length <= HIGHLIGHT_CHAR_LIMIT) {
            highlightText(raw, format, colors, searchQuery, searchCaseSensitive)
        } else {
            text
        }
        return TransformedText(highlighted, OffsetMapping.Identity).also {
            cachedRaw = raw
            cachedResult = it
        }
    }

    companion object {
        const val HIGHLIGHT_CHAR_LIMIT = 40_000
        const val MAX_HIGHLIGHT_SPANS = 2_000
    }
}

fun highlightText(
    raw: String,
    format: TextFormat,
    colors: ColorScheme,
    searchQuery: String = "",
    searchCaseSensitive: Boolean = false
): AnnotatedString = buildAnnotatedString {
    append(raw)
    if (raw.length <= SyntaxHighlightVisualTransformation.HIGHLIGHT_CHAR_LIMIT) {
        when (format) {
            TextFormat.MARKDOWN -> applyMarkdownSpans(this, raw, colors)
            TextFormat.LATEX -> applyLatexSpans(this, raw, colors)
            TextFormat.JSON -> applyJsonSpans(this, raw, colors)
            TextFormat.XML_HTML -> applyXmlSpans(this, raw, colors)
            TextFormat.YAML_INI -> applyYamlIniSpans(this, raw, colors)
            TextFormat.CODE -> applyCodeSpans(this, raw, colors)
            TextFormat.PLAIN -> Unit
        }
    }
    if (searchQuery.isNotEmpty()) {
        val matchBg = colors.tertiaryContainer
        val matchFg = colors.onTertiaryContainer
        var idx = raw.indexOf(searchQuery, ignoreCase = !searchCaseSensitive)
        var count = 0
        while (idx >= 0 && count < 500) {
            addStyle(
                SpanStyle(background = matchBg, color = matchFg, fontWeight = FontWeight.Bold),
                idx,
                idx + searchQuery.length
            )
            idx = raw.indexOf(searchQuery, idx + searchQuery.length, ignoreCase = !searchCaseSensitive)
            count++
        }
    }
}

private val MD_HEADING_RE = Regex("^(#{1,6})\\s+.*$", RegexOption.MULTILINE)
private val MD_CODE_BLOCK_RE = Regex("```[\\s\\S]*?```")
private val MD_INLINE_CODE_RE = Regex("`[^`\\n]+`")
private val MD_BOLD_RE = Regex("\\*\\*[^*\\n]+\\*\\*|__[^_\\n]+__")
private val MD_ITALIC_RE = Regex("(?<!\\*)\\*[^*\\n]+\\*(?!\\*)")
private val MD_LINK_RE = Regex("\\[[^\\[\\]\\n]+]\\([^)\\n]+\\)")
private val MD_QUOTE_RE = Regex("^>.*$", RegexOption.MULTILINE)

private fun applyMarkdownSpans(b: AnnotatedString.Builder, raw: String, colors: ColorScheme) {
    val budget = SpanBudget()
    val blockRanges = ArrayList<IntRange>()
    MD_CODE_BLOCK_RE.findAll(raw).forEach { m ->
        val start = m.range.first
        val end = m.range.last + 1
        blockRanges.add(start until end)
        if (!budget.add(b,
            SpanStyle(
                color = colors.secondary,
                background = colors.surfaceContainerHigh,
                fontFamily = FontFamily.Monospace
            ),
            start,
            end
        )) return
    }
    val inlineRanges = ArrayList<IntRange>()
    MD_INLINE_CODE_RE.findAll(raw).forEach { m ->
        val start = m.range.first
        if (!isInsideAnyRange(start, blockRanges)) {
            val end = m.range.last + 1
            inlineRanges.add(start until end)
            if (!budget.add(b,
                SpanStyle(
                    color = colors.secondary,
                    background = colors.surfaceContainerHighest,
                    fontFamily = FontFamily.Monospace
                ),
                start,
                end
            )) return
        }
    }
    val codeRanges = ArrayList<IntRange>(blockRanges.size + inlineRanges.size)
    codeRanges.addAll(blockRanges)
    codeRanges.addAll(inlineRanges)
    codeRanges.sortBy { it.first }
    MD_HEADING_RE.findAll(raw).forEach { m ->
        if (!isInsideAnyRange(m.range.first, codeRanges)) {
            if (!budget.add(b, SpanStyle(color = colors.primary, fontWeight = FontWeight.Bold), m.range.first, m.range.last + 1)) return
        }
    }
    MD_QUOTE_RE.findAll(raw).forEach { m ->
        if (!isInsideAnyRange(m.range.first, codeRanges)) {
            if (!budget.add(b, SpanStyle(color = colors.onSurfaceVariant, fontStyle = FontStyle.Italic), m.range.first, m.range.last + 1)) return
        }
    }
    MD_BOLD_RE.findAll(raw).forEach { m ->
        if (!isInsideAnyRange(m.range.first, codeRanges)) {
            if (!budget.add(b, SpanStyle(fontWeight = FontWeight.Bold), m.range.first, m.range.last + 1)) return
        }
    }
    MD_ITALIC_RE.findAll(raw).forEach { m ->
        if (!isInsideAnyRange(m.range.first, codeRanges)) {
            if (!budget.add(b, SpanStyle(fontStyle = FontStyle.Italic), m.range.first, m.range.last + 1)) return
        }
    }
    MD_LINK_RE.findAll(raw).forEach { m ->
        if (!isInsideAnyRange(m.range.first, codeRanges)) {
            if (!budget.add(b, SpanStyle(color = colors.tertiary), m.range.first, m.range.last + 1)) return
        }
    }
}

private val TEX_COMMENT_RE = Regex("(?<!\\\\)%.*$", RegexOption.MULTILINE)
private val TEX_COMMAND_RE = Regex("\\\\[A-Za-z@]+\\*?")
private val TEX_DISPLAY_MATH_RE = Regex("\\$\\$[\\s\\S]*?\\$\\$")
private val TEX_INLINE_MATH_RE = Regex("(?<!\\$)\\$[^$\\n]+\\$(?!\\$)")
private val TEX_BRACE_RE = Regex("[{}]")

private fun applyLatexSpans(b: AnnotatedString.Builder, raw: String, colors: ColorScheme) {
    val budget = SpanBudget()
    TEX_DISPLAY_MATH_RE.findAll(raw).forEach { m ->
        if (!budget.add(b, SpanStyle(color = colors.tertiary, background = colors.surfaceContainerHigh), m.range.first, m.range.last + 1)) return
    }
    TEX_INLINE_MATH_RE.findAll(raw).forEach { m ->
        if (!budget.add(b, SpanStyle(color = colors.tertiary), m.range.first, m.range.last + 1)) return
    }
    TEX_COMMAND_RE.findAll(raw).forEach { m ->
        if (!budget.add(b, SpanStyle(color = colors.primary, fontWeight = FontWeight.Medium), m.range.first, m.range.last + 1)) return
    }
    TEX_BRACE_RE.findAll(raw).forEach { m ->
        if (!budget.add(b, SpanStyle(color = colors.secondary, fontWeight = FontWeight.Bold), m.range.first, m.range.last + 1)) return
    }
    TEX_COMMENT_RE.findAll(raw).forEach { m ->
        if (!budget.add(b,
            SpanStyle(color = colors.onSurfaceVariant, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Normal),
            m.range.first,
            m.range.last + 1
        )) return
    }
}

// Non-recursive string literal pattern to avoid StackOverflowError on Android ART regex engine.
private val JSON_STR_ALL_RE = Regex("\"[^\"\\\\]*(?:\\\\.[^\"\\\\]*)*\"")
private val JSON_NUM_RE = Regex("(?<=[:\\[,\\s])-?\\d+(?:\\.\\d+)?(?:[eE][+-]?\\d+)?")
private val JSON_BOOL_RE = Regex("\\b(true|false|null)\\b")

private class SpanBudget(private var remaining: Int = SyntaxHighlightVisualTransformation.MAX_HIGHLIGHT_SPANS) {
    fun add(b: AnnotatedString.Builder, style: SpanStyle, start: Int, end: Int): Boolean {
        if (remaining <= 0) return false
        remaining--
        b.addStyle(style, start, end)
        return true
    }
}

private fun applyJsonSpans(b: AnnotatedString.Builder, raw: String, colors: ColorScheme) {
    val budget = SpanBudget()
    val stringRanges = ArrayList<IntRange>()
    val keyStyle = SpanStyle(color = colors.primary, fontWeight = FontWeight.Medium)
    val strStyle = SpanStyle(color = colors.tertiary)
    val numStyle = SpanStyle(color = colors.secondary)
    val boolStyle = SpanStyle(color = colors.error, fontWeight = FontWeight.Medium)
    for (m in JSON_STR_ALL_RE.findAll(raw)) {
        val start = m.range.first
        val end = m.range.last + 1
        stringRanges.add(start until end)
        var after = end
        while (after < raw.length && raw[after].isWhitespace()) after++
        val isKey = after < raw.length && raw[after] == ':'
        if (!budget.add(b, if (isKey) keyStyle else strStyle, start, end)) return
    }
    for (m in JSON_NUM_RE.findAll(raw)) {
        if (!isInsideAnyRange(m.range.first, stringRanges)) {
            if (!budget.add(b, numStyle, m.range.first, m.range.last + 1)) return
        }
    }
    for (m in JSON_BOOL_RE.findAll(raw)) {
        if (!isInsideAnyRange(m.range.first, stringRanges)) {
            if (!budget.add(b, boolStyle, m.range.first, m.range.last + 1)) return
        }
    }
}

private val XML_COMMENT_RE = Regex("<!--[\\s\\S]*?-->")
private val XML_TAG_RE = Regex("</?[A-Za-z0-9:_-]+|/?>")
private val XML_ATTR_RE = Regex("\\b[A-Za-z0-9:_-]+(?==)")
private val XML_STR_RE = Regex("\"[^\"]*\"")

private fun applyXmlSpans(b: AnnotatedString.Builder, raw: String, colors: ColorScheme) {
    val budget = SpanBudget()
    val tagStyle = SpanStyle(color = colors.primary, fontWeight = FontWeight.Medium)
    val attrStyle = SpanStyle(color = colors.secondary)
    val strStyle = SpanStyle(color = colors.tertiary)
    val commentStyle = SpanStyle(color = colors.onSurfaceVariant, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Normal)
    for (m in XML_TAG_RE.findAll(raw)) {
        if (!budget.add(b, tagStyle, m.range.first, m.range.last + 1)) return
    }
    for (m in XML_ATTR_RE.findAll(raw)) {
        if (!budget.add(b, attrStyle, m.range.first, m.range.last + 1)) return
    }
    for (m in XML_STR_RE.findAll(raw)) {
        if (!budget.add(b, strStyle, m.range.first, m.range.last + 1)) return
    }
    for (m in XML_COMMENT_RE.findAll(raw)) {
        if (!budget.add(b, commentStyle, m.range.first, m.range.last + 1)) return
    }
}

private val CFG_COMMENT_RE = Regex("^\\s*[#;].*$", RegexOption.MULTILINE)
private val CFG_SECTION_RE = Regex("^\\s*\\[[^\\]]+\\]\\s*$", RegexOption.MULTILINE)
private val CFG_KEY_RE = Regex("^\\s*([A-Za-z0-9_.-]+)(?=\\s*[:=])", RegexOption.MULTILINE)

private fun applyYamlIniSpans(b: AnnotatedString.Builder, raw: String, colors: ColorScheme) {
    val budget = SpanBudget()
    val sectionStyle = SpanStyle(color = colors.secondary, fontWeight = FontWeight.Bold)
    val keyStyle = SpanStyle(color = colors.primary, fontWeight = FontWeight.Medium)
    val commentStyle = SpanStyle(color = colors.onSurfaceVariant, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Normal)
    for (m in CFG_SECTION_RE.findAll(raw)) {
        if (!budget.add(b, sectionStyle, m.range.first, m.range.last + 1)) return
    }
    for (m in CFG_KEY_RE.findAll(raw)) {
        val g = m.groups[1] ?: continue
        if (!budget.add(b, keyStyle, g.range.first, g.range.last + 1)) return
    }
    for (m in CFG_COMMENT_RE.findAll(raw)) {
        if (!budget.add(b, commentStyle, m.range.first, m.range.last + 1)) return
    }
}

private val CODE_KW_RE = Regex("\\b(fun|val|var|class|object|interface|return|if|else|when|for|while|import|package|fn|let|mut|pub|struct|enum|impl|def|const|async|await|try|catch|true|false|null)\\b")
private val CODE_STR_RE = Regex("\"[^\"\\\\]*(?:\\\\.[^\"\\\\]*)*\"")
private val CODE_SLASH_COMMENT_RE = Regex("//.*$", RegexOption.MULTILINE)
private val CODE_HASH_COMMENT_RE = Regex("^\\s*#(?!include\\b|define\\b|ifdef\\b|ifndef\\b|endif\\b|pragma\\b|if\\b|else\\b|elif\\b).*$", RegexOption.MULTILINE)

private fun applyCodeSpans(b: AnnotatedString.Builder, raw: String, colors: ColorScheme) {
    val budget = SpanBudget()
    val strStyle = SpanStyle(color = colors.tertiary)
    val commentStyle = SpanStyle(color = colors.onSurfaceVariant, fontStyle = FontStyle.Italic, fontWeight = FontWeight.Normal)
    val kwStyle = SpanStyle(color = colors.primary, fontWeight = FontWeight.Medium)
    val stringRanges = ArrayList<IntRange>()
    for (m in CODE_STR_RE.findAll(raw)) {
        val start = m.range.first
        val end = m.range.last + 1
        stringRanges.add(start until end)
        if (!budget.add(b, strStyle, start, end)) return
    }
    val commentRanges = ArrayList<IntRange>()
    for (m in CODE_SLASH_COMMENT_RE.findAll(raw)) {
        if (!isInsideAnyRange(m.range.first, stringRanges)) {
            val start = m.range.first
            val end = m.range.last + 1
            commentRanges.add(start until end)
            if (!budget.add(b, commentStyle, start, end)) return
        }
    }
    for (m in CODE_HASH_COMMENT_RE.findAll(raw)) {
        if (!isInsideAnyRange(m.range.first, stringRanges)) {
            val start = m.range.first
            val end = m.range.last + 1
            commentRanges.add(start until end)
            if (!budget.add(b, commentStyle, start, end)) return
        }
    }
    commentRanges.sortBy { it.first }
    for (m in CODE_KW_RE.findAll(raw)) {
        val pos = m.range.first
        if (!isInsideAnyRange(pos, stringRanges) && !isInsideAnyRange(pos, commentRanges)) {
            if (!budget.add(b, kwStyle, pos, m.range.last + 1)) return
        }
    }
}

private fun isInsideAnyRange(pos: Int, ranges: List<IntRange>): Boolean {
    var lo = 0
    var hi = ranges.lastIndex
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val r = ranges[mid]
        when {
            pos < r.first -> hi = mid - 1
            pos > r.last -> lo = mid + 1
            else -> return true
        }
    }
    return false
}
