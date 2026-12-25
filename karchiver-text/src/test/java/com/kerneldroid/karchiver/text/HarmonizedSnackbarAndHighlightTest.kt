package com.kerneldroid.karchiver.text

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.AnnotatedString
import com.kerneldroid.karchiver.text.api.TextFormat
import com.kerneldroid.karchiver.text.format.PrecomputedHighlightVisualTransformation
import com.kerneldroid.karchiver.text.format.SyntaxHighlightVisualTransformation
import com.kerneldroid.karchiver.text.format.highlightText
import com.kerneldroid.karchiver.text.ui.KtSnackbarTone
import com.kerneldroid.karchiver.text.ui.harmonizedSnackbarColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HarmonizedSnackbarAndHighlightTest {

    @Test
    fun harmonizedSnackbarColorsAdaptToThemeAndPrimarySeed() {
        val lightBlue = lightColorScheme(primary = Color(0xFF1565C0), surface = Color(0xFFFAFAFA))
        val lightWarm = lightColorScheme(primary = Color(0xFFBF360C), surface = Color(0xFFFAFAFA))
        val darkBlue = darkColorScheme(primary = Color(0xFF90CAF9), surface = Color(0xFF121212))

        assertNull(harmonizedSnackbarColors(lightBlue, KtSnackbarTone.DEFAULT))

        val lightOkBlue = harmonizedSnackbarColors(lightBlue, KtSnackbarTone.SUCCESS)!!
        val lightOkWarm = harmonizedSnackbarColors(lightWarm, KtSnackbarTone.SUCCESS)!!
        val lightErr = harmonizedSnackbarColors(lightBlue, KtSnackbarTone.ERROR)!!
        val darkOk = harmonizedSnackbarColors(darkBlue, KtSnackbarTone.SUCCESS)!!
        val darkErr = harmonizedSnackbarColors(darkBlue, KtSnackbarTone.ERROR)!!

        // Harmonized hue responds to active palette primary rather than staying hardcoded.
        assertNotEquals(lightOkBlue.container, lightOkWarm.container)
        // Semantic distinction: green success keeps higher green channel, red error keeps higher red channel.
        assertTrue(lightOkBlue.accent.green > lightOkBlue.accent.red)
        assertTrue(lightErr.accent.red > lightErr.accent.green)
        // Light surfaces stay bright with dark text; dark surfaces stay dark with bright text.
        assertTrue(lightOkBlue.container.luminance() > lightOkBlue.content.luminance())
        assertTrue(darkOk.content.luminance() > darkOk.container.luminance())
        assertTrue(darkErr.content.luminance() > darkErr.container.luminance())
    }

    @Test
    fun precomputedVisualTransformationAppliesOnlyMatchingTextAndCapsSpans() {
        val scheme = lightColorScheme()
        val denseJson = buildString {
            append('{')
            repeat(1_800) { i ->
                if (i > 0) append(',')
                append("\"k").append(i).append("\":").append(i)
            }
            append('}')
        }
        val highlighted = highlightText(denseJson, TextFormat.JSON, scheme)
        assertNotNull(highlighted)
        assertTrue(
            "Expected span count <= ${SyntaxHighlightVisualTransformation.MAX_HIGHLIGHT_SPANS}, got ${highlighted.spanStyles.size}",
            highlighted.spanStyles.size <= SyntaxHighlightVisualTransformation.MAX_HIGHLIGHT_SPANS
        )
        assertTrue(highlighted.spanStyles.isNotEmpty())

        val vt = PrecomputedHighlightVisualTransformation(denseJson, highlighted)
        val matched = vt.filter(AnnotatedString(denseJson))
        assertEquals(highlighted.spanStyles.size, matched.text.spanStyles.size)

        val mismatched = vt.filter(AnnotatedString("$denseJson "))
        assertEquals(0, mismatched.text.spanStyles.size)
    }
}
