package com.example.augmented_reality

import com.example.augmented_reality.core.matching.BubbleSpec
import com.example.augmented_reality.core.matching.SubtitleLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleLayoutTest {
    @Test
    fun clampsBubbleInsideTheScreen() {
        val placed = SubtitleLayout.place(
            bubbles = listOf(
                BubbleSpec(id = 1, anchorX = 0f, anchorY = 10f, width = 80f, height = 40f, isGlobal = false),
            ),
            viewWidth = 200f,
            viewHeight = 300f,
            margin = 12f,
            bottomInset = 0f,
        )
        assertEquals(12f, placed.first().left, 0.01f)
        assertTrue(placed.first().top >= 12f)
        assertTrue(placed.first().left + placed.first().width <= 188f)
    }

    @Test
    fun overlappingSpeakerBubblesMoveApart() {
        val bubble = BubbleSpec(id = 1, anchorX = 100f, anchorY = 200f, width = 80f, height = 40f, isGlobal = false)
        val other = bubble.copy(id = 2)
        val placed = SubtitleLayout.place(
            bubbles = listOf(bubble, other),
            viewWidth = 240f,
            viewHeight = 400f,
            margin = 8f,
            bottomInset = 0f,
            gap = 8f,
        )
        assertTrue(placed[1].top < placed[0].top)
        assertTrue(placed[0].top - (placed[1].top + placed[1].height) >= 8f)
    }

    @Test
    fun globalCaptionStaysAboveTheBottomInset() {
        val placed = SubtitleLayout.place(
            bubbles = listOf(
                BubbleSpec(id = 5, anchorX = 100f, anchorY = 400f, width = 120f, height = 48f, isGlobal = true),
            ),
            viewWidth = 200f,
            viewHeight = 400f,
            margin = 10f,
            bottomInset = 80f,
        )
        assertTrue(placed.first().top + placed.first().height <= 400f - 80f)
    }
}
