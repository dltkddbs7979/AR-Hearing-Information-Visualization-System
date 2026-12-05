package com.example.augmented_reality.data.camera

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.augmented_reality.core.vision.MouthGeometry
import com.example.augmented_reality.core.vision.MouthPoint
import com.example.augmented_reality.domain.model.BoundingBox
import com.example.augmented_reality.domain.model.Detection
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker

/**
 * MediaPipe Face Landmarker. 최대 두 얼굴, 입술 MAR, jawOpen.
 * 결과 순서는 바뀌므로 추적 ID는 여기서 만들지 않고 기존 FaceTracker가 유지한다.
 * 모델이나 네이티브 라이브러리를 열지 못하면 null을 돌려 ML Kit이 이어서 동작한다.
 */
class MediaPipeFaces(context: Context) {
    private val landmarker: FaceLandmarker? = open(context)
    val available: Boolean = landmarker != null
    private var lastTimestamp = 0L

    fun detect(bitmap: Bitmap, timestampMs: Long): List<Detection> {
        val marker = landmarker ?: return emptyList()
        val timestamp = if (timestampMs > lastTimestamp) timestampMs else lastTimestamp + 1
        lastTimestamp = timestamp
        val image = BitmapImageBuilder(bitmap).build()
        val result = marker.detectForVideo(image, timestamp)
        val blendshapes = result.faceBlendshapes().orElse(emptyList())
        return result.faceLandmarks().take(MAX_FACES).mapIndexed { index, landmarks ->
            val points = landmarks.map { MouthPoint(it.x() * bitmap.width, it.y() * bitmap.height) }
            val mouth = MouthGeometry.mediapipeMar(points)
            val jaw = blendshapes.getOrNull(index)
                ?.firstOrNull { it.categoryName() == "jawOpen" }
                ?.score()
                ?: -1f
            val left = points.minOf { it.x }
            val top = points.minOf { it.y }
            val right = points.maxOf { it.x }
            val bottom = points.maxOf { it.y }
            Detection(
                box = BoundingBox(left, top, right, bottom),
                sourceTrackingId = null,
                confidence = 0.9f,
                mouthOpenness = mouth?.let { MouthGeometry.openness(it.openness, jaw) },
                mouthWidthPx = mouth?.widthPx ?: 0f,
                mouthPointCount = if (mouth != null) 16 else 0,
                mar = mouth?.openness ?: 0f,
                jawOpen = jaw,
            )
        }
    }

    fun close() {
        try {
            landmarker?.close()
        } catch (error: Exception) {
            Log.w(TAG, "MediaPipe 얼굴 랜드마커 해제에 실패했습니다.", error)
        }
    }

    private companion object {
        const val MAX_FACES = 2
        const val TAG = "ArHearingFace"

        fun open(context: Context): FaceLandmarker? {
            return try {
                val options = FaceLandmarker.FaceLandmarkerOptions.builder()
                    .setBaseOptions(
                        BaseOptions.builder()
                            .setModelAssetPath("face_landmarker.task")
                            .build(),
                    )
                    .setRunningMode(RunningMode.VIDEO)
                    .setNumFaces(MAX_FACES)
                    .setMinFaceDetectionConfidence(0.5f)
                    .setMinFacePresenceConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .setOutputFaceBlendshapes(true)
                    .build()
                FaceLandmarker.createFromOptions(context, options)
            } catch (error: Exception) {
                Log.w(TAG, "MediaPipe Face Landmarker를 열지 못해 ML Kit으로 전환합니다.", error)
                null
            } catch (error: UnsatisfiedLinkError) {
                Log.w(TAG, "MediaPipe 네이티브 라이브러리를 불러오지 못해 ML Kit으로 전환합니다.", error)
                null
            }
        }
    }
}
