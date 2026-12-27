package com.kerneldroid.karchiver.text

import androidx.compose.material3.lightColorScheme
import com.kerneldroid.karchiver.text.api.MAX_DOCUMENT_BYTES
import com.kerneldroid.karchiver.text.api.TextFormat
import com.kerneldroid.karchiver.text.format.JsonPreviewLines
import com.kerneldroid.karchiver.text.format.JsonTools
import com.kerneldroid.karchiver.text.format.SyntaxHighlightVisualTransformation
import com.kerneldroid.karchiver.text.format.highlightText
import com.kerneldroid.karchiver.text.format.parseMarkdownInline
import org.junit.Assert.*
import org.junit.Test

class PreviewResourceBoundsTest {
    private val colors = lightColorScheme()

    @Test
    fun largeInvalidJsonRetainsEveryRawLineWithoutMaterializingEachRow() {
        val raw = "!" + "\n".repeat(MAX_DOCUMENT_BYTES - 2) + "?"
        assertTrue(JsonTools.format(raw).isFailure)
        val lines = JsonPreviewLines(raw, colors)
        assertEquals(MAX_DOCUMENT_BYTES - 1, lines.size)
        assertEquals("!", lines[0].text)
        assertEquals("", lines[lines.size / 2].text)
        assertEquals("?", lines[lines.size - 1].text)
        assertTrue(lines[0].spanStyles.isEmpty())
    }

    @Test
    fun shortJsonStillHighlightsAndPreservesBlankTrailingLines() {
        val raw = "{\n  \"key\": true\n}\n"
        val lines = JsonPreviewLines(raw, colors)
        assertEquals(raw.split('\n'), List(lines.size) { lines[it].text })
        assertTrue(lines[1].spanStyles.isNotEmpty())
    }

    @Test
    fun oversizedMarkdownLineRemainsSelectablePlainText() {
        val hostile = "[".repeat(MAX_DOCUMENT_BYTES - 1) + "]"
        val output = parseMarkdownInline(hostile, colors) { fail("Link opened unexpectedly") }
        assertEquals(hostile, output.text)
        assertTrue(output.spanStyles.isEmpty())
        assertTrue(output.getLinkAnnotations(0, output.length).isEmpty())
    }

    @Test
    fun ordinaryMarkdownKeepsStylesAndWebLinksAfterUnmatchedDelimiters() {
        val raw = "[[[[[ **bold** and [web](https://example.org) [other](file://local) ["
        // The original simplified inline grammar treats the first closing
        // bracket as its match; preserve that behavior and web-only links.
        val result = parseMarkdownInline(raw, colors) { fail("Link opened without a tap") }
        assertEquals("[[[[ **bold** and [web other [", result.text)
        assertEquals(1, result.getLinkAnnotations(0, result.length).size)
        val simple = parseMarkdownInline("**bold** [web](https://example.org) [later](https://example.com)", colors) {}
        assertEquals("bold web later", simple.text)
        assertTrue(simple.spanStyles.isNotEmpty())
        assertEquals(2, simple.getLinkAnnotations(0, simple.length).size)
    }

    @Test
    fun malformedBracketRunAndDenseInlineSpansStayBounded() {
        val brackets = "[".repeat(SyntaxHighlightVisualTransformation.HIGHLIGHT_CHAR_LIMIT - 1)
        assertEquals(brackets, parseMarkdownInline(brackets, colors) {}.text)
        assertEquals(brackets, highlightText(brackets, TextFormat.MARKDOWN, colors).text)

        val raw = "`x` ".repeat(5_000)
        val styled = parseMarkdownInline(raw, colors) {}
        val limit = SyntaxHighlightVisualTransformation.MAX_HIGHLIGHT_SPANS
        assertEquals(limit, styled.spanStyles.size)
        assertEquals("x ".repeat(limit) + "`x` ".repeat(5_000 - limit), styled.text)
    }

    @Test
    fun denseMarkdownAndLatexRespectTheSharedSyntaxSpanBudget() {
        for ((format, text) in listOf(
            TextFormat.MARKDOWN to "`x` ".repeat(5_000),
            TextFormat.LATEX to "{}".repeat(10_000)
        )) {
            val styled = highlightText(text, format, colors)
            assertEquals(text, styled.text)
            assertEquals(SyntaxHighlightVisualTransformation.MAX_HIGHLIGHT_SPANS, styled.spanStyles.size)
        }
    }
}
