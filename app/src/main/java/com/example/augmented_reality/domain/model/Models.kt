package com.example.augmented_reality.domain.model

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class BoundingBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val area: Float get() = max(0f, width) * max(0f, height)

    fun iou(other: BoundingBox): Float {
        val intersectionLeft = max(left, other.left)
        val intersectionTop = max(top, other.top)
        val intersectionRight = min(right, other.right)
        val intersectionBottom = min(bottom, other.bottom)
        val intersection = max(0f, intersectionRight - intersectionLeft) *
            max(0f, intersectionBottom - intersectionTop)
        val union = area + other.area - intersection
        if (union <= 0f) return 0f
        return intersection / union
    }

    fun centerDistance(other: BoundingBox): Float {
        return hypot(centerX - other.centerX, centerY - other.centerY)
    }

    fun lerp(other: BoundingBox, amount: Float): BoundingBox {
        val t = amount.coerceIn(0f, 1f)
        return BoundingBox(
            left = left + (other.left - left) * t,
            top = top + (other.top - top) * t,
            right = right + (other.right - right) * t,
            bottom = bottom + (other.bottom - bottom) * t,
        )
    }
}

enum class TrackState {
    ACTIVE,
    TEMPORARILY_LOST,
    REMOVED,
}

data class FaceTrack(
    val trackId: Long,
    val boundingBox: BoundingBox,
    val centerX: Float,
    val centerY: Float,
    val timestamp: Long,
    val trackingConfidence: Float,
    val isTracking: Boolean,
    val state: TrackState = TrackState.ACTIVE,
    val hitCount: Int = 1,
    val sourceTrackingId: Int? = null,
    val screenBox: BoundingBox? = null,
    val screenCenterX: Float? = null,
    val screenCenterY: Float? = null,
    val mouthOpenness: Float = 0f,
    val mouthWidthPx: Float = 0f,
    val mouthPointCount: Int = 0,
    val mouthMotionScore: Float = 0f,
    val mouthQuality: Float = 0f,
    val mouthSustained: Boolean = false,
    val mar: Float = 0f,
    val jawOpen: Float = -1f,
)

data class SyllableStamp(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

data class SpeechSegment(
    val speechId: Long,
    val recognizedText: String,
    val startTimestamp: Long,
    val endTimestamp: Long,
    val recognitionConfidence: Float,
    val isFinal: Boolean,
    val confidenceKnown: Boolean = false,
    val sessionId: String = "",
    val audioSpeakerId: String? = null,
    val speechTimed: Boolean = false,
    val syllables: List<SyllableStamp> = emptyList(),
)

enum class EstimationMethod {
    GCC_PHAT,
    UNSUPPORTED,
    NONE,
}

data class AudioDirection(
    val azimuth: Float,
    val confidence: Float,
    val timestamp: Long,
    val isValid: Boolean,
    val estimationMethod: EstimationMethod,
    val rawAzimuth: Float = azimuth,
    val geometryAssumed: Boolean = true,
) {
    companion object {
        fun invalid(
            timestamp: Long,
            method: EstimationMethod = EstimationMethod.NONE,
        ) = AudioDirection(
            azimuth = 0f,
            confidence = 0f,
            timestamp = timestamp,
            isValid = false,
            estimationMethod = method,
        )
    }
}

enum class MatchingStatus {
    MATCHED,
    LOW_CONFIDENCE,
    NO_FACE,
    AMBIGUOUS,
    DIRECTION_UNAVAILABLE,
    COORDINATE_INVALID,
    GLOBAL_MODE,
    VOICE_INACTIVE,
    MOUTH_REJECTED,
}

data class SpeakerMatch(
    val speechId: Long,
    val trackId: Long?,
    val matchingConfidence: Float,
    val matchingTimestamp: Long,
    val matchingStatus: MatchingStatus,
    val previousTrackId: Long? = null,
)

data class SubtitleAnchor(
    val trackId: Long?,
    val text: String,
    val screenX: Float,
    val screenY: Float,
    val timestamp: Long,
    val visibility: Float,
    val speechId: Long,
    val isFinal: Boolean,
    val isGlobal: Boolean,
    val status: MatchingStatus,
    val borderArgb: Int = 0,
)

enum class SubtitleMode {
    GLOBAL,
    SPEAKER_ANCHORED,
}

data class AppSettings(
    val subtitleMode: SubtitleMode = SubtitleMode.SPEAKER_ANCHORED,
    val fontSizeSp: Float = 20f,
    val backgroundAlpha: Float = 0.78f,
    val languageTag: String = "ko-KR",
    val directionEstimationEnabled: Boolean = false,
    val debugMode: Boolean = false,
    val studyLogEnabled: Boolean = false,
    val captionHoldMs: Long = 6_000L,
    val speakerJudge: com.example.augmented_reality.core.matching.SpeakerJudgeMode =
        com.example.augmented_reality.core.matching.SpeakerJudgeMode.FUSION,
)

data class ActiveSpeakerConfig(
    val minFaceHeightPx: Float = 36f,
    val minMouthWidthPx: Float = 10f,
    val referenceFaceHeightPx: Float = 96f,
    val referenceMouthWidthPx: Float = 28f,
    val minMouthQuality: Float = 0.35f,
    val minMotion: Float = 0.08f,
    val motionSmoothing: Float = 0.45f,
    val headMotionShiftRatio: Float = 0.18f,
    val minSustainedMs: Long = 280L,
    val timingPadMs: Long = 250L,
    val minTalkingSamples: Int = 3,
    val overlapWeight: Float = 0.50f,
    val persistenceWeight: Float = 0.20f,
    val qualityWeight: Float = 0.20f,
    val stabilityWeight: Float = 0.10f,
    val minAcceptScore: Float = 0.62f,
    val soloConfidenceLift: Float = 0.70f,
    val minScoreGap: Float = 0.12f,
    val switchMargin: Float = 0.18f,
    val switchHoldMs: Long = 500L,
    val historyMs: Long = 2_500L,
    val analysisIntervalMs: Long = 40L,
    val lipArchiveMs: Long = 10_000L,
)

data class MatchingWeights(
    val directionWeight: Float = 0.55f,
    val trackingWeight: Float = 0.20f,
    val timingWeight: Float = 0.15f,
    val stabilityWeight: Float = 0.10f,
    val minAcceptScore: Float = 0.62f,
    val minDirectionConfidence: Float = 0.35f,
    val minScoreGap: Float = 0.08f,
    val maxTimingGapMs: Long = 2_000L,
)

enum class PreviewScale {
    FILL_CENTER,
    FIT_CENTER,
}

data class ViewGeometry(
    val analysisWidth: Int,
    val analysisHeight: Int,
    val rotationDegrees: Int,
    val viewWidth: Float,
    val viewHeight: Float,
    val mirrored: Boolean,
    val scale: PreviewScale = PreviewScale.FILL_CENTER,
    val assumedSensorHorizontalFovDegrees: Float = 67f,
    val fovCalibrated: Boolean = false,
) {
    val uprightWidth: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) analysisHeight else analysisWidth

    val uprightHeight: Int
        get() = if (rotationDegrees == 90 || rotationDegrees == 270) analysisWidth else analysisHeight

    val isValid: Boolean
        get() = uprightWidth > 0 && uprightHeight > 0 && viewWidth > 1f && viewHeight > 1f
}

data class FrameStats(
    val fps: Float = 0f,
    val lastProcessMs: Long = 0L,
    val analysisWidth: Int = 0,
    val analysisHeight: Int = 0,
    val rotationDegrees: Int = 0,
    val mirrored: Boolean = false,
    val timestamp: Long = 0L,
    val faceCount: Int = 0,
    val detector: String = "",
)

enum class DirectionCapability {
    UNKNOWN,
    SUPPORTED_MULTI_CHANNEL,
    UNSUPPORTED_SINGLE_CHANNEL,
    UNSUPPORTED_DUPLICATE_CHANNELS,
    FAILED,
}

data class AudioDeviceSnapshot(
    val id: Int,
    val typeName: String,
    val channelCounts: List<Int>,
    val sampleRates: List<Int>,
)

data class AudioInputProfile(
    val devices: List<AudioDeviceSnapshot>,
    val selectedSource: String,
    val sampleRate: Int,
    val channelCount: Int,
    val capability: DirectionCapability,
    val channelsIndependent: Boolean?,
    val report: String,
)

enum class RecognitionPhase {
    IDLE,
    LISTENING,
    SPEAKING,
    UNAVAILABLE,
    ERROR,
}

data class RecognitionStatus(
    val phase: RecognitionPhase = RecognitionPhase.IDLE,
    val message: String = "",
    val usingOnDevice: Boolean = false,
    val recoverable: Boolean = false,
    val micConflict: Boolean = false,
    val backend: String = "SpeechRecognizer",
    val partialLatencyMs: Long = -1L,
    val finalLatencyMs: Long = -1L,
    val onDevicePartialMs: Long = -1L,
    val servicePartialMs: Long = -1L,
    val utteranceOpen: Boolean = false,
    val restartCount: Int = 0,
    val lastError: String = "",
    val engine: String = "",
    val segmentedSession: Boolean = false,
    val partialText: String = "",
    val finalText: String = "",
)

enum class VoiceCue {
    LEVEL,
    STARTED,
    ENDED,
}

data class VoiceActivity(
    val active: Boolean = false,
    val rmsDb: Float = -96f,
    val timestamp: Long = 0L,
    val cue: VoiceCue = VoiceCue.LEVEL,
    val source: String = "SpeechRecognizer",
)

data class VoiceInterval(
    val startMs: Long,
    val endMs: Long,
)

data class TimedMouthSample(
    val trackId: Long,
    val timestamp: Long,
    val motion: Float,
    val quality: Float,
    val sustained: Boolean,
)

data class CameraStatus(
    val running: Boolean = false,
    val message: String = "",
    val frontCamera: Boolean = false,
)

data class Detection(
    val box: BoundingBox,
    val sourceTrackingId: Int?,
    val confidence: Float,
    val mouthOpenness: Float? = null,
    val mouthWidthPx: Float = 0f,
    val mouthPointCount: Int = 0,
    val mar: Float = 0f,
    val jawOpen: Float = -1f,
)
