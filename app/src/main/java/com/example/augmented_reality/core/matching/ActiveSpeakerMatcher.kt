package com.example.augmented_reality.core.matching

import com.example.augmented_reality.domain.model.ActiveSpeakerConfig
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.domain.model.SpeakerMatch
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.SubtitleMode
import com.example.augmented_reality.domain.model.TimedMouthSample
import com.example.augmented_reality.domain.model.TrackState
import com.example.augmented_reality.domain.model.VoiceInterval
import javax.inject.Inject

data class VisualMatchRequest(
    val speech: SpeechSegment,
    val faces: List<FaceTrack>,
    val mouthSamples: List<TimedMouthSample>,
    val voice: VoiceWindowSnapshot,
    val coordinateValid: Boolean,
    val subtitleMode: SubtitleMode,
    val now: Long,
)

class ActiveSpeakerMatcher @Inject constructor(
    private val config: ActiveSpeakerConfig,
) {
    private var lock: Lock? = null

    fun reset() {
        lock = null
    }

    fun match(request: VisualMatchRequest): SpeakerMatch {
        val speech = request.speech
        val now = request.now
        if (request.subtitleMode == SubtitleMode.GLOBAL) {
            return unmatched(speech, 0f, now, MatchingStatus.GLOBAL_MODE)
        }
        if (!request.coordinateValid) {
            return unmatched(speech, 0f, now, MatchingStatus.COORDINATE_INVALID)
        }
        val faces = request.faces.filter {
            it.state == TrackState.ACTIVE || it.state == TrackState.TEMPORARILY_LOST
        }
        if (request.speech.speechId != lock?.speechId) lock = null
        if (faces.isEmpty()) {
            lock = null
            return unmatched(speech, 0f, now, MatchingStatus.NO_FACE)
        }
        val windows = voiceWindows(speech, request.voice)
        if (windows == null) {
            return holdOr(speech, now, faces, unmatched(speech, 0f, now, MatchingStatus.VOICE_INACTIVE), emptyList())
        }
        val windowStart = speech.startTimestamp - config.timingPadMs
        val windowEnd = speech.endTimestamp + config.timingPadMs
        val eligible = faces.filter { eligible(it) }
        if (eligible.isEmpty()) {
            return holdOr(speech, now, faces, unmatched(speech, 0f, now, MatchingStatus.MOUTH_REJECTED), emptyList())
        }
        val ranked = eligible.map { face ->
            scoreFace(face, request.mouthSamples, windows, windowStart, windowEnd)
        }.sortedByDescending { it.score }
        if (speakersSwitched(request.mouthSamples, windowStart, windowEnd)) {
            lock = null
            return unmatched(speech, ranked.firstOrNull()?.score ?: 0f, now, MatchingStatus.AMBIGUOUS)
        }
        val scored = liftSoloCandidate(ranked)
        return holdOr(speech, now, faces, decideFresh(speech, scored, now), scored)
    }

    private fun voiceWindows(speech: SpeechSegment, voice: VoiceWindowSnapshot): List<VoiceInterval>? {
        val start = speech.startTimestamp - config.timingPadMs
        val end = speech.endTimestamp + config.timingPadMs
        val overlapping = voice.intervals.filter { it.endMs >= start && it.startMs <= end }
        if (overlapping.isNotEmpty()) return overlapping
        if (!voice.observed) {
            return listOf(VoiceInterval(speech.startTimestamp, speech.endTimestamp.coerceAtLeast(speech.startTimestamp)))
        }
        return null
    }

    private fun eligible(face: FaceTrack): Boolean {
        return face.state == TrackState.ACTIVE &&
            face.boundingBox.height >= config.minFaceHeightPx &&
            face.mouthWidthPx >= config.minMouthWidthPx &&
            face.mouthQuality >= config.minMouthQuality
    }

    private fun scoreFace(
        face: FaceTrack,
        mouthSamples: List<TimedMouthSample>,
        windows: List<VoiceInterval>,
        windowStart: Long,
        windowEnd: Long,
    ): ScoredFace {
        val samples = mouthSamples.filter { it.trackId == face.trackId && it.timestamp in windowStart..windowEnd }
        val talking = samples.filter { sample ->
            sample.sustained &&
                sample.motion >= config.minMotion &&
                sample.quality >= config.minMouthQuality &&
                windows.any { sample.timestamp in it.startMs..it.endMs }
        }
        val overlap = if (samples.isEmpty() || talking.size < config.minTalkingSamples) {
            0f
        } else {
            talking.size.toFloat() / samples.size.toFloat()
        }
        val persistence = if (samples.isEmpty()) 0f else samples.count { it.sustained }.toFloat() / samples.size
        val quality = face.mouthQuality.coerceIn(0f, 1f)
        val stability = (face.hitCount / 8f).coerceIn(0f, 1f)
        val score = config.overlapWeight * overlap +
            config.persistenceWeight * persistence +
            config.qualityWeight * quality +
            config.stabilityWeight * stability
        return ScoredFace(face.trackId, score.coerceIn(0f, 1f))
    }

    /**
     * 입을 쓸 수 있는 얼굴이 하나뿐이면 입 움직임이 약해도 그 얼굴이 화자다.
     * 원점수가 품질·안정성만으로 0.27 근처에 머무는 경우를 확정 기준 위로 올린다.
     * 얼굴이 둘 이상이면 원점수를 그대로 두고 간격으로 거절한다.
     */
    private fun liftSoloCandidate(ranked: List<ScoredFace>): List<ScoredFace> {
        val only = ranked.singleOrNull() ?: return ranked
        val lifted = only.score + (1f - only.score) * config.soloConfidenceLift
        return listOf(only.copy(score = lifted.coerceIn(0f, 1f)))
    }

    private fun decideFresh(speech: SpeechSegment, ranked: List<ScoredFace>, now: Long): SpeakerMatch {
        if (ranked.isEmpty()) return unmatched(speech, 0f, now, MatchingStatus.MOUTH_REJECTED)
        val best = ranked.first()
        val second = ranked.getOrNull(1)
        if (best.score < config.minAcceptScore) {
            return unmatched(speech, best.score, now, MatchingStatus.LOW_CONFIDENCE)
        }
        if (second != null && best.score - second.score < config.minScoreGap) {
            return unmatched(speech, best.score, now, MatchingStatus.AMBIGUOUS)
        }
        return matched(speech, best.trackId, best.score, now)
    }

    private fun holdOr(
        speech: SpeechSegment,
        now: Long,
        faces: List<FaceTrack>,
        fresh: SpeakerMatch,
        ranked: List<ScoredFace>,
    ): SpeakerMatch {
        val current = lock
        if (current == null || current.speechId != speech.speechId) {
            if (fresh.matchingStatus == MatchingStatus.MATCHED && fresh.trackId != null) {
                lock = Lock(speech.speechId, fresh.trackId, fresh.matchingConfidence, null, 0L)
            }
            return fresh
        }
        val lockedNow = ranked.firstOrNull { it.trackId == current.trackId }?.score ?: 0f
        val challengerId = fresh.trackId
        val canChallenge = fresh.matchingStatus == MatchingStatus.MATCHED &&
            challengerId != null &&
            challengerId != current.trackId &&
            fresh.matchingConfidence >= lockedNow + config.switchMargin
        lock = if (canChallenge) {
            if (current.challengerId == challengerId && now - current.challengerSince >= config.switchHoldMs) {
                Lock(speech.speechId, challengerId, fresh.matchingConfidence, null, 0L)
            } else {
                current.copy(
                    challengerId = challengerId,
                    challengerSince = if (current.challengerId == challengerId) current.challengerSince else now,
                )
            }
        } else if (fresh.matchingStatus == MatchingStatus.MATCHED && challengerId == current.trackId) {
            current.copy(score = fresh.matchingConfidence, challengerId = null, challengerSince = 0L)
        } else {
            current.copy(challengerId = null, challengerSince = 0L)
        }
        val held = lock ?: current
        if (faces.none { it.trackId == held.trackId }) {
            return unmatched(speech, fresh.matchingConfidence, now, MatchingStatus.NO_FACE)
        }
        if (held.trackId != current.trackId && fresh.matchingStatus == MatchingStatus.MATCHED) {
            return fresh.copy(previousTrackId = current.trackId)
        }
        val shown = if (held.trackId == current.trackId && lockedNow > 0f) lockedNow else held.score
        return matched(speech, held.trackId, shown, now)
    }

    private fun speakersSwitched(
        samples: List<TimedMouthSample>,
        windowStart: Long,
        windowEnd: Long,
    ): Boolean {
        if (windowEnd - windowStart < 700L) return false
        val middle = windowStart + (windowEnd - windowStart) / 2
        val early = dominant(samples, windowStart, middle)
        val late = dominant(samples, middle, windowEnd)
        return early != null && late != null && early != late
    }

    private fun dominant(samples: List<TimedMouthSample>, from: Long, to: Long): Long? {
        val totals = HashMap<Long, Float>()
        for (sample in samples) {
            if (sample.timestamp !in from..to) continue
            if (!sample.sustained || sample.motion < config.minMotion || sample.quality < config.minMouthQuality) continue
            totals[sample.trackId] = (totals[sample.trackId] ?: 0f) + sample.motion
        }
        val ordered = totals.entries.sortedByDescending { it.value }
        val best = ordered.firstOrNull() ?: return null
        val second = ordered.getOrNull(1)?.value ?: 0f
        if (best.value - second < best.value * 0.25f) return null
        return best.key
    }

    private fun matched(speech: SpeechSegment, trackId: Long, score: Float, now: Long) = SpeakerMatch(
        speechId = speech.speechId,
        trackId = trackId,
        matchingConfidence = score.coerceIn(0f, 1f),
        matchingTimestamp = now,
        matchingStatus = MatchingStatus.MATCHED,
    )

    private fun unmatched(speech: SpeechSegment, score: Float, now: Long, status: MatchingStatus) = SpeakerMatch(
        speechId = speech.speechId,
        trackId = null,
        matchingConfidence = score.coerceIn(0f, 1f),
        matchingTimestamp = now,
        matchingStatus = status,
    )

    private data class ScoredFace(val trackId: Long, val score: Float)

    private data class Lock(
        val speechId: Long,
        val trackId: Long,
        val score: Float,
        val challengerId: Long?,
        val challengerSince: Long,
    )
}

/** 입 점수 창이 차지 않아도, 지금 더 움직이는 입에 부분 자막을 바로 붙인다. */
fun immediateTalker(faces: List<FaceTrack>, minMotion: Float = 0.04f): Long? {
    val moving = faces
        .filter { it.state == TrackState.ACTIVE && it.mouthMotionScore >= minMotion && it.mouthQuality >= 0.2f }
        .sortedByDescending { it.mouthMotionScore }
    val best = moving.firstOrNull() ?: return null
    val second = moving.getOrNull(1) ?: return best.trackId
    if (second.mouthMotionScore >= best.mouthMotionScore * 0.85f) return null
    return best.trackId
}
