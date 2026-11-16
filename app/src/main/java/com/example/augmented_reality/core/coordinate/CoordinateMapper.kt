package com.example.augmented_reality.core.coordinate

import com.example.augmented_reality.domain.model.BoundingBox
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.PreviewScale
import com.example.augmented_reality.domain.model.ViewGeometry
import kotlin.math.max
import kotlin.math.min

/**
 * ML Kit bounding box는 회전을 반영한 upright 좌표로 취급한다.
 * CameraX ImageAnalysis의 rotationDegrees가 90 또는 270이면 분석 버퍼의
 * 가로와 세로를 바꿔 upright 크기를 만든다.
 * PreviewView.ScaleType.FILL_CENTER와 같은 비율 유지 crop을 적용한다.
 */
object CoordinateMapper {
    fun mapBox(box: BoundingBox, geometry: ViewGeometry): BoundingBox? {
        val leftTop = mapPoint(box.left, box.top, geometry) ?: return null
        val rightTop = mapPoint(box.right, box.top, geometry) ?: return null
        val leftBottom = mapPoint(box.left, box.bottom, geometry) ?: return null
        val rightBottom = mapPoint(box.right, box.bottom, geometry) ?: return null
        val xs = floatArrayOf(leftTop.first, rightTop.first, leftBottom.first, rightBottom.first)
        val ys = floatArrayOf(leftTop.second, rightTop.second, leftBottom.second, rightBottom.second)
        return BoundingBox(
            left = xs.min(),
            top = ys.min(),
            right = xs.max(),
            bottom = ys.max(),
        )
    }

    fun mapPoint(x: Float, y: Float, geometry: ViewGeometry): Pair<Float, Float>? {
        if (!geometry.isValid) return null
        val imageWidth = geometry.uprightWidth.toFloat()
        val imageHeight = geometry.uprightHeight.toFloat()
        val scale = scaleOf(imageWidth, imageHeight, geometry)
        val dx = (geometry.viewWidth - imageWidth * scale) / 2f
        val dy = (geometry.viewHeight - imageHeight * scale) / 2f
        var screenX = x * scale + dx
        val screenY = y * scale + dy
        if (geometry.mirrored) {
            screenX = geometry.viewWidth - screenX
        }
        return screenX to screenY
    }

    fun toScreen(face: FaceTrack, geometry: ViewGeometry): FaceTrack {
        val mapped = mapBox(face.boundingBox, geometry)
            ?: return face.copy(screenBox = null, screenCenterX = null, screenCenterY = null)
        return face.copy(
            screenBox = mapped,
            screenCenterX = mapped.centerX,
            screenCenterY = mapped.centerY,
        )
    }

    fun visibleHorizontalFov(geometry: ViewGeometry): Float {
        if (!geometry.isValid) return geometry.assumedSensorHorizontalFovDegrees
        val imageWidth = geometry.uprightWidth.toFloat()
        val imageHeight = geometry.uprightHeight.toFloat()
        val scale = scaleOf(imageWidth, imageHeight, geometry)
        val visibleImageWidth = geometry.viewWidth / scale
        val fraction = (visibleImageWidth / imageWidth).coerceIn(0.05f, 1f)
        return geometry.assumedSensorHorizontalFovDegrees * fraction
    }

    /**
     * 화면 중앙이 0도, 왼쪽이 음수, 오른쪽이 양수다.
     * 전면 카메라처럼 프리뷰가 거울이면 마이크 좌표계에 맞추려고 부호를 뒤집는다.
     */
    fun faceAzimuthDegrees(screenCenterX: Float, geometry: ViewGeometry): Float? {
        if (!geometry.isValid) return null
        val normalized = (screenCenterX / geometry.viewWidth - 0.5f) * 2f
        val azimuth = normalized * (visibleHorizontalFov(geometry) / 2f)
        return if (geometry.mirrored) -azimuth else azimuth
    }

    private fun scaleOf(imageWidth: Float, imageHeight: Float, geometry: ViewGeometry): Float {
        val fit = min(geometry.viewWidth / imageWidth, geometry.viewHeight / imageHeight)
        val fill = max(geometry.viewWidth / imageWidth, geometry.viewHeight / imageHeight)
        return if (geometry.scale == PreviewScale.FIT_CENTER) fit else fill
    }
}
