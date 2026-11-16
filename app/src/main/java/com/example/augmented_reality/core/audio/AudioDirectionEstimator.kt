package com.example.augmented_reality.core.audio

import com.example.augmented_reality.domain.model.AudioDirection
import com.example.augmented_reality.domain.model.DirectionCapability
import com.example.augmented_reality.domain.model.EstimationMethod

data class MicGeometryConfig(
    val micDistanceMeters: Double = 0.08,
    val speedOfSound: Double = GccPhatEstimator.SPEED_OF_SOUND,
    val geometryTrusted: Boolean = false,
    val swapChannels: Boolean = false,
    val axisOffsetDegrees: Double = 0.0,
)

interface AudioDirectionEstimator {
    val method: EstimationMethod
    fun estimate(channels: List<FloatArray>, sampleRate: Int, timestampMs: Long): AudioDirection
}

class GccPhatDirectionEstimator(
    private val gccPhat: GccPhatEstimator,
    private val geometry: MicGeometryConfig,
) : AudioDirectionEstimator {
    override val method: EstimationMethod = EstimationMethod.GCC_PHAT

    override fun estimate(
        channels: List<FloatArray>,
        sampleRate: Int,
        timestampMs: Long,
    ): AudioDirection {
        if (channels.size < 2) {
            return AudioDirection.invalid(timestampMs, EstimationMethod.UNSUPPORTED)
        }
        val result = gccPhat.estimateDirection(
            first = channels[0],
            second = channels[1],
            sampleRate = sampleRate,
            micDistanceMeters = geometry.micDistanceMeters,
            speedOfSound = geometry.speedOfSound,
        )
        if (!result.valid) {
            return AudioDirection(
                azimuth = 0f,
                confidence = result.confidence.toFloat(),
                timestamp = timestampMs,
                isValid = false,
                estimationMethod = EstimationMethod.GCC_PHAT,
                geometryAssumed = !geometry.geometryTrusted,
            )
        }
        var azimuth = result.azimuthDegrees
        if (geometry.swapChannels) azimuth = -azimuth
        azimuth += geometry.axisOffsetDegrees
        var confidence = result.confidence
        if (!geometry.geometryTrusted) confidence *= UNTRUSTED_GEOMETRY_FACTOR
        return AudioDirection(
            azimuth = wrap(azimuth).toFloat(),
            confidence = confidence.toFloat().coerceIn(0f, 1f),
            timestamp = timestampMs,
            isValid = true,
            estimationMethod = EstimationMethod.GCC_PHAT,
            rawAzimuth = wrap(result.azimuthDegrees).toFloat(),
            geometryAssumed = !geometry.geometryTrusted,
        )
    }

    private fun wrap(degrees: Double): Double {
        var value = degrees
        while (value > 180.0) value -= 360.0
        while (value < -180.0) value += 360.0
        return value
    }

    companion object {
        const val UNTRUSTED_GEOMETRY_FACTOR = 0.75
    }
}

class UnsupportedDirectionEstimator : AudioDirectionEstimator {
    override val method: EstimationMethod = EstimationMethod.UNSUPPORTED

    override fun estimate(
        channels: List<FloatArray>,
        sampleRate: Int,
        timestampMs: Long,
    ): AudioDirection = AudioDirection.invalid(timestampMs, EstimationMethod.UNSUPPORTED)
}

fun estimatorFor(
    capability: DirectionCapability,
    gccPhat: GccPhatEstimator,
    geometry: MicGeometryConfig,
): AudioDirectionEstimator {
    return if (capability == DirectionCapability.SUPPORTED_MULTI_CHANNEL) {
        GccPhatDirectionEstimator(gccPhat, geometry)
    } else {
        UnsupportedDirectionEstimator()
    }
}
