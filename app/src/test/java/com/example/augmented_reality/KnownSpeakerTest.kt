package com.example.augmented_reality

import com.example.augmented_reality.core.audio.PitchEstimator
import com.example.augmented_reality.core.audio.VoicePrints
import com.example.augmented_reality.core.matching.KnownPerson
import com.example.augmented_reality.core.matching.KnownSpeakerGate
import com.example.augmented_reality.core.matching.LiveFace
import com.example.augmented_reality.core.matching.enrolledMatch
import com.example.augmented_reality.domain.model.MatchingStatus
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KnownSpeakerTest {
    private val gate = KnownSpeakerGate(holdMs = 200L)
    private val people = listOf(
        KnownPerson(1L, "친구 1", 11L, aspect = 1.35f, mouthRatio = 0.30f, pitchHz = 120f),
        KnownPerson(2L, "친구 2", 22L, aspect = 1.05f, mouthRatio = 0.42f, pitchHz = 210f),
    )

    @Test
    fun sineNear160HzIsMeasured() {
        val sampleRate = 16_000
        val samples = FloatArray(sampleRate) { index ->
            (sin(2.0 * PI * 160.0 * index / sampleRate) * 0.4).toFloat()
        }
        val hz = PitchEstimator.medianHz(samples, sampleRate)
        assertTrue(hz != null && hz in 150f..170f)
    }

    @Test
    fun silenceHasNoPitch() {
        assertNull(PitchEstimator.medianHz(FloatArray(16_000), 16_000))
    }

    @Test
    fun turnHandsThePreviousFaceBack() {
        val first = gate.update(people, listOf(talking(11L, 0.2f), quiet(22L)), pitchHz = null, now = 0L)
        assertEquals(11L, first.trackId)
        assertEquals(false, first.changed)
        val switched = gate.update(people, listOf(quiet(11L), talking(22L, 0.2f)), pitchHz = null, now = 100L)
        assertEquals(22L, switched.trackId)
        assertEquals(11L, switched.previousTrackId)
        assertTrue(switched.changed)
        val sealed = enrolledMatch(speechId = 4L, decision = switched, handoffTrackId = switched.previousTrackId, now = 300L)
        assertEquals(MatchingStatus.MATCHED, sealed.matchingStatus)
        assertEquals(11L, sealed.trackId)
    }

    @Test
    fun similarMouthsWithoutAClearPitchStayUnassigned() {
        val decision = gate.update(
            people,
            listOf(talking(11L, 0.2f), talking(22L, 0.19f)),
            pitchHz = null,
            now = 0L,
        )
        assertTrue(decision.overlap)
        assertNull(decision.trackId)
        val match = enrolledMatch(speechId = 1L, decision = decision, handoffTrackId = null, now = 0L)
        assertEquals(MatchingStatus.AMBIGUOUS, match.matchingStatus)
        assertNull(match.trackId)
    }

    @Test
    fun theLouderMouthWinsWhenTheOtherIsOnlyPartlyOpen() {
        val decision = gate.update(
            people,
            listOf(talking(11L, 0.2f), talking(22L, 0.14f)),
            pitchHz = null,
            now = 0L,
        )
        assertEquals(false, decision.overlap)
        assertEquals(11L, decision.trackId)
        assertEquals(1L, decision.personId)
    }

    @Test
    fun aSingleTalkingMouthBeatsAWrongVoiceGuess() {
        val decision = gate.update(
            people,
            listOf(quiet(11L), talking(22L, 0.2f)),
            pitchHz = null,
            now = 0L,
            voicePersonId = 1L,
        )
        assertEquals(2L, decision.personId)
        assertEquals(22L, decision.trackId)
    }

    @Test
    fun savedVoiceBreaksAnOverlap() {
        val decision = gate.update(
            people,
            listOf(talking(11L, 0.2f), talking(22L, 0.19f)),
            pitchHz = null,
            now = 0L,
            voicePersonId = 2L,
        )
        assertEquals(false, decision.overlap)
        assertEquals(2L, decision.personId)
        assertEquals(22L, decision.trackId)
    }

    @Test
    fun aQuietPreviousSpeakerDoesNotKeepTheNextSentence() {
        gate.update(people, listOf(talking(11L, 0.2f), quiet(22L)), pitchHz = null, now = 0L)
        val idle = gate.update(people, listOf(quiet(11L), quiet(22L)), pitchHz = null, now = 400L)
        assertNull(idle.trackId)
    }

    @Test
    fun differentTimbresStayCloserToThemselves() {
        val low = harmonics(130.0, doubleArrayOf(1.0, 0.55, 0.25, 0.1))
        val lowAgain = harmonics(132.0, doubleArrayOf(1.0, 0.5, 0.22, 0.08))
        val high = harmonics(220.0, doubleArrayOf(0.15, 0.35, 1.0, 0.7))
        val lowPrint = VoicePrints.extract(low, 16_000)
        val lowAgainPrint = VoicePrints.extract(lowAgain, 16_000)
        val highPrint = VoicePrints.extract(high, 16_000)
        assertTrue(lowPrint != null && lowAgainPrint != null && highPrint != null)
        val same = VoicePrints.similarity(lowPrint!!, lowAgainPrint!!)
        val other = VoicePrints.similarity(lowPrint, highPrint!!)
        assertTrue(same > other + 0.08f)
        val people = listOf(
            KnownPerson(1L, "낮은", 1L, 1.2f, 0.3f, lowPrint.pitchHz, lowPrint.mfcc),
            KnownPerson(2L, "높은", 2L, 1.1f, 0.3f, highPrint.pitchHz, highPrint.mfcc),
        )
        assertEquals(2L, VoicePrints.identify(highPrint, people))
    }

    @Test
    fun clearPitchKeepsTheMatchingPersonDuringOverlap() {
        val decision = gate.update(
            people,
            listOf(talking(11L, 0.2f), talking(22L, 0.19f)),
            pitchHz = 120f,
            now = 0L,
        )
        assertEquals(false, decision.overlap)
        assertEquals(11L, decision.trackId)
        assertEquals(1L, decision.personId)
    }

    @Test
    fun oneSavedFaceMatchesWhenTheShapeIsClose() {
        val solo = KnownSpeakerGate()
        val person = listOf(
            KnownPerson(1L, "나", trackId = -1L, aspect = 1.35f, mouthRatio = 0.30f, pitchHz = 140f),
        )
        val decision = solo.update(
            person,
            listOf(LiveFace(5L, aspect = 1.34f, mouthRatio = 0.31f, mouthMotion = 0.02f, sustained = false)),
            pitchHz = null,
            now = 0L,
        )
        assertEquals(5L, decision.trackId)
        assertEquals(1L, decision.personId)
        assertTrue(decision.faceDistance < 1.8f)
    }

    @Test
    fun oneSavedFaceStaysUnmatchedWhenTheShapeIsFar() {
        val solo = KnownSpeakerGate()
        val person = listOf(
            KnownPerson(1L, "나", trackId = -1L, aspect = 1.35f, mouthRatio = 0.30f, pitchHz = 140f),
        )
        val decision = solo.update(
            person,
            listOf(LiveFace(5L, aspect = 0.8f, mouthRatio = 0.55f, mouthMotion = 0.2f, sustained = true)),
            pitchHz = null,
            now = 0L,
        )
        assertNull(decision.trackId)
        assertTrue(decision.faceDistance > 1.8f)
    }

    @Test
    fun unregisteredVoiceIsNotAttachedToTheSavedFace() {
        val solo = KnownSpeakerGate()
        val person = listOf(
            KnownPerson(1L, "나", trackId = -1L, aspect = 1.35f, mouthRatio = 0.30f, pitchHz = 140f),
        )
        val decision = solo.update(
            person,
            listOf(LiveFace(5L, aspect = 1.34f, mouthRatio = 0.31f, mouthMotion = 0.2f, sustained = true)),
            pitchHz = 140f,
            now = 0L,
            voiceRejected = true,
        )
        assertNull(decision.trackId)
        assertNull(decision.personId)
    }

    @Test
    fun lostTrackIdsFallBackToFaceShape() {
        val unlabeled = listOf(
            KnownPerson(1L, "친구 1", trackId = -1L, aspect = 1.35f, mouthRatio = 0.30f, pitchHz = 120f),
            KnownPerson(2L, "친구 2", trackId = -1L, aspect = 1.05f, mouthRatio = 0.42f, pitchHz = 210f),
        )
        val decision = gate.update(
            unlabeled,
            listOf(
                LiveFace(7L, aspect = 1.06f, mouthRatio = 0.41f, mouthMotion = 0.02f, sustained = false),
                LiveFace(8L, aspect = 1.34f, mouthRatio = 0.31f, mouthMotion = 0.2f, sustained = true),
            ),
            pitchHz = null,
            now = 0L,
        )
        assertEquals(8L, decision.trackId)
        assertEquals("친구 1", decision.namesByTrack[8L])
        assertEquals("친구 2", decision.namesByTrack[7L])
    }

    private fun harmonics(fundamental: Double, amplitudes: DoubleArray): FloatArray {
        val sampleRate = 16_000
        return FloatArray(sampleRate) { index ->
            var sample = 0.0
            for (harmonic in amplitudes.indices) {
                sample += amplitudes[harmonic] * sin(2.0 * PI * fundamental * (harmonic + 1) * index / sampleRate)
            }
            (sample * 0.25).toFloat()
        }
    }

    private fun talking(trackId: Long, motion: Float): LiveFace {
        val person = people.first { it.trackId == trackId }
        return LiveFace(trackId, person.aspect, person.mouthRatio, motion, sustained = true)
    }

    private fun quiet(trackId: Long): LiveFace {
        val person = people.first { it.trackId == trackId }
        return LiveFace(trackId, person.aspect, person.mouthRatio, mouthMotion = 0.01f, sustained = false)
    }
}
