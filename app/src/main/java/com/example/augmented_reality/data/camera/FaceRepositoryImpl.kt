package com.example.augmented_reality.data.camera

import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.example.augmented_reality.core.util.MonotonicClock
import com.example.augmented_reality.core.vision.FaceTracker
import com.example.augmented_reality.core.vision.MouthGeometry
import com.example.augmented_reality.core.vision.MouthMotionTracker
import com.example.augmented_reality.core.vision.MouthPoint
import com.example.augmented_reality.domain.model.ActiveSpeakerConfig
import com.example.augmented_reality.domain.model.BoundingBox
import com.example.augmented_reality.domain.model.Detection
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.FrameStats
import com.example.augmented_reality.domain.model.TimedMouthSample
import com.example.augmented_reality.domain.repository.FaceRepository
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceContour
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

@Singleton
class FaceRepositoryImpl @Inject constructor(
    private val clock: MonotonicClock,
    private val speakerConfig: ActiveSpeakerConfig,
) : FaceRepository {
    private val tracker = FaceTracker()
    private val mouthMotion = MouthMotionTracker(speakerConfig)
    private val _tracks = MutableStateFlow<List<FaceTrack>>(emptyList())
    private val _frameStats = MutableStateFlow(FrameStats())
    override val tracks: StateFlow<List<FaceTrack>> = _tracks
    override val frameStats: StateFlow<FrameStats> = _frameStats

    @Volatile
    private var mirrored = false

    @Volatile
    private var acceptingFrames = true
    private var windowStart = 0L
    private var framesInWindow = 0
    private var fps = 0f
    private var lastRotation = Int.MIN_VALUE
    private var detector: FaceDetector? = null
    private var executor: ExecutorService? = null

    fun executor(): ExecutorService {
        return executor ?: Executors.newSingleThreadExecutor().also { executor = it }
    }

    fun createAnalyzer(): ImageAnalysis.Analyzer = FaceAnalyzer()

    fun setMirrored(value: Boolean) {
        mirrored = value
    }

    override fun recentMouth(sinceMs: Long): List<TimedMouthSample> = mouthMotion.recent(sinceMs)

    override fun reset() {
        acceptingFrames = true
        tracker.reset()
        mouthMotion.reset()
        _tracks.value = emptyList()
        framesInWindow = 0
        windowStart = 0L
        fps = 0f
    }

    fun shutdown() {
        acceptingFrames = false
        tracker.reset()
        mouthMotion.reset()
        _tracks.value = emptyList()
        val runningDetector = detector
        detector = null
        executor()?.execute {
            try {
                runningDetector?.close()
            } catch (error: Exception) {
                Log.w(TAG, "얼굴 검출기 해제에 실패했습니다.", error)
            }
        }
        executor?.shutdown()
        executor = null
    }

    private fun detector(): FaceDetector {
        return detector ?: FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
                .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
                .setContourMode(FaceDetectorOptions.CONTOUR_MODE_ALL)
                .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
                .setMinFaceSize(0.08f)
                .enableTracking()
                .build(),
        ).also { detector = it }
    }

    private fun publish(
        detections: List<Detection>,
        width: Int,
        height: Int,
        rotation: Int,
        processMs: Long,
    ) {
        val now = clock.elapsedRealtimeMs()
        if (lastRotation != Int.MIN_VALUE && rotation != lastRotation) {
            tracker.reset()
            mouthMotion.reset()
        }
        lastRotation = rotation
        if (windowStart == 0L) windowStart = now
        framesInWindow += 1
        if (now - windowStart >= 1_000L) {
            fps = framesInWindow * 1000f / (now - windowStart).coerceAtLeast(1L)
            framesInWindow = 0
            windowStart = now
        }
        val tracks = mouthMotion.annotate(tracker.update(detections, now, width, height), now)
        _tracks.value = tracks
        _frameStats.value = FrameStats(
            fps = fps,
            lastProcessMs = processMs,
            analysisWidth = width,
            analysisHeight = height,
            rotationDegrees = rotation,
            mirrored = mirrored,
            timestamp = now,
            faceCount = tracks.count { it.isTracking },
        )
    }

    private inner class FaceAnalyzer : ImageAnalysis.Analyzer {
        private var lastAcceptedMs = 0L

        @OptIn(ExperimentalGetImage::class)
        override fun analyze(imageProxy: ImageProxy) {
            val now = clock.elapsedRealtimeMs()
            if (now - lastAcceptedMs < speakerConfig.analysisIntervalMs) {
                imageProxy.close()
                return
            }
            val mediaImage = imageProxy.image
            if (mediaImage == null) {
                imageProxy.close()
                return
            }
            lastAcceptedMs = now
            val width = imageProxy.width
            val height = imageProxy.height
            val rotation = imageProxy.imageInfo.rotationDegrees
            val started = clock.elapsedRealtimeMs()
            val input = InputImage.fromMediaImage(mediaImage, rotation)
            detector().process(input)
                .addOnSuccessListener { faces ->
                    if (!acceptingFrames) return@addOnSuccessListener
                    val detections = faces.map { face -> detectionOf(face) }
                    publish(detections, width, height, rotation, clock.elapsedRealtimeMs() - started)
                }
                .addOnFailureListener { error ->
                    if (!acceptingFrames) return@addOnFailureListener
                    Log.e(TAG, "얼굴 검출에 실패했습니다.", error)
                    publish(emptyList(), width, height, rotation, clock.elapsedRealtimeMs() - started)
                }
                .addOnCompleteListener {
                    imageProxy.close()
                }
        }
    }

    private fun detectionOf(face: Face): Detection {
        val box = face.boundingBox
        val mouth = MouthGeometry.measure(
            upperLipBottom = contour(face, FaceContour.UPPER_LIP_BOTTOM),
            lowerLipTop = contour(face, FaceContour.LOWER_LIP_TOP),
        )
        return Detection(
            box = BoundingBox(
                left = box.left.toFloat(),
                top = box.top.toFloat(),
                right = box.right.toFloat(),
                bottom = box.bottom.toFloat(),
            ),
            sourceTrackingId = face.trackingId,
            confidence = 0.85f,
            mouthOpenness = mouth?.openness,
            mouthWidthPx = mouth?.widthPx ?: 0f,
            mouthPointCount = mouth?.pointCount ?: 0,
        )
    }

    private fun contour(face: Face, type: Int): List<MouthPoint> {
        return face.getContour(type)?.points?.map { MouthPoint(it.x, it.y) }.orEmpty()
    }

    private companion object {
        const val TAG = "ArHearingFace"
    }
}
