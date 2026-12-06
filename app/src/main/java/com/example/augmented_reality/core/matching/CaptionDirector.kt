package com.example.augmented_reality.core.matching

import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.SyllableStamp
import com.example.augmented_reality.domain.model.TimedMouthSample

data class PlacedCaption(
    val utteranceId: Long,
    val sessionId: String,
    val trackId: Long?,
    val text: String,
    val isFinal: Boolean,
    val audioSpeakerId: String?,
    val confidence: Float,
    val status: MatchingStatus,
)

/**
 * 자막 소유자는 결과가 도착한 시각의 입이 아니라, 그 음성이 녹음된 구간의 입으로 고정한다.
 * 스트리밍 응답에 화자 번호가 없으면 그 구간 입 기록만 쓰고, 번호가 있으면 세션 안에서만 얼굴과 잇는다.
 */
class CaptionDirector(
    private val timing: CaptionTiming = CaptionTiming(),
) {
    private var nextId = 1L
    private val utterances = LinkedHashMap<Long, Owned>()
    private val mappings = HashMap<String, FaceMap>()
    var mappingFailures: Int = 0
        private set
    var switchCount: Int = 0
        private set

    fun reset() {
        utterances.clear()
        mappings.clear()
        mappingFailures = 0
        switchCount = 0
    }

    fun accept(
        segment: SpeechSegment,
        lips: List<TimedMouthSample>,
        voice: VoiceHint? = null,
        mode: SpeakerJudgeMode = SpeakerJudgeMode.LIP,
    ): List<PlacedCaption> {
        if (segment.recognizedText.isBlank()) return emptyList()
        val existing = find(segment)
        if (existing != null) {
            if (existing.isFinal && !segment.isFinal) return emptyList()
            if (existing.text == segment.recognizedText && existing.isFinal == segment.isFinal) {
                return listOf(existing.toCaption())
            }
            existing.text = segment.recognizedText
            existing.isFinal = existing.isFinal || segment.isFinal
            existing.updatedAt = segment.endTimestamp
            return listOf(existing.toCaption())
        }
        val pieces = voicePieces(segment, voice, mode) ?: divide(segment, lips)
        if (pieces.isEmpty()) {
            mappingFailures += 1
            return listOf(store(segment, trackId = null, confidence = 0f, status = MatchingStatus.AMBIGUOUS))
        }
        return pieces.map { piece ->
            store(segment, piece.trackId, piece.confidence, piece.status, piece.text, piece.speakerLabel)
        }
    }

    fun debugLine(): String {
        val links = mappings.entries.joinToString(" ") { (key, map) ->
            "$key->${map.trackId} c=${"%.2f".format(map.confidence)} n=${map.evidence}"
        }
        return "utterances=${utterances.size} maps=${links.ifBlank { "-" }} fail=$mappingFailures switches=$switchCount"
    }

    private fun store(
        segment: SpeechSegment,
        trackId: Long?,
        confidence: Float,
        status: MatchingStatus,
        text: String = segment.recognizedText,
        speakerLabel: String? = segment.audioSpeakerId,
    ): PlacedCaption {
        val id = nextId++
        val owned = Owned(
            utteranceId = id,
            sessionId = segment.sessionId,
            trackId = trackId,
            text = text,
            isFinal = segment.isFinal,
            audioSpeakerId = speakerLabel,
            confidence = confidence,
            status = status,
            audioStart = segment.startTimestamp,
            audioEnd = segment.endTimestamp,
            updatedAt = segment.endTimestamp,
        )
        utterances[id] = owned
        if (utterances.size > 24) {
            val oldest = utterances.keys.firstOrNull()
            if (oldest != null) utterances.remove(oldest)
        }
        return owned.toCaption()
    }

    private fun find(segment: SpeechSegment): Owned? {
        val start = segment.startTimestamp
        val end = segment.endTimestamp.coerceAtLeast(start)
        return utterances.values.lastOrNull { owned ->
            owned.sessionId == segment.sessionId &&
                owned.audioSpeakerId == segment.audioSpeakerId &&
                overlaps(owned.audioStart, owned.audioEnd, start, end)
        }
    }

    private fun voicePieces(segment: SpeechSegment, voice: VoiceHint?, mode: SpeakerJudgeMode): List<Piece>? {
        if (mode == SpeakerJudgeMode.LIP || voice == null || !voice.ran) return null
        if (voice.overlap || voice.shortUtterance) return null
        val trackId = voice.trackId ?: return null
        return listOf(
            Piece(trackId, voice.confidence, MatchingStatus.MATCHED, segment.recognizedText, segment.audioSpeakerId),
        )
    }

    private fun divide(segment: SpeechSegment, lips: List<TimedMouthSample>): List<Piece> {
        val label = segment.audioSpeakerId?.takeIf { it.isNotBlank() }
        val sessionKey = if (label == null) null else "${segment.sessionId}|$label"
        val known = sessionKey?.let { mappings[it] }?.takeIf { it.confidence >= timing.minMappingConfidence && it.evidence >= timing.minMappingEvidence }
        if (known != null) {
            noteEvidence(sessionKey, known.trackId, lipsAgree = dominant(lips, windowStart(segment), windowEnd(segment))?.trackId == known.trackId)
            return listOf(Piece(known.trackId, known.confidence, MatchingStatus.MATCHED, segment.recognizedText, label))
        }
        val start = windowStart(segment)
        val end = windowEnd(segment)
        if (segment.speechTimed && end - start >= 700L && segment.syllables.size >= 2) {
            val mid = start + (end - start) / 2
            val early = dominant(lips, start, mid)
            val late = dominant(lips, mid, end)
            if (early != null && late != null && early.trackId != late.trackId) {
                val groups = segment.syllables.groupBy { syllable ->
                    val at = (syllable.startMs + syllable.endMs) / 2
                    if (at < mid) early.trackId else late.trackId
                }
                if (groups.size >= 2) {
                    switchCount += 1
                    return groups.map { (track, stamps) ->
                        val text = stamps.joinToString("") { it.text }.trim()
                        remember(sessionKey, track)
                        Piece(track, 0.8f, MatchingStatus.MATCHED, text, label)
                    }.filter { it.text.isNotBlank() }
                }
            }
        }
        val winner = dominant(lips, start, end) ?: anyMouth(lips, start, end) ?: return emptyList()
        remember(sessionKey, winner.trackId)
        return listOf(Piece(winner.trackId, winner.confidence, MatchingStatus.MATCHED, segment.recognizedText, label))
    }

    private fun windowStart(segment: SpeechSegment): Long = segment.startTimestamp

    private fun windowEnd(segment: SpeechSegment): Long {
        val end = segment.endTimestamp.coerceAtLeast(segment.startTimestamp)
        if (segment.speechTimed) return end
        return minOf(end, segment.startTimestamp + timing.ownerSliceMs)
    }

    private fun dominant(lips: List<TimedMouthSample>, from: Long, to: Long): Winner? {
        if (to < from) return null
        val totals = HashMap<Long, Float>()
        val first = HashMap<Long, Long>()
        val last = HashMap<Long, Long>()
        for (sample in lips) {
            if (sample.timestamp !in from..to) continue
            if (sample.motion < timing.minMotion || sample.quality < timing.minQuality) continue
            totals[sample.trackId] = (totals[sample.trackId] ?: 0f) + sample.motion
            first.putIfAbsent(sample.trackId, sample.timestamp)
            last[sample.trackId] = sample.timestamp
        }
        val ordered = totals.entries.sortedByDescending { it.value }
        val best = ordered.firstOrNull() ?: return null
        val second = ordered.getOrNull(1)?.value ?: 0f
        if (second > 0f && second >= best.value * 0.85f) return null
        val span = (last[best.key] ?: from) - (first[best.key] ?: to)
        if (to - from >= timing.switchHoldMs && span < timing.switchHoldMs) return null
        val confidence = best.value / (best.value + second).coerceAtLeast(0.01f)
        return Winner(best.key, confidence.coerceIn(0f, 1f))
    }

    private fun anyMouth(lips: List<TimedMouthSample>, from: Long, to: Long): Winner? {
        val widenedFrom = from - 600L
        val widenedTo = to + 200L
        val totals = HashMap<Long, Float>()
        for (sample in lips) {
            if (sample.timestamp !in widenedFrom..widenedTo) continue
            totals[sample.trackId] = (totals[sample.trackId] ?: 0f) + sample.motion
        }
        val best = totals.entries.maxByOrNull { it.value } ?: return null
        return Winner(best.key, 0.45f)
    }

    private fun remember(sessionKey: String?, trackId: Long) {
        if (sessionKey == null) return
        noteEvidence(sessionKey, trackId, lipsAgree = true)
    }

    private fun noteEvidence(sessionKey: String, trackId: Long, lipsAgree: Boolean) {
        val current = mappings[sessionKey]
        if (current == null) {
            mappings[sessionKey] = FaceMap(trackId, 0.55f, 1, 0)
            return
        }
        if (current.trackId == trackId && lipsAgree) {
            current.evidence += 1
            current.confidence = (current.confidence + 0.12f).coerceAtMost(1f)
            current.mismatches = 0
            return
        }
        if (current.confidence >= timing.minMappingConfidence && current.evidence >= timing.minMappingEvidence) {
            current.mismatches += 1
            if (current.mismatches >= timing.mismatchBeforeReverify) {
                mappings[sessionKey] = FaceMap(trackId, 0.55f, 1, 0)
                switchCount += 1
            }
            return
        }
        mappings[sessionKey] = FaceMap(trackId, 0.55f, 1, 0)
    }

    private fun overlaps(a0: Long, a1: Long, b0: Long, b1: Long): Boolean {
        val start = maxOf(a0, b0)
        val end = minOf(a1, b1)
        if (end < start) return false
        val short = minOf(a1 - a0, b1 - b0).coerceAtLeast(1L)
        return end - start >= short / 2
    }

    private class Owned(
        val utteranceId: Long,
        val sessionId: String,
        val trackId: Long?,
        var text: String,
        var isFinal: Boolean,
        val audioSpeakerId: String?,
        val confidence: Float,
        val status: MatchingStatus,
        val audioStart: Long,
        val audioEnd: Long,
        var updatedAt: Long,
    ) {
        fun toCaption() = PlacedCaption(
            utteranceId = utteranceId,
            sessionId = sessionId,
            trackId = trackId,
            text = text,
            isFinal = isFinal,
            audioSpeakerId = audioSpeakerId,
            confidence = confidence,
            status = status,
        )
    }

    private class FaceMap(
        var trackId: Long,
        var confidence: Float,
        var evidence: Int,
        var mismatches: Int,
    )

    private data class Winner(val trackId: Long, val confidence: Float)

    private data class Piece(
        val trackId: Long?,
        val confidence: Float,
        val status: MatchingStatus,
        val text: String,
        val speakerLabel: String?,
    )
}

internal fun syllableText(stamps: List<SyllableStamp>): String = stamps.joinToString("") { it.text }
