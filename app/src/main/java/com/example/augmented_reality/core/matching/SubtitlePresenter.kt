package com.example.augmented_reality.core.matching

import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.domain.model.SpeakerMatch
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.SubtitleAnchor
import com.example.augmented_reality.domain.model.ViewGeometry

class SubtitlePresenter(
    var finalTtlMs: Long = 5_000L,
    private val followLerp: Float = 0.45f,
) {
    private val items = LinkedHashMap<Long, Item>()
    private var lastHeadX = Float.NaN
    private var lastHeadY = Float.NaN

    /** 같은 얼굴의 네모는 그대로 두고, 그 문장만 확정한다. */
    fun freeze(speechId: Long, now: Long) {
        val item = items.values.firstOrNull { it.speechId == speechId } ?: return
        item.isFinal = true
        item.updatedAt = now
    }

    fun onSpeech(
        segment: SpeechSegment,
        match: SpeakerMatch,
        faces: List<FaceTrack>,
        geometry: ViewGeometry,
        now: Long,
    ) {
        if (segment.recognizedText.isBlank() || !geometry.isValid) return
        val speakerFace = faces.firstOrNull { it.trackId == match.trackId && it.screenCenterX != null }
            ?: faces.filter { it.screenCenterX != null }.maxByOrNull { it.mouthMotionScore }
        val headX = speakerFace?.screenCenterX
        val headY = speakerFace?.screenBox?.top ?: speakerFace?.screenCenterY
        if (headX != null && headY != null) {
            lastHeadX = headX
            lastHeadY = headY
        }
        val targetX = headX ?: lastHeadX.takeIf { !it.isNaN() } ?: geometry.viewWidth / 2f
        val targetY = headY ?: lastHeadY.takeIf { !it.isNaN() } ?: geometry.viewHeight * 0.28f
        val sameSpeech = items.values.firstOrNull { it.speechId == segment.speechId }
        if (sameSpeech != null) {
            write(sameSpeech, segment, now, move = false)
            follow(sameSpeech, sameSpeech.trackId, faces)
            return
        }
        val trackId = speakerFace?.trackId ?: match.trackId
        val key = trackId ?: UNASSIGNED
        val existing = items[key]
        if (existing == null) {
            items[key] = Item(
                speechId = segment.speechId,
                text = segment.recognizedText.trim(),
                trackId = trackId,
                isGlobal = false,
                isFinal = segment.isFinal,
                screenX = targetX,
                screenY = targetY,
                targetX = targetX,
                targetY = targetY,
                updatedAt = now,
                status = if (speakerFace != null) MatchingStatus.MATCHED else match.matchingStatus,
                lastSeen = now,
            )
        } else {
            val gap = now - existing.updatedAt
            existing.speechId = segment.speechId
            existing.text = joinCaption(existing.text, segment.recognizedText, gap)
            existing.isFinal = segment.isFinal || existing.isFinal
            existing.updatedAt = now
            existing.lastSeen = now
            existing.isGlobal = false
            existing.status = if (speakerFace != null) MatchingStatus.MATCHED else existing.status
            existing.targetX = targetX
            existing.targetY = targetY
            stepTowardTarget(existing)
        }
    }

    private fun write(item: Item, segment: SpeechSegment, now: Long, move: Boolean) {
        val gap = now - item.updatedAt
        item.text = joinCaption(item.text, segment.recognizedText, gap)
        item.isFinal = segment.isFinal || item.isFinal
        item.updatedAt = now
        item.lastSeen = now
        if (move) item.speechId = segment.speechId
    }

    private fun follow(item: Item, trackId: Long?, faces: List<FaceTrack>) {
        val face = faces.firstOrNull { it.trackId == trackId && it.screenCenterX != null } ?: return
        item.targetX = face.screenCenterX ?: item.targetX
        item.targetY = face.screenBox?.top ?: face.screenCenterY ?: item.targetY
        stepTowardTarget(item)
    }

    fun onFaces(faces: List<FaceTrack>, now: Long) {
        for (item in items.values) {
            val trackId = item.trackId ?: continue
            val face = faces.firstOrNull { it.trackId == trackId && it.screenCenterX != null }
            if (face != null) {
                item.missingSince = 0L
                if (item.parked) {
                    item.parked = false
                    item.isGlobal = false
                }
                item.targetX = face.screenCenterX ?: item.targetX
                item.targetY = face.screenBox?.top ?: face.screenCenterY ?: item.targetY
                item.updatedAt = if (item.isFinal) item.updatedAt else now
                stepTowardTarget(item)
            } else if (item.missingSince == 0L) {
                item.missingSince = now
            }
        }
    }

    fun snapshot(now: Long): List<SubtitleAnchor> {
        val expired = items.filter { (_, item) -> item.isFinal && now - item.updatedAt > holdFor(item.text) }.keys
        expired.toList().forEach { items.remove(it) }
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
                borderArgb = borderFor(item.trackId),
            )
        }
    }

    fun clear() {
        items.clear()
    }

    private fun holdFor(text: String): Long {
        val readingMs = text.length * 180L
        return maxOf(finalTtlMs, readingMs).coerceAtMost(maxOf(finalTtlMs, 8_000L))
    }

    private fun borderFor(trackId: Long?): Int = when {
        trackId == null -> 0
        trackId % 2L == 0L -> 0xFF7EC8FF.toInt()
        else -> 0xFFFFC14D.toInt()
    }

    private fun stepTowardTarget(item: Item) {
        item.screenX += (item.targetX - item.screenX) * followLerp
        item.screenY += (item.targetY - item.screenY) * followLerp
    }

    private class Item(
        var speechId: Long,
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
        var lastSeen: Long = updatedAt,
        var missingSince: Long = 0L,
        var parked: Boolean = false,
    )

    private companion object {
        const val UNASSIGNED = Long.MIN_VALUE
    }
}

internal fun joinCaption(current: String, incoming: String, gapMs: Long): String {
    val prev = current.trim()
    val next = incoming.trim()
    if (next.isEmpty()) return prev
    if (prev.isEmpty() || next == prev) return next
    if (next.startsWith(prev)) return next
    if (prev.startsWith(next) || prev.endsWith(next)) return prev
    val sentenceDone = (prev.lastOrNull() in SENTENCE_END.toSet()) || gapMs >= 1_500L || prev.length >= 42
    if (sentenceDone) return next
    val glue = when {
        prev.last().isWhitespace() || next.first().isWhitespace() -> ""
        prev.any { it.isWhitespace() } || next.any { it.isWhitespace() } -> " "
        else -> ""
    }
    return prev + glue + next
}

private val SENTENCE_END = charArrayOf('.', '?', '!', '…', '。')
