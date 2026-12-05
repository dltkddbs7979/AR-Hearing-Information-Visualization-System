package com.example.augmented_reality.core.vision

import com.example.augmented_reality.core.util.Hungarian
import com.example.augmented_reality.domain.model.BoundingBox
import com.example.augmented_reality.domain.model.Detection
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.TrackState
import kotlin.math.hypot

class FaceTracker(
    private val lostHoldMs: Long = 900L,
    private val smoothing: Float = 0.55f,
    private val maxTracks: Int = 8,
) {
    private var nextId = 1L
    private val tracks = mutableListOf<TrackedFace>()

    fun reset() {
        tracks.clear()
        nextId = 1L
    }

    fun update(
        detections: List<Detection>,
        timestampMs: Long,
        imageWidth: Int,
        imageHeight: Int,
    ): List<FaceTrack> {
        val limited = detections
            .sortedByDescending { it.box.area }
            .take(maxTracks)
        val distanceLimit = 0.22f * hypot(imageWidth.toFloat(), imageHeight.toFloat()).coerceAtLeast(1f)
        val matchedTracks = BooleanArray(tracks.size)
        val matchedDetections = BooleanArray(limited.size)

        for (detectionIndex in limited.indices) {
            val sourceId = limited[detectionIndex].sourceTrackingId ?: continue
            val trackIndex = tracks.indexOfFirst { it.sourceTrackingId == sourceId && !matchedTracks[tracks.indexOf(it)] }
            if (trackIndex >= 0) {
                applyDetection(tracks[trackIndex], limited[detectionIndex], timestampMs)
                matchedTracks[trackIndex] = true
                matchedDetections[detectionIndex] = true
            }
        }

        val remainingTrackIndexes = tracks.indices.filter { !matchedTracks[it] }
        val remainingDetectionIndexes = limited.indices.filter { !matchedDetections[it] }
        if (remainingTrackIndexes.isNotEmpty() && remainingDetectionIndexes.isNotEmpty()) {
            val cost = Array(remainingTrackIndexes.size) { row ->
                DoubleArray(remainingDetectionIndexes.size) { col ->
                    pairCost(
                        tracks[remainingTrackIndexes[row]].box,
                        limited[remainingDetectionIndexes[col]].box,
                        distanceLimit,
                    )
                }
            }
            val assignment = Hungarian.assign(cost, rejectAbove = REJECT_COST)
            assignment.forEachIndexed { row, col ->
                if (col < 0) return@forEachIndexed
                val trackIndex = remainingTrackIndexes[row]
                val detectionIndex = remainingDetectionIndexes[col]
                applyDetection(tracks[trackIndex], limited[detectionIndex], timestampMs)
                matchedTracks[trackIndex] = true
                matchedDetections[detectionIndex] = true
            }
        }

        for (detectionIndex in limited.indices) {
            if (matchedDetections[detectionIndex]) continue
            val detection = limited[detectionIndex]
            tracks += TrackedFace(
                id = nextId++,
                box = detection.box,
                sourceTrackingId = detection.sourceTrackingId,
                confidence = detection.confidence,
                hitCount = 1,
                lastSeenMs = timestampMs,
                state = TrackState.ACTIVE,
            ).also { applyMouth(it, detection) }
        }

        for (index in tracks.lastIndex downTo 0) {
            if (index >= matchedTracks.size || matchedTracks[index]) continue
            val track = tracks[index]
            if (timestampMs - track.lastSeenMs > lostHoldMs) {
                tracks.removeAt(index)
            } else {
                track.state = TrackState.TEMPORARILY_LOST
            }
        }

        return tracks.map { it.toFaceTrack() }
    }

    private fun applyDetection(track: TrackedFace, detection: Detection, timestampMs: Long) {
        track.box = track.box.lerp(detection.box, smoothing)
        track.sourceTrackingId = detection.sourceTrackingId ?: track.sourceTrackingId
        track.confidence = detection.confidence
        track.hitCount += 1
        track.lastSeenMs = timestampMs
        track.state = TrackState.ACTIVE
        applyMouth(track, detection)
    }

    private fun applyMouth(track: TrackedFace, detection: Detection) {
        val openness = detection.mouthOpenness
        if (openness == null) {
            track.mouthPointCount = 0
            return
        }
        track.mouthOpenness = openness
        track.mouthWidthPx = detection.mouthWidthPx
        track.mouthPointCount = detection.mouthPointCount
        track.mar = detection.mar
        track.jawOpen = detection.jawOpen
    }

    private fun pairCost(trackBox: BoundingBox, detectionBox: BoundingBox, distanceLimit: Float): Double {
        val overlap = trackBox.iou(detectionBox).toDouble()
        val distance = trackBox.centerDistance(detectionBox)
        if (overlap < 0.05 && distance > distanceLimit) return IMPOSSIBLE_COST
        val normalizedDistance = (distance / distanceLimit).coerceIn(0f, 1f).toDouble()
        return 0.65 * (1.0 - overlap) + 0.35 * normalizedDistance
    }

    private class TrackedFace(
        val id: Long,
        var box: BoundingBox,
        var sourceTrackingId: Int?,
        var confidence: Float,
        var hitCount: Int,
        var lastSeenMs: Long,
        var state: TrackState,
        var mouthOpenness: Float = 0f,
        var mouthWidthPx: Float = 0f,
        var mouthPointCount: Int = 0,
        var mar: Float = 0f,
        var jawOpen: Float = -1f,
    ) {
        fun toFaceTrack(): FaceTrack {
            val active = state == TrackState.ACTIVE
            return FaceTrack(
                trackId = id,
                boundingBox = box,
                centerX = box.centerX,
                centerY = box.centerY,
                timestamp = lastSeenMs,
                trackingConfidence = if (active) confidence else confidence * 0.6f,
                isTracking = active,
                state = state,
                hitCount = hitCount,
                sourceTrackingId = sourceTrackingId,
                mouthOpenness = mouthOpenness,
                mouthWidthPx = mouthWidthPx,
                mouthPointCount = mouthPointCount,
                mar = mar,
                jawOpen = jawOpen,
            )
        }
    }

    companion object {
        private const val IMPOSSIBLE_COST = 10.0
        private const val REJECT_COST = 2.0
    }
}
