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
    private const val SILENCE_RMS = 0.005
    private const val COPY_MATCH_FRACTION = 0.98
    private const val QUANTIZATION_STEP = 2.0 / 32768.0

    fun areIndependent(first: FloatArray, second: FloatArray): Boolean? {
        val matched = matchingSampleFraction(first, second) ?: return null
        return matched < COPY_MATCH_FRACTION
    }

    /**
     * 게인을 맞춘 뒤 2 LSB 안으로 겹치는 샘플 비율.
     * 무음이면 null. 하드웨어가 같은 샘플을 두 채널에 복사하면 1에 가깝다.
     * 두 마이크가 같은 목소리를 듣는 높은 상관은 여기 포함되지 않는다.
     */
    fun matchingSampleFraction(first: FloatArray, second: FloatArray): Double? {
        val count = minOf(first.size, second.size)
        if (count < 32) return null
        var energyA = 0.0
        var energyB = 0.0
        var dot = 0.0
        for (index in 0 until count) {
            val sampleA = first[index].toDouble()
            val sampleB = second[index].toDouble()
            energyA += sampleA * sampleA
            energyB += sampleB * sampleB
            dot += sampleA * sampleB
        }
        val rmsA = sqrt(energyA / count)
        val rmsB = sqrt(energyB / count)
        if (rmsA < SILENCE_RMS && rmsB < SILENCE_RMS) return null
        if (energyA < 1e-12) return 1.0
        val gain = dot / energyA
        var matched = 0
        for (index in 0 until count) {
            val error = second[index] - gain * first[index]
            if (abs(error) <= QUANTIZATION_STEP) matched += 1
        }
        return matched.toDouble() / count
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
