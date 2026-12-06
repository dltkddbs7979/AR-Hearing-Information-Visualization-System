package com.example.augmented_reality

import com.example.augmented_reality.core.matching.SpeakerJudgeMode
import com.example.augmented_reality.core.matching.VoiceJudge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceJudgeTest {
    @Test
    fun aYawnDoesNotStealAConfidentVoice() {
        val hint = VoiceJudge.decide(
            mode = SpeakerJudgeMode.FUSION,
            scores = mapOf(101L to 0.72f, 102L to 0.31f),
            voicedMs = 1_200L,
            overlap = false,
        )
        assertEquals(101L, hint.trackId)
        assertTrue(hint.confidence >= 0.45f)
    }

    @Test
    fun anUnknownVoiceIsNotAssigned() {
        val hint = VoiceJudge.decide(
            mode = SpeakerJudgeMode.FUSION,
            scores = mapOf(101L to 0.22f, 102L to 0.18f),
            voicedMs = 1_200L,
            overlap = false,
        )
        assertNull(hint.trackId)
        assertTrue(hint.unknown)
    }

    @Test
    fun overlapStaysUnassigned() {
        val hint = VoiceJudge.decide(
            mode = SpeakerJudgeMode.VOICE,
            scores = mapOf(101L to 0.80f, 102L to 0.20f),
            voicedMs = 1_200L,
            overlap = true,
        )
        assertNull(hint.trackId)
        assertTrue(hint.overlap)
    }

    @Test
    fun aShortUtteranceWaitsForLips() {
        val hint = VoiceJudge.decide(
            mode = SpeakerJudgeMode.FUSION,
            scores = mapOf(101L to 0.80f),
            voicedMs = 300L,
            overlap = false,
        )
        assertTrue(hint.shortUtterance)
        assertNull(hint.trackId)
    }
}
