package com.example.augmented_reality

import com.example.augmented_reality.core.matching.ActiveSpeakerMatcher
import com.example.augmented_reality.core.matching.immediateTalker
import com.example.augmented_reality.core.matching.VisualMatchRequest
import com.example.augmented_reality.core.matching.VoiceActivityWindow
import com.example.augmented_reality.core.matching.VoiceWindowSnapshot
import com.example.augmented_reality.core.vision.MouthGeometry
import com.example.augmented_reality.core.vision.MouthMotionTracker
import com.example.augmented_reality.core.vision.MouthPoint
import com.example.augmented_reality.domain.model.ActiveSpeakerConfig
import com.example.augmented_reality.domain.model.BoundingBox
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.SubtitleMode
import com.example.augmented_reality.domain.model.TimedMouthSample
import com.example.augmented_reality.domain.model.TrackState
import com.example.augmented_reality.domain.model.VoiceInterval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveSpeakerTest {
    private val config = ActiveSpeakerConfig()
    private val matcher = ActiveSpeakerMatcher(config)

    @Test
    fun aMovingMouthGetsTheCaptionBeforeTheScoreWindowFills() {
        val quiet = face(1).copy(mouthMotionScore = 0.01f, mouthSustained = false)
        val talking = face(2).copy(mouthMotionScore = 0.06f, mouthSustained = false)
        assertEquals(2L, immediateTalker(listOf(quiet, talking)))
    }

    @Test
    fun twoMovingMouthsAreNotClaimedEarly() {
        val left = face(1).copy(mouthMotionScore = 0.1f)
        val right = face(2).copy(mouthMotionScore = 0.09f)
        assertNull(immediateTalker(listOf(left, right)))
    }

    @Test
    fun oneTalkingFaceIsAnchored() {
        val match = matcher.match(request(samples = talkingSamples(trackId = 1L)))
        assertEquals(MatchingStatus.MATCHED, match.matchingStatus)
        assertEquals(1L, match.trackId)
        assertTrue(match.matchingConfidence >= config.minAcceptScore)
    }

    @Test
    fun twoSimilarTalkersStayGlobal() {
        val match = matcher.match(
            request(
                faces = listOf(face(1), face(2)),
                samples = talkingSamples(1L) + talkingSamples(2L),
            ),
        )
        assertEquals(MatchingStatus.AMBIGUOUS, match.matchingStatus)
        assertNull(match.trackId)
    }

    @Test
    fun mouthMotionWithoutVoiceStaysGlobal() {
        val match = matcher.match(
            request(
                samples = talkingSamples(1L),
                voice = VoiceWindowSnapshot(
                    intervals = listOf(VoiceInterval(8_000L, 8_400L)),
                    observed = true,
                ),
            ),
        )
        assertEquals(MatchingStatus.VOICE_INACTIVE, match.matchingStatus)
        assertNull(match.trackId)
    }

    @Test
    fun singleFaceWithWeakMouthStillAnchors() {
        val match = matcher.match(
            request(
                faces = listOf(face(1, quality = 0.85f)),
                samples = silentSamples(1L).map { it.copy(quality = 0.85f) },
            ),
        )
        assertEquals(MatchingStatus.MATCHED, match.matchingStatus)
        assertEquals(1L, match.trackId)
        assertTrue(match.matchingConfidence >= config.minAcceptScore)
    }

    @Test
    fun smallMouthIsRejected() {
        val match = matcher.match(
            request(
                faces = listOf(face(1, height = 20f, quality = 0.1f, mouthWidth = 4f)),
                samples = talkingSamples(1L, quality = 0.1f),
            ),
        )
        assertEquals(MatchingStatus.MOUTH_REJECTED, match.matchingStatus)
        assertNull(match.trackId)
    }

    @Test
    fun noFaceStaysGlobal() {
        val match = matcher.match(request(faces = emptyList(), samples = emptyList()))
        assertEquals(MatchingStatus.NO_FACE, match.matchingStatus)
    }

    @Test
    fun partialUpdatesKeepTheSameTrackUntilTheOtherFaceLeads() {
        val first = matcher.match(request(samples = talkingSamples(1L) + silentSamples(2L), faces = listOf(face(1), face(2))))
        assertEquals(1L, first.trackId)
        val early = matcher.match(
            request(
                now = 1_900L,
                faces = listOf(face(1), face(2)),
                samples = silentSamples(1L) + talkingSamples(2L),
            ),
        )
        assertEquals(1L, early.trackId)
        val later = matcher.match(
            request(
                now = 2_600L,
                faces = listOf(face(1), face(2)),
                samples = silentSamples(1L) + talkingSamples(2L),
            ),
        )
        assertEquals(MatchingStatus.MATCHED, later.matchingStatus)
        assertEquals(2L, later.trackId)
    }

    @Test
    fun nextUtteranceCanMoveToTheOtherFace() {
        val first = matcher.match(request(speechId = 1L, samples = talkingSamples(1L)))
        assertEquals(1L, first.trackId)
        val second = matcher.match(
            request(
                speechId = 2L,
                start = 3_000L,
                end = 3_800L,
                now = 3_800L,
                faces = listOf(face(1), face(2)),
                samples = talkingSamples(2L, start = 3_000L) + silentSamples(1L, start = 3_000L),
            ),
        )
        assertEquals(2L, second.trackId)
    }

    @Test
    fun lipDistanceBecomesOpenness() {
        val upper = List(5) { MouthPoint(10f + it * 8f, 40f) }
        val lower = List(5) { MouthPoint(10f + it * 8f, 52f) }
        val measured = MouthGeometry.measure(upper, lower)!!
        assertEquals(12f / 32f, measured.openness, 0.001f)
        assertEquals(32f, measured.widthPx, 0.001f)
    }

    @Test
    fun repeatedOpeningBecomesSustainedMotion() {
        val tracker = MouthMotionTracker(config)
        var faces = emptyList<FaceTrack>()
        val openings = floatArrayOf(0.05f, 0.28f, 0.06f, 0.30f, 0.05f, 0.27f)
        openings.forEachIndexed { index, openness ->
            faces = tracker.annotate(listOf(rawFace(openness, index * 120L)), (index * 120L))
        }
        assertTrue(faces.first().mouthSustained)
        assertTrue(faces.first().mouthMotionScore >= config.minMotion)
    }

    @Test
    fun aHeldExpressionDoesNotStaySustained() {
        val tracker = MouthMotionTracker(config)
        val openings = FloatArray(12) { index -> if (index == 0) 0.05f else 0.32f }
        var faces = emptyList<FaceTrack>()
        openings.forEachIndexed { index, openness ->
            faces = tracker.annotate(listOf(rawFace(openness, index * 120L)), index * 120L)
        }
        assertTrue(!faces.first().mouthSustained)
    }

    @Test
    fun aSentenceThatChangesSpeakerIsNotGivenToEitherFace() {
        val samples = List(6) { index ->
            TimedMouthSample(
                trackId = if (index < 3) 1L else 2L,
                timestamp = 1_000L + index * 200L,
                motion = 0.24f,
                quality = 0.8f,
                sustained = true,
            )
        }
        val decision = matcher.match(
            request(
                start = 1_000L,
                end = 2_200L,
                now = 2_200L,
                faces = listOf(face(1), face(2)),
                samples = samples,
            ),
        )
        assertEquals(MatchingStatus.AMBIGUOUS, decision.matchingStatus)
        assertNull(decision.trackId)
    }

    @Test
    fun mediapipeLipRatioIgnoresFaceSize() {
        val narrow = lipPoints(width = 40f, gap = 8f)
        val wide = lipPoints(width = 80f, gap = 16f)
        val small = MouthGeometry.mediapipeMar(narrow)!!
        val large = MouthGeometry.mediapipeMar(wide)!!
        assertEquals(small.openness, large.openness, 0.001f)
        assertTrue(MouthGeometry.openness(small.openness, jawOpen = 0.4f) > small.openness * 0.4f)
    }

    @Test
    fun headShiftSuppressesMouthDelta() {
        val tracker = MouthMotionTracker(config)
        tracker.annotate(listOf(rawFace(0.05f, 0L, centerX = 40f)), 0L)
        val jerked = tracker.annotate(listOf(rawFace(0.40f, 120L, centerX = 80f)), 120L)
        val still = MouthMotionTracker(config)
        still.annotate(listOf(rawFace(0.05f, 0L, centerX = 40f)), 0L)
        val talking = still.annotate(listOf(rawFace(0.40f, 120L, centerX = 42f)), 120L)
        assertTrue(jerked.first().mouthMotionScore < talking.first().mouthMotionScore)
    }

    @Test
    fun voiceWindowUsesRecognizerActivity() {
        val window = VoiceActivityWindow()
        window.onVoice(active = true, timestamp = 1_000L)
        val during = window.snapshot(1_600L)
        assertEquals(1, during.intervals.size)
        assertEquals(1_000L, during.intervals.first().startMs)
        window.onVoice(active = false, timestamp = 1_800L)
        val after = window.snapshot(2_000L)
        assertEquals(1_800L, after.intervals.first().endMs)
    }

    private fun request(
        speechId: Long = 1L,
        start: Long = 1_000L,
        end: Long = 1_800L,
        now: Long = 1_800L,
        faces: List<FaceTrack> = listOf(face(1)),
        samples: List<TimedMouthSample> = talkingSamples(1L),
        voice: VoiceWindowSnapshot = VoiceWindowSnapshot(
            intervals = listOf(VoiceInterval(start, end)),
            observed = true,
        ),
    ) = VisualMatchRequest(
        speech = SpeechSegment(
            speechId = speechId,
            recognizedText = "안녕하세요",
            startTimestamp = start,
            endTimestamp = end,
            recognitionConfidence = 0.8f,
            isFinal = false,
            confidenceKnown = false,
        ),
        faces = faces,
        mouthSamples = samples,
        voice = voice,
        coordinateValid = true,
        subtitleMode = SubtitleMode.SPEAKER_ANCHORED,
        now = now,
    )

    private fun talkingSamples(
        trackId: Long,
        start: Long = 1_000L,
        quality: Float = 0.8f,
    ): List<TimedMouthSample> {
        return List(6) { index ->
            TimedMouthSample(
                trackId = trackId,
                timestamp = start + index * 120L,
                motion = 0.2f,
                quality = quality,
                sustained = true,
            )
        }
    }

    private fun silentSamples(trackId: Long, start: Long = 1_000L): List<TimedMouthSample> {
        return List(6) { index ->
            TimedMouthSample(
                trackId = trackId,
                timestamp = start + index * 120L,
                motion = 0.01f,
                quality = 0.8f,
                sustained = false,
            )
        }
    }

    private fun face(
        id: Long,
        height: Float = 100f,
        quality: Float = 0.8f,
        mouthWidth: Float = 30f,
    ) = FaceTrack(
        trackId = id,
        boundingBox = BoundingBox(0f, 0f, 80f, height),
        centerX = 40f,
        centerY = height / 2f,
        timestamp = 1_500L,
        trackingConfidence = 0.9f,
        isTracking = true,
        state = TrackState.ACTIVE,
        hitCount = 8,
        screenCenterX = 100f,
        screenCenterY = 80f,
        mouthWidthPx = mouthWidth,
        mouthPointCount = 16,
        mouthQuality = quality,
        mouthMotionScore = 0.2f,
        mouthSustained = true,
    )

    private fun rawFace(openness: Float, timestamp: Long, centerX: Float = 40f) = FaceTrack(
        trackId = 1L,
        boundingBox = BoundingBox(centerX - 40f, 0f, centerX + 40f, 100f),
        centerX = centerX,
        centerY = 50f,
        timestamp = timestamp,
        trackingConfidence = 0.9f,
        isTracking = true,
        mouthOpenness = openness,
        mouthWidthPx = 30f,
        mouthPointCount = 16,
    )

    private fun lipPoints(width: Float, gap: Float): List<MouthPoint> {
        val points = MutableList(468) { MouthPoint(0f, 0f) }
        val left = 100f
        val right = left + width
        val midX = (left + right) / 2f
        val upper = 40f
        points[78] = MouthPoint(left, upper)
        points[308] = MouthPoint(right, upper)
        points[13] = MouthPoint(midX, upper)
        points[14] = MouthPoint(midX, upper + gap)
        points[82] = MouthPoint(midX - 4f, upper)
        points[87] = MouthPoint(midX - 4f, upper + gap)
        points[312] = MouthPoint(midX + 4f, upper)
        points[317] = MouthPoint(midX + 4f, upper + gap)
        return points
    }
}
