package com.example.augmented_reality

import com.example.augmented_reality.core.audio.GccPhatEstimator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GccPhatEstimatorTest {
    private val estimator = GccPhatEstimator()

    @Test
    fun crossCorrelationFindsKnownDelay() {
        val sampleRate = 16_000
        val delaySamples = 5
        val (reference, delayed) = delayedNoise(length = 4096, delaySamples = delaySamples, seed = 11)
        val correlation = estimator.calculateCrossCorrelation(reference, delayed)
        val delay = estimator.calculateTimeDelay(correlation, sampleRate, maxLagSamples = 20)
        assertEquals(delaySamples / sampleRate.toDouble(), delay, 0.6 / sampleRate)
    }

    @Test
    fun azimuthMatchesGeometry() {
        val delaySeconds = 0.0001
        val distance = 0.1
        val azimuth = estimator.calculateAzimuth(delaySeconds, distance, 343.0)
        val expected = Math.toDegrees(asin(343.0 * delaySeconds / distance))
        assertEquals(expected, azimuth, 0.01)
    }

    @Test
    fun estimateDirectionUsesTheRealDelay() {
        val sampleRate = 16_000
        val distance = 0.2
        val delaySamples = 4
        val (left, right) = delayedNoise(length = 4096, delaySamples = delaySamples, seed = 19)
        val result = estimator.estimateDirection(left, right, sampleRate, distance, 343.0)
        assertTrue(
            "delay=${result.timeDelaySeconds} conf=${result.confidence} az=${result.azimuthDegrees}",
            result.valid,
        )
        val expectedDelay = delaySamples.toDouble() / sampleRate
        assertEquals(expectedDelay, result.timeDelaySeconds, 1.5 / sampleRate)
        val expectedAzimuth = -Math.toDegrees(asin((expectedDelay * 343.0 / distance).coerceIn(-1.0, 1.0)))
        assertEquals(expectedAzimuth, result.azimuthDegrees, 8.0)
        assertTrue(result.azimuthDegrees < 0.0)
    }

    @Test
    fun cleanDelayIsMoreConfidentThanNoise() {
        val sampleRate = 16_000
        val (toneA, toneB) = delayedNoise(length = 2048, delaySamples = 3, seed = 23)
        val clean = estimator.calculateCrossCorrelation(toneA, toneB)
        val cleanDelay = estimator.calculateTimeDelay(clean, sampleRate, 20)
        val noise = estimator.calculateCrossCorrelation(noise(2048, 1), noise(2048, 2))
        val noiseDelay = estimator.calculateTimeDelay(noise, sampleRate, 20)
        val cleanConfidence = estimator.calculateConfidence(clean, Math.round(cleanDelay * sampleRate).toInt())
        val noiseConfidence = estimator.calculateConfidence(noise, Math.round(noiseDelay * sampleRate).toInt())
        assertTrue(
            "clean=$cleanConfidence noise=$noiseConfidence cleanPeak=${clean.max()} noisePeak=${noise.max()}",
            cleanConfidence > noiseConfidence,
        )
    }

    @Test
    fun identicalSignalsHaveNearZeroDelay() {
        val signal = tone(2048, 16_000, 700.0, 0.0)
        val correlation = estimator.calculateCrossCorrelation(signal, signal)
        val delay = estimator.calculateTimeDelay(correlation, 16_000, 30)
        assertEquals(0.0, delay, 1.0 / 16_000)
    }

    private fun tone(length: Int, sampleRate: Int, frequencyHz: Double, delaySamples: Double): FloatArray {
        return FloatArray(length) { index ->
            val time = (index - delaySamples) / sampleRate
            (0.4 * sin(2.0 * PI * frequencyHz * time)).toFloat()
        }
    }

    private fun delayedNoise(length: Int, delaySamples: Int, seed: Int): Pair<FloatArray, FloatArray> {
        val source = noise(length + delaySamples, seed)
        return source.copyOfRange(0, length) to source.copyOfRange(delaySamples, delaySamples + length)
    }

    private fun noise(length: Int, seed: Int): FloatArray {
        var state = seed
        return FloatArray(length) {
            state = 1103515245 * state + 12345
            ((state ushr 16) and 0x7FFF) / 32768f - 0.5f
        }
    }
}
