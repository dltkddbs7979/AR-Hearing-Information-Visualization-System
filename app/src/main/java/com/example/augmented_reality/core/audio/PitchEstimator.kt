package com.example.augmented_reality.core.audio

import kotlin.math.abs

object PitchEstimator {
    fun medianHz(samples: FloatArray, sampleRate: Int): Float? {
        if (sampleRate < 8_000 || samples.size < sampleRate / 5) return null
        val window = 640
        val hop = 320
        if (samples.size < window) return hz(samples, sampleRate)
        val voiced = ArrayList<Float>()
        var start = 0
        while (start + window <= samples.size) {
            val frame = samples.copyOfRange(start, start + window)
            hz(frame, sampleRate)?.let { voiced += it }
            start += hop
        }
        if (voiced.size < 3) return null
        voiced.sort()
        return voiced[voiced.size / 2]
    }

    fun hz(frame: FloatArray, sampleRate: Int): Float? {
        if (frame.size < 320 || sampleRate < 8_000) return null
        var mean = 0.0
        for (sample in frame) mean += sample
        mean /= frame.size
        val centered = FloatArray(frame.size)
        var energy = 0.0
        for (index in frame.indices) {
            val value = (frame[index] - mean).toFloat()
            centered[index] = value
            energy += value * value
        }
        if (energy / frame.size < 0.0008) return null
        val minLag = sampleRate / 400
        val maxLag = minOf(sampleRate / 70, frame.size - 2)
        if (maxLag <= minLag) return null
        var bestLag = -1
        var best = 0.0
        for (lag in minLag..maxLag) {
            var sum = 0.0
            var count = 0
            var index = 0
            while (index + lag < centered.size) {
                sum += centered[index] * centered[index + lag]
                count += 1
                index += 1
            }
            if (count == 0) continue
            val correlation = sum / count
            if (correlation > best) {
                best = correlation
                bestLag = lag
            }
        }
        if (bestLag <= 0 || best < energy / frame.size * 0.35) return null
        val refined = refineLag(centered, bestLag, minLag, maxLag)
        return sampleRate.toFloat() / refined
    }

    private fun refineLag(frame: FloatArray, lag: Int, minLag: Int, maxLag: Int): Float {
        if (lag <= minLag || lag >= maxLag) return lag.toFloat()
        val previous = correlation(frame, lag - 1)
        val current = correlation(frame, lag)
        val next = correlation(frame, lag + 1)
        val denominator = previous - 2.0 * current + next
        if (abs(denominator) < 1e-6) return lag.toFloat()
        val shift = (0.5 * (previous - next) / denominator).coerceIn(-0.5, 0.5)
        return lag + shift.toFloat()
    }

    private fun correlation(frame: FloatArray, lag: Int): Double {
        var sum = 0.0
        var count = 0
        var index = 0
        while (index + lag < frame.size) {
            sum += frame[index] * frame[index + lag]
            count += 1
            index += 1
        }
        if (count == 0) return 0.0
        return sum / count
    }
}
