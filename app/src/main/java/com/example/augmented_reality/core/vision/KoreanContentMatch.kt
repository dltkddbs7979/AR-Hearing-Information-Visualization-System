package com.example.augmented_reality.core.vision

import java.text.Normalizer
import kotlin.math.exp

/** Closed vocabulary matching. Unlisted text cannot be verified by this model. */
object KoreanContentMatch {
    fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)
        .filter { it.isLetterOrDigit() }.lowercase()
    fun labelIndex(text: String, labels: List<String>): Int? {
        val target = normalize(text)
        if (target.isEmpty() || target.none { it in '\uac00'..'\ud7a3' }) return null
        return labels.indices.filter { normalize(labels[it]) == target }.singleOrNull()
    }
    data class Prediction(val id: Long, val label: String, val targetScore: Float, val topScore: Float, val topMatches: Boolean)
    fun prediction(id: Long, logits: FloatArray, labels: List<String>, target: Int): Prediction? {
        if (logits.size != labels.size || target !in logits.indices || logits.any { !it.isFinite() }) return null
        val best = logits.indices.maxByOrNull { logits[it] } ?: return null
        val max = logits[best]
        val sum = logits.sumOf { exp((it-max).toDouble()) }
        if (sum <= 0 || !sum.isFinite()) return null
        return Prediction(id, labels[best], (exp((logits[target]-max).toDouble())/sum).toFloat(), (1.0/sum).toFloat(), best == target)
    }
    fun choose(predictions: List<Prediction>, expectedIds: Set<Long>, minScore: Float = .75f, minGap: Float = .25f): Prediction? {
        if (expectedIds.isEmpty() || predictions.map { it.id }.toSet() != expectedIds || predictions.size != expectedIds.size) return null
        val sorted = predictions.sortedByDescending { it.targetScore }
        val best = sorted.first()
        if (!best.topMatches || best.targetScore < minScore) return null
        if (sorted.size > 1 && best.targetScore - sorted[1].targetScore < minGap) return null
        return best
    }
}

/** Time-based selection with a real coverage requirement; no arbitrary padded zero frames. */
object ClipWindow {
    fun indices(times: List<Long>, start: Long, end: Long, frames: Int = 30): IntArray? {
        if (frames < 2 || end-start !in 850L..2300L || times.size < 15 || times.zipWithNext().any { it.second <= it.first }) return null
        val eligible = times.indices.filter { times[it] in (start-120)..(end+120) }
        if (eligible.size < 15 || times[eligible.first()] > start+160 || times[eligible.last()] < end-160) return null
        if (eligible.zipWithNext().any { times[it.second]-times[it.first] > 180 }) return null
        val out = IntArray(frames) { i ->
            val t = start + (end-start)*i/(frames-1)
            eligible.minByOrNull { kotlin.math.abs(times[it]-t) }!!
        }
        return out.takeIf { it.toSet().size >= 15 }
    }
}
