package com.example.augmented_reality.core.matching

import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.domain.model.SpeakerMatch
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.SubtitleAnchor
import com.example.augmented_reality.domain.model.ViewGeometry

class SubtitlePresenter(
    private val finalTtlMs: Long = 6_000L,
    private val followLerp: Float = 0.45f,
) {
    private val items = LinkedHashMap<Long, Item>()

    fun onSpeech(
        segment: SpeechSegment,
        match: SpeakerMatch,
        faces: List<FaceTrack>,
        geometry: ViewGeometry,
        now: Long,
    ) {
        if (segment.recognizedText.isBlank() || !geometry.isValid) return
        val speakerFace = faces.firstOrNull { it.trackId == match.trackId && it.isTracking && it.screenCenterX != null && it.screenCenterY != null }
        val useSpeaker = match.matchingStatus == MatchingStatus.MATCHED && speakerFace != null
        val targetX = if (useSpeaker) speakerFace!!.screenCenterX!! else geometry.viewWidth / 2f
        val targetY = if (useSpeaker) speakerFace!!.screenBox?.top ?: speakerFace.screenCenterY!! else geometry.viewHeight * 0.82f
        val existing = items[segment.speechId]
        if (existing == null) {
            items[segment.speechId] = Item(
                speechId = segment.speechId,
                text = segment.recognizedText,
                trackId = if (useSpeaker) speakerFace!!.trackId else null,
                isGlobal = !useSpeaker,
                isFinal = segment.isFinal,
                screenX = targetX,
                screenY = targetY,
                targetX = targetX,
                targetY = targetY,
                updatedAt = now,
                status = if (useSpeaker) MatchingStatus.MATCHED else match.matchingStatus,
                contentVerified = useSpeaker && match.contentVerified,
            )
        } else {
            if (existing.isFinal && !segment.isFinal) return
            val changed = existing.text != segment.recognizedText || existing.isFinal != segment.isFinal
            existing.text = segment.recognizedText
            val wasGlobal = existing.isGlobal; val wasTrack = existing.trackId
            existing.trackId = if (useSpeaker) speakerFace!!.trackId else null
            existing.isGlobal = !useSpeaker
            existing.isFinal = segment.isFinal
            existing.targetX = targetX
            existing.targetY = targetY
            if (changed) existing.updatedAt = now
            existing.status = if (useSpeaker) MatchingStatus.MATCHED else match.matchingStatus
            existing.contentVerified = useSpeaker && match.contentVerified
            if (existing.isGlobal != wasGlobal || existing.trackId != wasTrack) {
                existing.screenX = targetX; existing.screenY = targetY
            } else stepTowardTarget(existing)
        }
        trimHistory()
    }

    fun onFaces(faces: List<FaceTrack>, now: Long) {
        for (item in items.values) {
            val trackId = item.trackId ?: continue
            val face = faces.firstOrNull { it.trackId == trackId && it.isTracking && it.screenCenterX != null }
            if (face == null) {
                item.trackId = null; item.isGlobal = true; item.contentVerified = false; item.status = MatchingStatus.NO_FACE
                continue
            }
            item.targetX = face.screenCenterX ?: item.targetX
            item.targetY = face.screenBox?.top ?: face.screenCenterY ?: item.targetY
            // Tracking does not extend the text lifetime.
            stepTowardTarget(item)
        }
    }

    fun snapshot(now: Long): List<SubtitleAnchor> {
        val expired = items.values.filter { now - it.updatedAt > (if (it.isFinal) finalTtlMs else 6_000L) }.map { it.speechId }
        expired.forEach { items.remove(it) }
        return items.values.map { item ->
            SubtitleAnchor(
                trackId = item.trackId,
                text = item.text,
                screenX = item.screenX,
                screenY = item.screenY,
                timestamp = item.updatedAt,
                visibility = 1f,
                speechId = item.speechId,
                isFinal = item.isFinal,
                isGlobal = item.isGlobal,
                status = item.status,
                contentVerified = item.contentVerified,
            )
        }
    }

    fun clear() {
        items.clear()
    }

    private fun trimHistory() {
        // Bound memory without deleting another speaker on every new partial.
        while (items.size > 12) items.remove(items.keys.first())
    }

    private fun stepTowardTarget(item: Item) {
        item.screenX += (item.targetX - item.screenX) * followLerp
        item.screenY += (item.targetY - item.screenY) * followLerp
    }

    private class Item(
        val speechId: Long,
        var text: String,
        var trackId: Long?,
        var isGlobal: Boolean,
        var isFinal: Boolean,
        var screenX: Float,
        var screenY: Float,
        var targetX: Float,
        var targetY: Float,
        var updatedAt: Long,
        var status: MatchingStatus,
        var contentVerified: Boolean,
    )
}
