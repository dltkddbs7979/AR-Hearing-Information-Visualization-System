package com.example.augmented_reality.core.matching

import com.example.augmented_reality.core.util.angularDistance
import com.example.augmented_reality.domain.model.AudioDirection
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.domain.model.MatchingWeights
import com.example.augmented_reality.domain.model.SpeakerMatch
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.TrackState
import javax.inject.Inject
import kotlin.math.abs

class SpeakerMatchingEngine @Inject constructor(
    private val weights: MatchingWeights,
) {
    fun match(
        speech: SpeechSegment,
        faces: List<FaceTrack>,
        direction: AudioDirection,
        faceAzimuths: Map<Long, Float>,
        coordinateValid: Boolean,
        forceGlobal: Boolean,
        now: Long,
    ): SpeakerMatch {
        if (forceGlobal) {
            return result(speech, null, 0f, now, MatchingStatus.GLOBAL_MODE)
        }
        if (!coordinateValid) {
            return result(speech, null, 0f, now, MatchingStatus.COORDINATE_INVALID)
        }
        val candidates = faces.filter {
            it.state == TrackState.ACTIVE || it.state == TrackState.TEMPORARILY_LOST
        }
        if (candidates.isEmpty()) {
            return result(speech, null, 0f, now, MatchingStatus.NO_FACE)
        }
        if (!direction.isValid || direction.confidence < weights.minDirectionConfidence) {
            return result(speech, null, direction.confidence, now, MatchingStatus.DIRECTION_UNAVAILABLE)
        }
        val scored = candidates.mapNotNull { face ->
            val azimuth = faceAzimuths[face.trackId] ?: return@mapNotNull null
            val similarity = directionSimilarity(direction.azimuth, azimuth)
            val timing = timingConsistency(speech, face)
            val stability = (face.hitCount / 8f).coerceIn(0f, 1f)
            val score = weights.directionWeight * similarity +
                weights.trackingWeight * face.trackingConfidence.coerceIn(0f, 1f) +
                weights.timingWeight * timing +
                weights.stabilityWeight * stability
            ScoredFace(face.trackId, score)
        }.sortedByDescending { it.score }
        if (scored.isEmpty()) {
            return result(speech, null, 0f, now, MatchingStatus.COORDINATE_INVALID)
        }
        val best = scored.first()
        val second = scored.getOrNull(1)
        if (best.score < weights.minAcceptScore) {
            return result(speech, null, best.score, now, MatchingStatus.LOW_CONFIDENCE)
        }
        if (second != null && best.score - second.score < weights.minScoreGap) {
            return result(speech, null, best.score, now, MatchingStatus.AMBIGUOUS)
        }
        return result(speech, best.trackId, best.score, now, MatchingStatus.MATCHED)
    }

    fun directionSimilarity(audioAzimuth: Float, faceAzimuth: Float): Float {
        val delta = angularDistance(audioAzimuth, faceAzimuth)
        return (1f - delta / 90f).coerceIn(0f, 1f)
    }

    fun timingConsistency(speech: SpeechSegment, face: FaceTrack): Float {
        val windowStart = speech.startTimestamp - 400L
        val windowEnd = speech.endTimestamp + 400L
        if (face.timestamp in windowStart..windowEnd) return 1f
        val distance = minOf(
            abs(face.timestamp - speech.startTimestamp),
            abs(face.timestamp - speech.endTimestamp),
        )
        return (1f - distance.toFloat() / weights.maxTimingGapMs.toFloat()).coerceIn(0f, 1f)
    }

    private fun result(
        speech: SpeechSegment,
        trackId: Long?,
        confidence: Float,
        now: Long,
        status: MatchingStatus,
    ) = SpeakerMatch(
        speechId = speech.speechId,
        trackId = trackId,
        matchingConfidence = confidence.coerceIn(0f, 1f),
        matchingTimestamp = now,
        matchingStatus = status,
    )

    private data class ScoredFace(val trackId: Long, val score: Float)
}
