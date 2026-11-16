package com.example.augmented_reality.core.audio

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

data class GccPhatResult(
    val azimuthDegrees: Double,
    val timeDelaySeconds: Double,
    val confidence: Double,
    val valid: Boolean,
)

/**
 * 두 마이크 신호의 GCC-PHAT 시간차와, 가정한 마이크 간격으로 계산한 방위각.
 * 채널 0을 왼쪽, 채널 1을 오른쪽으로 둔다. 양수 방위각은 오른쪽이다.
 * 실제 스마트폰의 마이크 순서와 간격이 이 가정과 다르면 각도는 참고값이다.
 */
class GccPhatEstimator {
    fun estimateDirection(
        first: FloatArray,
        second: FloatArray,
        sampleRate: Int,
        micDistanceMeters: Double,
        speedOfSound: Double = SPEED_OF_SOUND,
    ): GccPhatResult {
        if (first.isEmpty() || second.isEmpty() || sampleRate <= 0 || micDistanceMeters <= 0.0) {
            return GccPhatResult(0.0, 0.0, 0.0, false)
        }
        val left = preprocess(first, sampleRate)
        val right = preprocess(second, sampleRate)
        if (rms(left) < SILENCE_RMS || rms(right) < SILENCE_RMS) {
            return GccPhatResult(0.0, 0.0, 0.0, false)
        }
        val correlation = calculateCrossCorrelation(left, right)
        val maxLag = physicalMaxLag(sampleRate, micDistanceMeters, speedOfSound)
        val delay = calculateTimeDelay(correlation, sampleRate, maxLag)
        val azimuth = -calculateAzimuth(delay, micDistanceMeters, speedOfSound)
        val peakLag = Math.round(delay * sampleRate).toInt()
        val confidence = calculateConfidence(correlation, peakLag)
        return GccPhatResult(
            azimuthDegrees = azimuth,
            timeDelaySeconds = delay,
            confidence = confidence,
            valid = confidence >= MIN_CONFIDENCE && !azimuth.isNaN(),
        )
    }

    fun calculateCrossCorrelation(first: FloatArray, second: FloatArray): FloatArray {
        val size = nextPowerOfTwo(max(first.size, second.size) * 2)
        val realA = DoubleArray(size)
        val imagA = DoubleArray(size)
        val realB = DoubleArray(size)
        val imagB = DoubleArray(size)
        for (index in first.indices) realA[index] = first[index].toDouble()
        for (index in second.indices) realB[index] = second[index].toDouble()
        transform(realA, imagA, inverse = false)
        transform(realB, imagB, inverse = false)
        val crossReal = DoubleArray(size)
        val crossImag = DoubleArray(size)
        val magnitude = DoubleArray(size)
        var peakMagnitude = 0.0
        for (bin in 0 until size) {
            crossReal[bin] = realA[bin] * realB[bin] + imagA[bin] * imagB[bin]
            crossImag[bin] = imagA[bin] * realB[bin] - realA[bin] * imagB[bin]
            magnitude[bin] = hypot(crossReal[bin], crossImag[bin])
            if (magnitude[bin] > peakMagnitude) peakMagnitude = magnitude[bin]
        }
        val noiseFloor = peakMagnitude * PHAT_RELATIVE_FLOOR
        for (bin in 0 until size) {
            if (magnitude[bin] < noiseFloor) {
                realA[bin] = 0.0
                imagA[bin] = 0.0
            } else {
                realA[bin] = crossReal[bin] / magnitude[bin]
                imagA[bin] = crossImag[bin] / magnitude[bin]
            }
        }
        transform(realA, imagA, inverse = true)
        return FloatArray(size) { realA[it].toFloat() }
    }

    fun calculateTimeDelay(
        correlation: FloatArray,
        sampleRate: Int,
        maxLagSamples: Int? = null,
    ): Double {
        if (correlation.isEmpty() || sampleRate <= 0) return 0.0
        val size = correlation.size
        val limit = (maxLagSamples ?: (size / 2 - 1)).coerceIn(1, size / 2 - 1)
        var bestLag = 0
        var bestValue = Double.NEGATIVE_INFINITY
        for (lag in -limit..limit) {
            val value = correlation[circularIndex(lag, size)].toDouble()
            if (value > bestValue) {
                bestValue = value
                bestLag = lag
            }
        }
        val refined = parabolicLag(correlation, bestLag)
        return refined / sampleRate
    }

    fun calculateAzimuth(
        timeDelaySeconds: Double,
        micDistanceMeters: Double,
        speedOfSound: Double = SPEED_OF_SOUND,
    ): Double {
        if (micDistanceMeters <= 0.0) return Double.NaN
        val sine = (timeDelaySeconds * speedOfSound / micDistanceMeters).coerceIn(-1.0, 1.0)
        return Math.toDegrees(asin(sine))
    }

    fun calculateConfidence(correlation: FloatArray, peakLag: Int): Double {
        if (correlation.isEmpty()) return 0.0
        val size = correlation.size
        val peak = correlation[circularIndex(peakLag, size)].toDouble()
        if (peak <= 0.0) return 0.0
        var second = 0.0
        val limit = size / 2 - 1
        for (lag in -limit..limit) {
            if (kotlin.math.abs(lag - peakLag) <= 2) continue
            second = max(second, correlation[circularIndex(lag, size)].toDouble())
        }
        return ((peak - second) / (kotlin.math.abs(peak) + PHAT_EPSILON)).coerceIn(0.0, 1.0)
    }

    private fun preprocess(input: FloatArray, sampleRate: Int): FloatArray {
        var mean = 0.0
        for (sample in input) mean += sample
        mean /= input.size
        val centered = FloatArray(input.size) { (input[it] - mean).toFloat() }
        val filtered = highPass(centered, sampleRate, HIGH_PASS_HZ)
        return applyHann(filtered)
    }

    private fun highPass(input: FloatArray, sampleRate: Int, cutoffHz: Double): FloatArray {
        val rc = 1.0 / (2.0 * PI * cutoffHz)
        val dt = 1.0 / sampleRate
        val alpha = (rc / (rc + dt)).toFloat()
        val output = FloatArray(input.size)
        if (input.isEmpty()) return output
        output[0] = input[0]
        for (index in 1 until input.size) {
            output[index] = alpha * (output[index - 1] + input[index] - input[index - 1])
        }
        return output
    }

    private fun applyHann(input: FloatArray): FloatArray {
        if (input.size <= 1) return input
        return FloatArray(input.size) { index ->
            val window = 0.5 - 0.5 * cos(2.0 * PI * index / (input.size - 1))
            (input[index] * window).toFloat()
        }
    }

    private fun physicalMaxLag(sampleRate: Int, micDistanceMeters: Double, speedOfSound: Double): Int {
        val maxDelay = micDistanceMeters / speedOfSound
        return ceil(maxDelay * sampleRate).toInt().coerceAtLeast(1) + 1
    }

    private fun parabolicLag(correlation: FloatArray, lag: Int): Double {
        val size = correlation.size
        val previous = correlation[circularIndex(lag - 1, size)].toDouble()
        val current = correlation[circularIndex(lag, size)].toDouble()
        val next = correlation[circularIndex(lag + 1, size)].toDouble()
        val denominator = previous - 2.0 * current + next
        if (kotlin.math.abs(denominator) < 1e-12) return lag.toDouble()
        val delta = (0.5 * (previous - next) / denominator).coerceIn(-1.0, 1.0)
        return lag + delta
    }

    private fun circularIndex(lag: Int, size: Int): Int {
        val mod = lag % size
        return if (mod < 0) mod + size else mod
    }

    private fun rms(signal: FloatArray): Double {
        var energy = 0.0
        for (sample in signal) energy += sample * sample
        return sqrt(energy / signal.size.coerceAtLeast(1))
    }

    private fun nextPowerOfTwo(value: Int): Int {
        var size = 1
        while (size < value) size = size shl 1
        return size
    }

    private fun transform(real: DoubleArray, imag: DoubleArray, inverse: Boolean) {
        val size = real.size
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val swapReal = real[i]
                real[i] = real[j]
                real[j] = swapReal
                val swapImag = imag[i]
                imag[i] = imag[j]
                imag[j] = swapImag
            }
        }
        var length = 2
        while (length <= size) {
            val angle = 2.0 * PI / length * if (inverse) 1.0 else -1.0
            val stepReal = cos(angle)
            val stepImag = sin(angle)
            var start = 0
            while (start < size) {
                var twiddleReal = 1.0
                var twiddleImag = 0.0
                for (offset in 0 until length / 2) {
                    val evenIndex = start + offset
                    val oddIndex = evenIndex + length / 2
                    val oddReal = real[oddIndex] * twiddleReal - imag[oddIndex] * twiddleImag
                    val oddImag = real[oddIndex] * twiddleImag + imag[oddIndex] * twiddleReal
                    real[oddIndex] = real[evenIndex] - oddReal
                    imag[oddIndex] = imag[evenIndex] - oddImag
                    real[evenIndex] += oddReal
                    imag[evenIndex] += oddImag
                    val nextReal = twiddleReal * stepReal - twiddleImag * stepImag
                    twiddleImag = twiddleReal * stepImag + twiddleImag * stepReal
                    twiddleReal = nextReal
                }
                start += length
            }
            length = length shl 1
        }
        if (inverse) {
            for (index in real.indices) {
                real[index] /= size
                imag[index] /= size
            }
        }
    }

    companion object {
        const val SPEED_OF_SOUND = 343.0
        private const val PHAT_EPSILON = 1e-10
        private const val PHAT_RELATIVE_FLOOR = 0.05
        private const val HIGH_PASS_HZ = 150.0
        private const val SILENCE_RMS = 0.008
        private const val MIN_CONFIDENCE = 0.05
    }
}
