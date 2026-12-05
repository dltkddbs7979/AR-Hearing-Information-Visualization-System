package com.example.augmented_reality.data.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import androidx.annotation.OptIn
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import dagger.hilt.android.qualifiers.ApplicationContext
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
    @ApplicationContext context: Context,
    private val clock: MonotonicClock,
    private val speakerConfig: ActiveSpeakerConfig,
) : FaceRepository {
    private val mediaPipe = MediaPipeFaces(context)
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
        mediaPipe.close()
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
        detectorName: String,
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
        val visible = detections.sortedByDescending { it.box.area }.take(2)
        val tracks = mouthMotion.annotate(tracker.update(visible, now, width, height), now)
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
            detector = detectorName,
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
            val started = clock.elapsedRealtimeMs()
            if (mediaPipe.available) {
                val rotation = imageProxy.imageInfo.rotationDegrees
                val bufferWidth = imageProxy.width
                val bufferHeight = imageProxy.height
                val raw = try {
                    imageProxy.toBitmap()
                } catch (error: Exception) {
                    Log.e(TAG, "카메라 프레임을 읽지 못했습니다.", error)
                    imageProxy.close()
                    return
                }
                imageProxy.close()
                val upright = rotateUpright(raw, rotation)
                executor().execute {
                    if (!acceptingFrames) {
                        recycle(raw, upright)
                        return@execute
                    }
                    val detections = try {
                        mediaPipe.detect(upright, started)
                    } catch (error: Exception) {
                        Log.e(TAG, "MediaPipe 얼굴 검출에 실패했습니다.", error)
                        emptyList()
                    }
                    publish(
                        detections,
                        bufferWidth,
                        bufferHeight,
                        rotation,
                        clock.elapsedRealtimeMs() - started,
                        "MediaPipe",
                    )
                    recycle(raw, upright)
                }
                return
            }
            val width = imageProxy.width
            val height = imageProxy.height
            val rotation = imageProxy.imageInfo.rotationDegrees
            val input = InputImage.fromMediaImage(mediaImage, rotation)
            detector().process(input)
                .addOnSuccessListener { faces ->
                    if (!acceptingFrames) return@addOnSuccessListener
                    val detections = faces.map { face -> detectionOf(face) }
                    publish(detections, width, height, rotation, clock.elapsedRealtimeMs() - started, "ML Kit")
                }
                .addOnFailureListener { error ->
                    if (!acceptingFrames) return@addOnFailureListener
                    Log.e(TAG, "얼굴 검출에 실패했습니다.", error)
                    publish(emptyList(), width, height, rotation, clock.elapsedRealtimeMs() - started, "ML Kit")
                }
                .addOnCompleteListener {
                    imageProxy.close()
                }
        }
    }

    private fun rotateUpright(bitmap: Bitmap, rotationDegrees: Int): Bitmap {
        if (rotationDegrees == 0) return bitmap
        val matrix = Matrix().apply { postRotate(rotationDegrees.toFloat()) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun recycle(raw: Bitmap, upright: Bitmap) {
        if (!upright.isRecycled && upright !== raw) upright.recycle()
        if (!raw.isRecycled) raw.recycle()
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
