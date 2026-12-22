package com.kerneldroid.karchiver.text

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.kerneldroid.karchiver.text.ui.SelectionMove
import com.kerneldroid.karchiver.text.ui.computeEdgeSampleLayoutY
import com.kerneldroid.karchiver.text.ui.computeEdgeScrollVelocityPxPerSec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorViewportTest {
    private val text = "one\ntwo\nthree\nfour\nfive"
    private val line = Rect(7f, 100f, 8f, 120f)

    private fun at(start: Int, end: Int) = TextFieldValue(text, TextRange(start, end))

    @Test
    fun eitherHandleCanMoveInEitherDirection() {
        val selected = at(4, 14)
        assertEquals(SelectionMove(TextRange(2, 14), 2, false, isStartEndpoint = true), SelectionMove.between(selected, at(2, 14)))
        assertEquals(SelectionMove(TextRange(6, 14), 6, true, isStartEndpoint = true), SelectionMove.between(selected, at(6, 14)))
        assertEquals(SelectionMove(TextRange(4, 19), 19, true, isStartEndpoint = false), SelectionMove.between(selected, at(4, 19)))
        assertEquals(SelectionMove(TextRange(4, 8), 8, false, isStartEndpoint = false), SelectionMove.between(selected, at(4, 8)))
    }

    @Test
    fun crossingAnAnchorDoesNotSwitchToTheStationaryEndpoint() {
        val selected = at(4, 14)
        val crossedStart = SelectionMove.between(selected, at(19, 14))!!
        assertEquals(SelectionMove(TextRange(19, 14), 19, true, isStartEndpoint = true), crossedStart)
        assertTrue(crossedStart.isStartEndpoint)
        assertEquals(TextRange(22, 14), crossedStart.withEndpoint(22))

        val movedEnd = SelectionMove.between(at(19, 14), at(19, 8))!!
        assertEquals(SelectionMove(TextRange(19, 8), 8, false, isStartEndpoint = false), movedEnd)
        assertFalse(movedEnd.isStartEndpoint)
        assertEquals(TextRange(19, 3), movedEnd.withEndpoint(3))
    }

    @Test
    fun typingCaretTapsAndBulkSelectionDoNotStartAutoscroll() {
        val selected = at(4, 14)
        assertNull(SelectionMove.between(at(4, 4), selected))
        assertNull(SelectionMove.between(selected, at(4, 4)))
        assertNull(SelectionMove.between(selected, selected))
        assertNull(SelectionMove.between(selected, at(6, 15)))
        assertNull(SelectionMove.between(at(0, 4), at(0, text.length)))
        assertNull(SelectionMove.between(selected, TextFieldValue(text + "!", TextRange(4, 15))))
    }

    @Test
    fun edgeRequestsExtendOneLineOnlyTowardsTheDrag() {
        val up = SelectionMove.between(at(4, 14), at(2, 14))!!
        val down = SelectionMove.between(at(4, 14), at(4, 19))!!
        assertEquals(Rect(7f, 80f, 8f, 120f), up.revealBounds(line, 300))
        assertEquals(Rect(7f, 100f, 8f, 140f), down.revealBounds(line, 300))
    }

    @Test
    fun veryShortViewportPrioritizesTheSelectedLine() {
        val down = SelectionMove.between(at(4, 14), at(4, 19))!!
        assertEquals(Rect(7f, 100f, 8f, 125f), down.revealBounds(line, 30))
        assertEquals(line, down.revealBounds(line, 20))
        assertEquals(line, down.revealBounds(line, 0))
    }

    @Test
    fun edgeScrollVelocityScalesInTopAndBottomZonesAndStopsInMiddle() {
        assertEquals(0f, computeEdgeScrollVelocityPxPerSec(200f, 220f, 600f, 100f, 100f, 500f), 0.01f)
        assertEquals(-500f, computeEdgeScrollVelocityPxPerSec(0f, 20f, 600f, 100f, 100f, 500f), 0.01f)
        assertEquals(-300f, computeEdgeScrollVelocityPxPerSec(50f, 70f, 600f, 100f, 100f, 500f), 0.01f)
        assertEquals(300f, computeEdgeScrollVelocityPxPerSec(530f, 550f, 600f, 100f, 100f, 500f), 0.01f)
        assertEquals(500f, computeEdgeScrollVelocityPxPerSec(580f, 600f, 600f, 100f, 100f, 500f), 0.01f)
        assertEquals(0f, computeEdgeScrollVelocityPxPerSec(0f, 20f, 0f, 100f, 100f, 500f), 0.01f)
    }

    @Test
    fun edgeScrollVelocityClampsZoneOnShortViewport() {
        // viewport=100 -> effective zone capped at 35
        assertEquals(0f, computeEdgeScrollVelocityPxPerSec(40f, 60f, 100f, 100f, 100f, 500f), 0.01f)
        assertTrue(computeEdgeScrollVelocityPxPerSec(10f, 30f, 100f, 100f, 100f, 500f) < 0f)
        assertTrue(computeEdgeScrollVelocityPxPerSec(70f, 90f, 100f, 100f, 100f, 500f) > 0f)
    }

    @Test
    fun edgeSampleLayoutYRespectsPaddingAndBounds() {
        val downY = computeEdgeSampleLayoutY(
            scrollValue = 200,
            viewportHeight = 400f,
            topPaddingPx = 20f,
            layoutHeight = 2000f,
            scrollingDown = true,
            lineHeight = 24f
        )
        assertEquals(568f, downY, 0.01f)

        val upY = computeEdgeSampleLayoutY(
            scrollValue = 200,
            viewportHeight = 400f,
            topPaddingPx = 20f,
            layoutHeight = 2000f,
            scrollingDown = false,
            lineHeight = 24f
        )
        assertEquals(192f, upY, 0.01f)

        val clampedEnd = computeEdgeSampleLayoutY(
            scrollValue = 2000,
            viewportHeight = 400f,
            topPaddingPx = 20f,
            layoutHeight = 500f,
            scrollingDown = true,
            lineHeight = 24f
        )
        assertEquals(499f, clampedEnd, 0.01f)
    }
}
