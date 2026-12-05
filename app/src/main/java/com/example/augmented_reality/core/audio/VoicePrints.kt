package com.example.augmented_reality.core.audio

import com.example.augmented_reality.core.matching.KnownPerson
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 말소리 구간만 모아 만든 MFCC 평균이다.
 * 등록은 공개 화자 등록처럼 수 초의 유성음 프레임을 평균한다.
 * 에너지 계수(c0)는 빼고 1–12차만 코사인 유사도로 비교한다.
 * 피치는 점수의 일부만 차지해서, 높이 추정만 흔들려도 같은 사람을 거절하지 않는다.
 */
data class VoicePrint(
    val pitchHz: Float,
    val mfcc: List<Float>,
)

object VoicePrints {
    private const val COEFFICIENTS = 13
    private const val FILTERS = 26
    private const val FRAME = 512
    private const val HOP = 256

    fun extract(samples: FloatArray, sampleRate: Int, minFrames: Int = 40): VoicePrint? {
        if (sampleRate < 8_000 || samples.size < FRAME) return null
        val pitch = PitchEstimator.medianHz(samples, sampleRate) ?: 0f
        val frames = ArrayList<FloatArray>()
        var start = 0
        while (start + FRAME <= samples.size) {
            val frame = samples.copyOfRange(start, start + FRAME)
            if (rms(frame) >= 0.008f) {
                frames += mfcc(frame, sampleRate)
            }
            start += HOP
        }
        if (frames.size < minFrames) return null
        val mean = FloatArray(COEFFICIENTS)
        for (frame in frames) {
            for (index in mean.indices) mean[index] += frame[index]
        }
        for (index in mean.indices) mean[index] /= frames.size
        return VoicePrint(pitch, mean.toList())
    }

    fun similarity(left: VoicePrint, right: VoicePrint): Float {
        val usable = minOf(left.mfcc.size, right.mfcc.size)
        if (usable < 8) return pitchCloseness(left.pitchHz, right.pitchHz)
        val cosine = cosine(
            left.mfcc.subList(1, usable),
            right.mfcc.subList(1, usable),
        ).coerceIn(0f, 1f)
        val pitch = pitchCloseness(left.pitchHz, right.pitchHz)
        return (0.92f * cosine + 0.08f * pitch).coerceIn(0f, 1f)
    }

    fun identify(sample: VoicePrint, people: List<KnownPerson>): Long? {
        val ranked = people.map { person ->
            person.id to similarity(sample, VoicePrint(person.pitchHz, person.mfcc))
        }.sortedByDescending { it.second }
        val best = ranked.firstOrNull() ?: return null
        val second = ranked.getOrNull(1)?.second ?: 0f
        val threshold = if (ranked.size == 1) 0.55f else 0.62f
        if (best.second < threshold) return null
        if (ranked.size > 1 && best.second - second < 0.08f) return null
        return best.first
    }

    private fun pitchCloseness(leftHz: Float, rightHz: Float): Float {
        if (leftHz <= 70f || rightHz <= 70f) return 0f
        val scale = max(leftHz, rightHz)
        return (1f - (kotlin.math.abs(leftHz - rightHz) / scale)).coerceIn(0f, 1f)
    }

    private fun mfcc(frame: FloatArray, sampleRate: Int): FloatArray {
        val windowed = FloatArray(frame.size)
        var mean = 0f
        for (sample in frame) mean += sample
        mean /= frame.size
        for (index in frame.indices) {
            val emphasized = (frame[index] - mean) - 0.97f * ((if (index == 0) frame[0] else frame[index - 1]) - mean)
            val weight = 0.54f - 0.46f * cos(2.0 * PI * index / (frame.size - 1)).toFloat()
            windowed[index] = emphasized * weight
        }
        val power = powerSpectrum(windowed)
        val mel = melEnergies(power, sampleRate)
        val coefficients = FloatArray(COEFFICIENTS)
        for (k in coefficients.indices) {
            var sum = 0.0
            for (m in mel.indices) {
                sum += ln(mel[m].coerceAtLeast(1e-10)) * cos(PI * k * (m + 0.5) / mel.size)
            }
            coefficients[k] = sum.toFloat()
        }
        return coefficients
    }

    private fun powerSpectrum(frame: FloatArray): DoubleArray {
        val size = frame.size
        val real = DoubleArray(size) { frame[it].toDouble() }
        val imag = DoubleArray(size)
        fft(real, imag)
        val bins = size / 2 + 1
        return DoubleArray(bins) { bin ->
            (real[bin] * real[bin] + imag[bin] * imag[bin]) / size
        }
    }

    private fun melEnergies(power: DoubleArray, sampleRate: Int): DoubleArray {
        val low = hzToMel(0.0)
        val high = hzToMel(sampleRate / 2.0)
        val points = DoubleArray(FILTERS + 2) { index ->
            melToHz(low + (high - low) * index / (FILTERS + 1))
        }
        val bins = DoubleArray(points.size) { index ->
            (points[index] / sampleRate * (power.size - 1) * 2.0).coerceIn(0.0, (power.size - 1).toDouble())
        }
        return DoubleArray(FILTERS) { filter ->
            var energy = 0.0
            val left = bins[filter]
            val center = bins[filter + 1]
            val right = bins[filter + 2]
            for (bin in power.indices) {
                val weight = when {
                    bin < left || bin > right || center == left || right == center -> 0.0
                    bin <= center -> (bin - left) / (center - left)
                    else -> (right - bin) / (right - center)
                }
                energy += power[bin] * weight
            }
            energy
        }
    }

    private fun cosine(left: List<Float>, right: List<Float>): Float {
        var dot = 0.0
        var leftNorm = 0.0
        var rightNorm = 0.0
        for (index in left.indices) {
            dot += left[index] * right[index]
            leftNorm += left[index] * left[index]
            rightNorm += right[index] * right[index]
        }
        if (leftNorm <= 1e-8 || rightNorm <= 1e-8) return 0f
        return (dot / (sqrt(leftNorm) * sqrt(rightNorm))).toFloat()
    }

    private fun rms(frame: FloatArray): Float {
        var energy = 0.0
        for (sample in frame) energy += sample * sample
        return sqrt(energy / frame.size).toFloat()
    }

    private fun hzToMel(hz: Double): Double = 2595.0 * log10(1.0 + hz / 700.0)

    private fun melToHz(mel: Double): Double = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

    private fun Double.pow(exponent: Double): Double = kotlin.math.exp(exponent * ln(this))

    private fun fft(real: DoubleArray, imag: DoubleArray) {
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
            val angle = -2.0 * PI / length
            val stepReal = cos(angle)
            val stepImag = sin(angle)
            var start = 0
            while (start < size) {
                var factorReal = 1.0
                var factorImag = 0.0
                for (offset in 0 until length / 2) {
                    val even = start + offset
                    val odd = even + length / 2
                    val productReal = factorReal * real[odd] - factorImag * imag[odd]
                    val productImag = factorReal * imag[odd] + factorImag * real[odd]
                    real[odd] = real[even] - productReal
                    imag[odd] = imag[even] - productImag
                    real[even] += productReal
                    imag[even] += productImag
                    val nextReal = factorReal * stepReal - factorImag * stepImag
                    factorImag = factorReal * stepImag + factorImag * stepReal
                    factorReal = nextReal
                }
                start += length
            }
            length = length shl 1
        }
    }
}
