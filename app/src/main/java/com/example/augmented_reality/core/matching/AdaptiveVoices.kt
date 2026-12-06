package com.example.augmented_reality.core.matching

import com.example.augmented_reality.core.audio.SpeakerScores
import java.util.ArrayDeque

/**
 * 대화 중에 한 얼굴만 분명히 말한 구간을 그 얼굴의 목소리로 쌓는다.
 * 표본이 늘수록 평균 벡터가 안정되고, 이후 판단에서 그 얼굴의 비중이 커진다.
 * 세션 메모리에만 둔다.
 */
class AdaptiveVoices {
    private class Slot(val trackId: Long) {
        val vectors = ArrayDeque<FloatArray>()
        var mean: FloatArray = FloatArray(0)
    }

    private val slots = LinkedHashMap<Long, Slot>()

    fun observe(trackId: Long, embedding: FloatArray) {
        if (embedding.isEmpty()) return
        val slot = slots.getOrPut(trackId) { Slot(trackId) }
        if (slot.vectors.size >= 3 && SpeakerScores.cosine(embedding, slot.mean) < 0.35f) return
        slot.vectors.addLast(embedding.copyOf())
        while (slot.vectors.size > 8) slot.vectors.removeFirst()
        slot.mean = VoiceJudge.mean(slot.vectors.toList())
    }

    fun usable(): Boolean = slots.values.any { it.vectors.size >= 2 }

    fun strongest(): Int = slots.values.maxOfOrNull { it.vectors.size } ?: 0

    fun count(trackId: Long): Int = slots[trackId]?.vectors?.size ?: 0

    fun score(embedding: FloatArray): Map<Long, Float> {
        if (embedding.isEmpty()) return emptyMap()
        return slots.mapNotNull { (trackId, slot) ->
            if (slot.mean.isEmpty() || slot.vectors.size < 2) null
            else trackId to SpeakerScores.cosine(embedding, slot.mean)
        }.toMap()
    }

    fun clear() {
        slots.clear()
    }

    fun debug(): String {
        if (slots.isEmpty()) return "-"
        return slots.entries.joinToString(" ") { (trackId, slot) -> "#${trackId}x${slot.vectors.size}" }
    }
}
