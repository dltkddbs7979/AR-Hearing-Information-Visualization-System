package com.example.augmented_reality.core.vision

import com.example.augmented_reality.domain.model.ActiveSpeakerConfig
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.TimedMouthSample
import com.example.augmented_reality.domain.model.TrackState
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

class MouthMotionTracker(
    private val config: ActiveSpeakerConfig,
) {
    private val lock = Any()
    private val states = HashMap<Long, TrackMotion>()
    private val history = ArrayDeque<TimedMouthSample>()

    fun reset() {
        synchronized(lock) {
            states.clear()
            history.clear()
        }
    }

    fun annotate(faces: List<FaceTrack>, now: Long): List<FaceTrack> = synchronized(lock) {
        val seen = HashSet<Long>(faces.size)
        val annotated = faces.map { face ->
            seen += face.trackId
            val state = states.getOrPut(face.trackId) { TrackMotion() }
            val quality = qualityOf(face)
            if (face.state == TrackState.ACTIVE && face.mouthPointCount >= 6) {
                step(state, face, now)
            } else {
                state.smoothedMotion *= 0.8f
                state.aboveSince = null
            }
            val sustained = state.aboveSince != null && now - state.aboveSince!! >= config.minSustainedMs
            if (face.state == TrackState.ACTIVE) {
                history.addLast(
                    TimedMouthSample(
                        trackId = face.trackId,
                        timestamp = now,
                        motion = state.smoothedMotion,
                        quality = quality,
                        sustained = sustained && quality >= config.minMouthQuality,
                    ),
                )
            }
            face.copy(
                mouthMotionScore = state.smoothedMotion,
                mouthQuality = quality,
                mouthSustained = sustained && quality >= config.minMouthQuality,
            )
        }
        val staleTracks = states.keys.filter { it !in seen }
        staleTracks.forEach { states.remove(it) }
        trim(now)
        annotated
    }

    fun recent(sinceMs: Long): List<TimedMouthSample> = synchronized(lock) {
        history.filter { it.timestamp >= sinceMs }
    }

    fun qualityOf(face: FaceTrack): Float {
        val height = face.boundingBox.height
        if (height < config.minFaceHeightPx || face.mouthWidthPx < config.minMouthWidthPx || face.mouthPointCount < 6) {
            return 0f
        }
        val faceScore = (height / config.referenceFaceHeightPx).coerceIn(0f, 1f)
        val mouthScore = (face.mouthWidthPx / config.referenceMouthWidthPx).coerceIn(0f, 1f)
        val contourScore = (face.mouthPointCount / 16f).coerceIn(0f, 1f)
        return min(faceScore, min(mouthScore, contourScore))
    }

    private fun step(state: TrackMotion, face: FaceTrack, now: Long) {
        if (!state.initialized) {
            state.openness = face.mouthOpenness
            state.smoothedMotion = 0f
            state.lastX = face.centerX
            state.lastY = face.centerY
            state.lastTimestamp = now
            state.aboveSince = null
            state.initialized = true
            return
        }
        val faceSize = face.boundingBox.height.coerceAtLeast(1f)
        val shift = hypot(face.centerX - state.lastX, face.centerY - state.lastY) / faceSize
        val delta = abs(face.mouthOpenness - state.openness)
        val gated = if (shift > config.headMotionShiftRatio) delta * 0.25f else delta
        state.steps.addLast(Step(now, gated))
        val cutoff = now - WINDOW_MS
        while (state.steps.size > 1 && state.steps.first().time < cutoff) {
            state.steps.removeFirst()
        }
        var sum = 0f
        for (step in state.steps) sum += step.delta
        val windowed = sum / state.steps.size
        val alpha = config.motionSmoothing
        state.smoothedMotion += alpha * (windowed - state.smoothedMotion)
        state.openness = face.mouthOpenness
        state.lastX = face.centerX
        state.lastY = face.centerY
        state.lastTimestamp = now
        if (state.smoothedMotion >= config.minMotion) {
            if (state.aboveSince == null) state.aboveSince = now
        } else {
            state.aboveSince = null
        }
    }

    private fun trim(now: Long) {
        val cutoff = now - config.lipArchiveMs.coerceAtLeast(config.historyMs)
        while (history.isNotEmpty() && history.first().timestamp < cutoff) {
            history.removeFirst()
        }
    }

    private class TrackMotion(
        var openness: Float = 0f,
        var smoothedMotion: Float = 0f,
        var aboveSince: Long? = null,
        var lastX: Float = 0f,
        var lastY: Float = 0f,
        var lastTimestamp: Long = 0L,
        var initialized: Boolean = false,
        val steps: ArrayDeque<Step> = ArrayDeque(),
    )

    private class Step(val time: Long, val delta: Float)

    private companion object {
        const val WINDOW_MS = 350L
    }
}
