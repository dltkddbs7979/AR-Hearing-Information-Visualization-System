package com.example.augmented_reality

import com.example.augmented_reality.core.audio.SpeakerScores
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerScoresTest {
    @Test
    fun sameVectorScoresOne() {
        val vector = floatArrayOf(0.2f, -0.4f, 0.8f)
        assertEquals(1f, SpeakerScores.cosine(vector, vector), 0.001f)
    }

    @Test
    fun oppositeVectorScoresMinusOne() {
        val left = floatArrayOf(1f, 0f)
        val right = floatArrayOf(-1f, 0f)
        assertEquals(-1f, SpeakerScores.cosine(left, right), 0.001f)
    }

    @Test
    fun twoModelsPassingAcceptsTheEnrolledSpeaker() {
        val votes = SpeakerScores.votes(
            sample = mapOf(
                SpeakerScores.CAMPPLUS to floatArrayOf(1f, 0f, 0f),
                SpeakerScores.ERES2NET to floatArrayOf(0.8f, 0.2f, 0f),
            ),
            saved = mapOf(
                SpeakerScores.CAMPPLUS to listOf(1f, 0f, 0f),
                SpeakerScores.ERES2NET to listOf(0.8f, 0.2f, 0f),
            ),
        )
        assertTrue(SpeakerScores.accepts(votes))
        assertTrue(SpeakerScores.detail(votes).contains("CAM++"))
        assertTrue(SpeakerScores.detail(votes).contains("ERes2NetV2"))
    }

    @Test
    fun lowScoresAreRejectedAsOther() {
        val votes = SpeakerScores.votes(
            sample = mapOf(
                SpeakerScores.CAMPPLUS to floatArrayOf(1f, 0f),
                SpeakerScores.ERES2NET to floatArrayOf(1f, 0f),
                SpeakerScores.WESPEAKER to floatArrayOf(1f, 0f),
            ),
            saved = mapOf(
                SpeakerScores.CAMPPLUS to listOf(0f, 1f),
                SpeakerScores.ERES2NET to listOf(0f, 1f),
                SpeakerScores.WESPEAKER to listOf(0f, 1f),
            ),
        )
        assertFalse(SpeakerScores.accepts(votes))
        assertEquals(0f, SpeakerScores.mean(votes), 0.001f)
    }

    @Test
    fun oneStrongRejectBlocksAPassingModel() {
        val votes = SpeakerScores.votes(
            sample = mapOf(
                SpeakerScores.CAMPPLUS to floatArrayOf(1f, 0f),
                SpeakerScores.ERES2NET to floatArrayOf(1f, 0f),
            ),
            saved = mapOf(
                SpeakerScores.CAMPPLUS to listOf(1f, 0f),
                SpeakerScores.ERES2NET to listOf(-1f, 0f),
            ),
        )
        assertFalse(SpeakerScores.accepts(votes))
    }
}
