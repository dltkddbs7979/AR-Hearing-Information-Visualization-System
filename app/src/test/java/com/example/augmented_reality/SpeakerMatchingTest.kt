package com.example.augmented_reality

import com.example.augmented_reality.core.audio.DirectionCapabilityDecider
import com.example.augmented_reality.core.matching.SpeakerMatchingEngine
import com.example.augmented_reality.core.matching.SubtitlePresenter
import com.example.augmented_reality.core.matching.continuedUtterance
import com.example.augmented_reality.domain.model.AudioDirection
import com.example.augmented_reality.domain.model.BoundingBox
import com.example.augmented_reality.domain.model.DirectionCapability
import com.example.augmented_reality.domain.model.EstimationMethod
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.domain.model.MatchingWeights
import com.example.augmented_reality.domain.model.SpeakerMatch
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.TrackState
import com.example.augmented_reality.domain.model.ViewGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerMatchingTest {
    private val engine = SpeakerMatchingEngine(MatchingWeights())

    @Test
    fun selectsTheFaceClosestToTheAzimuth() {
        val match = engine.match(
            speech = speech(),
            faces = listOf(face(1, -80f), face(2, 80f)),
            direction = direction(azimuth = -18f, confidence = 0.8f),
            faceAzimuths = mapOf(1L to -20f, 2L to 20f),
            coordinateValid = true,
            forceGlobal = false,
            now = 1_000L,
        )
        assertEquals(MatchingStatus.MATCHED, match.matchingStatus)
        assertEquals(1L, match.trackId)
        assertTrue(match.matchingConfidence >= MatchingWeights().minAcceptScore)
    }

    @Test
    fun lowDirectionConfidenceStaysGlobal() {
        val match = engine.match(
            speech = speech(),
            faces = listOf(face(1, 0f)),
            direction = direction(azimuth = 0f, confidence = 0.2f),
            faceAzimuths = mapOf(1L to 0f),
            coordinateValid = true,
            forceGlobal = false,
            now = 1_000L,
        )
        assertEquals(MatchingStatus.DIRECTION_UNAVAILABLE, match.matchingStatus)
        assertNull(match.trackId)
    }

    @Test
    fun similarScoresAreAmbiguous() {
        val match = engine.match(
            speech = speech(),
            faces = listOf(face(1, -10f), face(2, 10f)),
            direction = direction(azimuth = 0f, confidence = 0.9f),
            faceAzimuths = mapOf(1L to -1f, 2L to 1f),
            coordinateValid = true,
            forceGlobal = false,
            now = 1_000L,
        )
        assertEquals(MatchingStatus.AMBIGUOUS, match.matchingStatus)
        assertNull(match.trackId)
    }

    @Test
    fun missingFaceAndGlobalModeAreExplicit() {
        val missing = engine.match(
            speech = speech(),
            faces = emptyList(),
            direction = direction(0f, 0.9f),
            faceAzimuths = emptyMap(),
            coordinateValid = true,
            forceGlobal = false,
            now = 1_000L,
        )
        val forced = engine.match(
            speech = speech(),
            faces = listOf(face(1, 0f)),
            direction = direction(0f, 0.9f),
            faceAzimuths = mapOf(1L to 0f),
            coordinateValid = true,
            forceGlobal = true,
            now = 1_000L,
        )
        assertEquals(MatchingStatus.NO_FACE, missing.matchingStatus)
        assertEquals(MatchingStatus.GLOBAL_MODE, forced.matchingStatus)
    }

    @Test
    fun presenterFollowsTrackAndExpiresFinalCaption() {
        val presenter = SubtitlePresenter(finalTtlMs = 1_000L, followLerp = 1f)
        val geometry = ViewGeometry(100, 100, 0, 200f, 400f, mirrored = false)
        val match = engine.match(
            speech = speech(isFinal = true),
            faces = listOf(face(4, 40f, screenX = 50f, screenY = 80f)),
            direction = direction(-5f, 0.9f),
            faceAzimuths = mapOf(4L to -5f),
            coordinateValid = true,
            forceGlobal = false,
            now = 2_000L,
        )
        presenter.onSpeech(
            segment = speech(isFinal = true),
            match = match,
            faces = listOf(face(4, 40f, screenX = 50f, screenY = 80f)),
            geometry = geometry,
            now = 2_000L,
        )
        val shown = presenter.snapshot(2_000L)
        assertEquals(1, shown.size)
        assertEquals(4L, shown.first().trackId)
        presenter.onFaces(listOf(face(4, 70f, screenX = 90f, screenY = 100f)), now = 2_100L)
        assertEquals(90f, presenter.snapshot(2_100L).first().screenX, 0.01f)
        assertTrue(presenter.snapshot(3_200L).isEmpty())
    }

    @Test
    fun wordsGrowInsideOneBoxThenTheNextSentenceReplacesIt() {
        val presenter = SubtitlePresenter(finalTtlMs = 4_000L, followLerp = 1f)
        val geometry = ViewGeometry(100, 100, 0, 200f, 400f, mirrored = false)
        val faces = listOf(face(4, 40f, screenX = 50f, screenY = 80f))
        val first = SpeakerMatch(1L, 4L, 0.8f, 1_000L, MatchingStatus.MATCHED)
        presenter.onSpeech(speech().copy(speechId = 1L, recognizedText = "안녕"), first, faces, geometry, now = 1_000L)
        val second = first.copy(speechId = 2L)
        presenter.onSpeech(speech().copy(speechId = 2L, recognizedText = "하세요"), second, faces, geometry, now = 1_200L)
        assertEquals(listOf("안녕하세요"), presenter.snapshot(1_200L).map { it.text })
        val third = first.copy(speechId = 3L)
        presenter.onSpeech(speech().copy(speechId = 3L, recognizedText = "네"), third, faces, geometry, now = 3_000L)
        val shown = presenter.snapshot(3_000L)
        assertEquals(1, shown.size)
        assertEquals("네", shown.single().text)
    }

    @Test
    fun frozenCaptionKeepsTheSpokenPrefixAndContinuesWithNewWords() {
        val presenter = SubtitlePresenter(finalTtlMs = 4_000L, followLerp = 1f)
        val geometry = ViewGeometry(100, 100, 0, 200f, 400f, mirrored = false)
        val faces = listOf(face(4, 40f, screenX = 50f, screenY = 80f))
        val match = SpeakerMatch(
            speechId = 3L,
            trackId = 4L,
            matchingConfidence = 0.8f,
            matchingTimestamp = 2_000L,
            matchingStatus = MatchingStatus.MATCHED,
        )
        presenter.onSpeech(speech(), match, faces, geometry, now = 2_000L)
        presenter.freeze(3L, now = 2_100L)
        val suffix = continuedUtterance("안녕하세요 다음 문장", "안녕하세요")
        presenter.onSpeech(speech().copy(recognizedText = suffix!!), match, faces, geometry, now = 2_200L)
        val shown = presenter.snapshot(2_200L)
        assertEquals(listOf("안녕하세요 다음 문장"), shown.map { it.text })
        assertEquals(null, continuedUtterance("안녕하세요", "안녕하세요"))
        assertEquals("다른 말", continuedUtterance("다른 말", "안녕하세요"))
    }

    @Test
    fun capabilityDeciderDoesNotInventDirection() {
        assertEquals(
            DirectionCapability.UNSUPPORTED_SINGLE_CHANNEL,
            DirectionCapabilityDecider.decide(openSucceeded = true, channelCount = 1, channelsIndependent = null),
        )
        assertEquals(
            DirectionCapability.UNSUPPORTED_DUPLICATE_CHANNELS,
            DirectionCapabilityDecider.decide(openSucceeded = true, channelCount = 2, channelsIndependent = false),
        )
        assertEquals(
            DirectionCapability.SUPPORTED_MULTI_CHANNEL,
            DirectionCapabilityDecider.decide(openSucceeded = true, channelCount = 2, channelsIndependent = true),
        )
    }

    private fun speech(isFinal: Boolean = false) = SpeechSegment(
        speechId = 3L,
        recognizedText = "안녕하세요",
        startTimestamp = 1_000L,
        endTimestamp = 1_800L,
        recognitionConfidence = 0.8f,
        isFinal = isFinal,
        confidenceKnown = true,
    )

    private fun direction(azimuth: Float, confidence: Float) = AudioDirection(
        azimuth = azimuth,
        confidence = confidence,
        timestamp = 1_500L,
        isValid = true,
        estimationMethod = EstimationMethod.GCC_PHAT,
        geometryAssumed = true,
    )

    private fun face(
        id: Long,
        x: Float,
        screenX: Float? = null,
        screenY: Float? = null,
    ) = FaceTrack(
        trackId = id,
        boundingBox = BoundingBox(x, 10f, x + 40f, 80f),
        centerX = x + 20f,
        centerY = 45f,
        timestamp = 1_500L,
        trackingConfidence = 0.9f,
        isTracking = true,
        state = TrackState.ACTIVE,
        hitCount = 8,
        screenBox = screenX?.let { BoundingBox(it - 20f, (screenY ?: 40f) - 20f, it + 20f, (screenY ?: 40f) + 20f) },
        screenCenterX = screenX,
        screenCenterY = screenY,
    )
}
