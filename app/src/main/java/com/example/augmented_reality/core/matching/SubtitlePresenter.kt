package com.example.augmented_reality.core.matching

import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.domain.model.SpeakerMatch
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.SubtitleAnchor
import com.example.augmented_reality.domain.model.ViewGeometry

class SubtitlePresenter(
    private val finalTtlMs: Long = 4_000L,
    private val followLerp: Float = 0.45f,
) {
    private val items = LinkedHashMap<Long, Item>()
    private var frozenSerial = -1L

    /** 진행 중인 자막을 그 자리에 최종본으로 남기고, 같은 발화의 다음 단어는 새 자막으로 받는다. */
    fun freeze(speechId: Long, now: Long) {
        val item = items.remove(speechId) ?: return
        val frozenId = frozenSerial--
        items[frozenId] = Item(
            speechId = frozenId,
            text = item.text,
            trackId = item.trackId,
            isGlobal = item.isGlobal,
            isFinal = true,
            screenX = item.screenX,
            screenY = item.screenY,
            targetX = item.targetX,
            targetY = item.targetY,
            updatedAt = now,
            status = item.status,
        )
    }

    fun onSpeech(
        segment: SpeechSegment,
        match: SpeakerMatch,
        faces: List<FaceTrack>,
        geometry: ViewGeometry,
        now: Long,
    ) {
        if (segment.recognizedText.isBlank() || !geometry.isValid) return
        dropAbandonedPartials(segment.speechId)
        val speakerFace = faces.firstOrNull { it.trackId == match.trackId && it.screenCenterX != null }
        val useSpeaker = match.matchingStatus == MatchingStatus.MATCHED && speakerFace != null
        val targetX = if (useSpeaker) speakerFace.screenCenterX!! else geometry.viewWidth / 2f
        val targetY = if (useSpeaker) speakerFace.screenBox?.top ?: speakerFace.screenCenterY!! else geometry.viewHeight * 0.82f
        val existing = items[segment.speechId]
        if (existing == null) {
            items[segment.speechId] = Item(
                speechId = segment.speechId,
                text = segment.recognizedText,
                trackId = if (useSpeaker) speakerFace.trackId else null,
                isGlobal = !useSpeaker,
                isFinal = segment.isFinal,
                screenX = targetX,
                screenY = targetY,
                targetX = targetX,
                targetY = targetY,
                updatedAt = now,
                status = if (useSpeaker) MatchingStatus.MATCHED else match.matchingStatus,
            )
        } else {
            val attachNow = useSpeaker && (existing.isGlobal || existing.trackId != speakerFace.trackId)
            existing.text = segment.recognizedText
            existing.trackId = if (useSpeaker) speakerFace.trackId else null
            existing.isGlobal = !useSpeaker
            existing.isFinal = segment.isFinal
            existing.targetX = targetX
            existing.targetY = targetY
            existing.updatedAt = now
            existing.status = if (useSpeaker) MatchingStatus.MATCHED else match.matchingStatus
            if (attachNow) {
                existing.screenX = targetX
                existing.screenY = targetY
            } else {
                stepTowardTarget(existing)
            }
        }
        trimOldFinals()
    }

    fun onFaces(faces: List<FaceTrack>, now: Long) {
        for (item in items.values) {
            val trackId = item.trackId ?: continue
            val face = faces.firstOrNull { it.trackId == trackId && it.screenCenterX != null } ?: continue
            item.targetX = face.screenCenterX ?: item.targetX
            item.targetY = face.screenBox?.top ?: face.screenCenterY ?: item.targetY
            item.updatedAt = if (item.isFinal) item.updatedAt else now
            stepTowardTarget(item)
        }
    }

    fun snapshot(now: Long): List<SubtitleAnchor> {
        val expired = items.values.filter { it.isFinal && now - it.updatedAt > finalTtlMs }.map { it.speechId }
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
            )
        }
    }

    fun clear() {
        items.clear()
    }

    private fun dropAbandonedPartials(newSpeechId: Long) {
        val stale = items.values.filter { !it.isFinal && it.speechId != newSpeechId }.map { it.speechId }
        stale.forEach { items.remove(it) }
    }

    private fun trimOldFinals() {
        val finals = items.values.filter { it.isFinal }
        if (finals.size <= 3) return
        finals.sortedBy { it.updatedAt }
            .take(finals.size - 3)
            .forEach { items.remove(it.speechId) }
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
    )
}
