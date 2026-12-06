package com.example.augmented_reality.core.matching

import com.example.augmented_reality.core.audio.SpeakerScores

enum class SpeakerJudgeMode {
    LIP,
    VOICE,
    FUSION,
}

data class VoiceProfile(
    val speakerId: Long,
    val faceTrackingId: Long,
    val embedding: FloatArray,
)

data class VoiceHint(
    val ran: Boolean,
    val trackId: Long?,
    val confidence: Float,
    val margin: Float,
    val unknown: Boolean,
    val overlap: Boolean,
    val shortUtterance: Boolean,
    val bestScore: Float = 0f,
    val evidence: Int = 0,
    val detail: String = "",
)

/**
 * 등록 목소리는 CAM++ 코사인 점수로 비교한다.
 * 점수가 기준을 넘고 둘의 차이가 충분할 때만 얼굴을 고른다.
 * 짧거나 아직 분석이 없으면 입술 판단에 맡긴다.
 */
object VoiceJudge {
    const val MIN_SCORE = 0.45f
    const val MIN_MARGIN = 0.08f
    const val THIRD_PARTY_MAX = 0.28f

    fun decide(
        mode: SpeakerJudgeMode,
        scores: Map<Long, Float>,
        voicedMs: Long,
        overlap: Boolean,
        minVoicedMs: Long = 800L,
        minScore: Float = MIN_SCORE,
        minMargin: Float = MIN_MARGIN,
    ): VoiceHint {
        if (mode == SpeakerJudgeMode.LIP || scores.isEmpty()) {
            return VoiceHint(false, null, 0f, 0f, unknown = true, overlap = overlap, shortUtterance = true)
        }
        val ranked = scores.entries.sortedByDescending { it.value }
        val best = ranked.first()
        val second = ranked.getOrNull(1)?.value ?: 0f
        val margin = best.value - second
        val short = voicedMs in 1 until minVoicedMs
        val confident = best.value >= minScore && margin >= minMargin && !overlap && !short
        val unknown = !confident
        val detail = ranked.joinToString(" ") { (track, score) ->
            "#$track ${(score * 100).toInt()}%"
        } + " margin=${(margin * 100).toInt()}%"
        return VoiceHint(
            ran = true,
            trackId = if (confident) best.key else null,
            confidence = if (confident) best.value else 0f,
            margin = margin,
            unknown = unknown,
            overlap = overlap,
            shortUtterance = short,
            bestScore = best.value,
            detail = detail,
        )
    }

    fun mean(vectors: List<FloatArray>): FloatArray {
        if (vectors.isEmpty()) return FloatArray(0)
        val width = vectors.first().size
        val sum = FloatArray(width)
        var count = 0
        for (vector in vectors) {
            if (vector.size != width) continue
            for (index in vector.indices) sum[index] += vector[index]
            count += 1
        }
        if (count == 0) return FloatArray(0)
        for (index in sum.indices) sum[index] /= count
        return normalize(sum)
    }

    fun tooSimilar(left: FloatArray, right: FloatArray): Boolean {
        return SpeakerScores.cosine(left, right) >= 0.72f
    }

    private fun normalize(vector: FloatArray): FloatArray {
        var norm = 0f
        for (value in vector) norm += value * value
        norm = kotlin.math.sqrt(norm)
        if (norm < 1e-8f) return vector
        return FloatArray(vector.size) { vector[it] / norm }
    }
}
