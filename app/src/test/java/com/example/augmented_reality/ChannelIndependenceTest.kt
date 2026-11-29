package com.example.augmented_reality

import com.example.augmented_reality.core.audio.ChannelIndependence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ChannelIndependenceTest {
    @Test
    fun identicalSamplesAreNotIndependent() {
        val signal = FloatArray(256) { kotlin.math.sin(it * 0.2).toFloat() }
        assertEquals(false, ChannelIndependence.areIndependent(signal, signal.copyOf()))
    }

    @Test
    fun scaledCopyIsNotIndependent() {
        val signal = FloatArray(256) { kotlin.math.sin(it * 0.2).toFloat() }
        val scaled = FloatArray(256) { signal[it] * 0.5f }
        assertEquals(false, ChannelIndependence.areIndependent(signal, scaled))
    }

    @Test
    fun highCorrelationWithDelayStaysIndependent() {
        val length = 1024
        val source = FloatArray(length)
        var value = 0.0
        for (index in 0 until length) {
            value = 0.97 * value + ((index * 31 % 100) - 50) / 50.0
            source[index] = value.toFloat()
        }
        val delayed = FloatArray(length) { index -> if (index < 2) 0f else source[index - 2] }
        val matched = ChannelIndependence.matchingSampleFraction(source, delayed)
        assertTrue(matched != null && matched < 0.98)
        assertEquals(true, ChannelIndependence.areIndependent(source, delayed))
    }

    @Test
    fun silenceStaysUnknown() {
        val silent = FloatArray(256)
        assertEquals(null, ChannelIndependence.areIndependent(silent, silent))
    }

    @Test
    fun quantizationStepDoesNotHideACopy() {
        val signal = FloatArray(400) { index -> ((index % 17) - 8) / 40f }
        val rounded = FloatArray(signal.size) { index ->
            val quantized = kotlin.math.round(signal[index] * 32768f)
            (quantized / 32768f)
        }
        val matched = ChannelIndependence.matchingSampleFraction(signal, rounded)
        assertTrue(matched != null && matched >= 0.98)
        assertEquals(false, ChannelIndependence.areIndependent(signal, rounded))
        assertTrue(signal.indices.all { abs(signal[it] - rounded[it]) < 0.02f })
    }
}
