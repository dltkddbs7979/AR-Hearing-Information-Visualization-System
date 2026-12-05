package com.example.augmented_reality.core.audio

import kotlin.math.sqrt

data class ModelVote(
    val model: String,
    val score: Float,
)

/**
 * 화자 임베딩 코사인 점수.
 * CAM++와 WeSpeaker는 0.45, 짧은 발화에 강한 ERes2NetV2는 0.50을 넘어야 찬성표다.
 * 찬성표가 절반 이상이고 평균이 0.42 이상이며, 어떤 모델도 0.15 아래로 거부하지 않으면 등록 화자다.
 * 그 아래는 미등록(OTHER)이다.
 */
object SpeakerScores {
    const val CAMPPLUS = "campplus"
    const val ERES2NET = "eres2netv2"
    const val WESPEAKER = "wespeaker"

    val labels = mapOf(
        CAMPPLUS to "CAM++",
        ERES2NET to "ERes2NetV2",
        WESPEAKER to "WeSpeaker",
    )

    private val thresholds = mapOf(
        CAMPPLUS to 0.45f,
        ERES2NET to 0.50f,
        WESPEAKER to 0.45f,
    )

    fun cosine(left: FloatArray, right: FloatArray): Float {
        val count = minOf(left.size, right.size)
        if (count == 0) return 0f
        var dot = 0f
        var leftNorm = 0f
        var rightNorm = 0f
        for (index in 0 until count) {
            dot += left[index] * right[index]
            leftNorm += left[index] * left[index]
            rightNorm += right[index] * right[index]
        }
        val denom = sqrt(leftNorm) * sqrt(rightNorm)
        if (denom < 1e-8f) return 0f
        return (dot / denom).coerceIn(-1f, 1f)
    }

    fun votes(sample: Map<String, FloatArray>, saved: Map<String, List<Float>>): List<ModelVote> {
        return sample.mapNotNull { (name, vector) ->
            val stored = saved[name] ?: return@mapNotNull null
            if (stored.isEmpty()) return@mapNotNull null
            ModelVote(name, cosine(vector, stored.toFloatArray()))
        }
    }

    fun mean(votes: List<ModelVote>): Float {
        if (votes.isEmpty()) return 0f
        return votes.sumOf { it.score.toDouble() }.toFloat() / votes.size
    }

    fun accepts(votes: List<ModelVote>): Boolean {
        if (votes.isEmpty()) return false
        val passing = votes.count { vote -> vote.score >= (thresholds[vote.model] ?: 0.5f) }
        val needed = (votes.size + 1) / 2
        return passing >= needed && mean(votes) >= 0.42f && votes.all { it.score >= 0.15f }
    }

    fun detail(votes: List<ModelVote>): String {
        if (votes.isEmpty()) return ""
        return votes.joinToString(" · ") { vote ->
            val label = labels[vote.model] ?: vote.model
            "$label ${(vote.score * 100).toInt()}%"
        }
    }
}
