package com.example.augmented_reality.core.audio

import com.example.augmented_reality.core.util.circularMean
import com.example.augmented_reality.core.util.lerpAngle
import com.example.augmented_reality.domain.model.AudioDirection
import com.example.augmented_reality.domain.model.DirectionCapability
import com.example.augmented_reality.domain.model.EstimationMethod
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.sqrt

object DirectionCapabilityDecider {
    fun decide(
        openSucceeded: Boolean,
        channelCount: Int,
        channelsIndependent: Boolean?,
    ): DirectionCapability {
        if (!openSucceeded) return DirectionCapability.FAILED
        if (channelCount < 2) return DirectionCapability.UNSUPPORTED_SINGLE_CHANNEL
        if (channelsIndependent == false) return DirectionCapability.UNSUPPORTED_DUPLICATE_CHANNELS
        return DirectionCapability.SUPPORTED_MULTI_CHANNEL
    }
}

object ChannelIndependence {
    fun areIndependent(first: FloatArray, second: FloatArray): Boolean? {
        val count = minOf(first.size, second.size)
        if (count < 32) return null
        var energyA = 0.0
        var energyB = 0.0
        var dot = 0.0
        for (index in 0 until count) {
            val a = first[index].toDouble()
            val b = second[index].toDouble()
            energyA += a * a
            energyB += b * b
            dot += a * b
        }
        val rmsA = sqrt(energyA / count)
        val rmsB = sqrt(energyB / count)
        if (rmsA < 0.005 && rmsB < 0.005) return null
        val denominator = sqrt(energyA * energyB)
        if (denominator < 1e-8) return false
        return abs(dot / denominator) < 0.985
    }
}

class DirectionSmoother(
    private val alpha: Float = 0.4f,
) {
    private var azimuth: Float? = null

    fun smooth(sample: AudioDirection): AudioDirection {
        if (!sample.isValid) return sample
        val previous = azimuth
        val next = if (previous == null) {
            sample.azimuth
        } else {
            val delta = com.example.augmented_reality.core.util.angularDistance(previous, sample.azimuth)
            val responsive = if (delta > 35f && sample.confidence >= 0.55f) 0.75f else alpha
            lerpAngle(previous, sample.azimuth, responsive)
        }
        azimuth = next
        return sample.copy(azimuth = next, rawAzimuth = sample.rawAzimuth)
    }

    fun reset() {
        azimuth = null
    }
}

class DirectionWindow(
    private val horizonMs: Long = 2_500L,
) {
    private val samples = ArrayDeque<AudioDirection>()

    fun add(sample: AudioDirection) {
        samples.addLast(sample)
        val cutoff = sample.timestamp - horizonMs
        while (samples.isNotEmpty() && samples.first().timestamp < cutoff) {
            samples.removeFirst()
        }
    }

    fun aggregate(startMs: Long, endMs: Long): AudioDirection? {
        val paddedStart = startMs - 200L
        val paddedEnd = endMs + 200L
        val selected = samples.filter { it.isValid && it.timestamp in paddedStart..paddedEnd }
        if (selected.isEmpty()) {
            return samples.lastOrNull { it.isValid && kotlin.math.abs(it.timestamp - endMs) <= 500L }
        }
        val mean = circularMean(selected.map { it.azimuth to it.confidence.coerceAtLeast(0.05f) })
        val confidence = selected.map { it.confidence }.average().toFloat() * mean.second
        val latest = selected.last()
        return latest.copy(
            azimuth = mean.first,
            confidence = confidence.coerceIn(0f, 1f),
            timestamp = endMs,
            isValid = confidence > 0.05f,
            estimationMethod = EstimationMethod.GCC_PHAT,
        )
    }

    fun clear() {
        samples.clear()
    }
}
