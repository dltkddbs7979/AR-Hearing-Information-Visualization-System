package com.example.augmented_reality

import com.example.augmented_reality.core.matching.AdaptiveVoices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveVoicesTest {
    @Test
    fun aVoiceStartsToCountAfterTwoCleanSamples() {
        val voices = AdaptiveVoices()
        voices.observe(1L, floatArrayOf(1f, 0f, 0f))
        assertFalse(voices.usable())
        voices.observe(1L, floatArrayOf(0.9f, 0.1f, 0f))
        assertTrue(voices.usable())
        assertEquals(2, voices.count(1L))
    }

    @Test
    fun aDifferentVoiceDoesNotOverwriteAStableProfile() {
        val voices = AdaptiveVoices()
        repeat(3) { voices.observe(1L, floatArrayOf(1f, 0f, 0f)) }
        voices.observe(1L, floatArrayOf(0f, 1f, 0f))
        assertEquals(3, voices.count(1L))
    }

    @Test
    fun laterSpeechMatchesTheFaceThatWasHeardBefore() {
        val voices = AdaptiveVoices()
        repeat(2) { voices.observe(1L, floatArrayOf(1f, 0f, 0f)) }
        repeat(2) { voices.observe(2L, floatArrayOf(0f, 1f, 0f)) }
        val scores = voices.score(floatArrayOf(0.95f, 0.05f, 0f))
        assertTrue(scores.getValue(1L) > scores.getValue(2L))
    }
}
