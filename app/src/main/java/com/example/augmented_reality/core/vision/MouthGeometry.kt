package com.example.augmented_reality.core.vision

import kotlin.math.abs
import kotlin.math.hypot

data class MouthPoint(val x: Float, val y: Float)

data class MouthMeasurement(
    val openness: Float,
    val widthPx: Float,
    val pointCount: Int,
)

object MouthGeometry {
    fun measure(upperLipBottom: List<MouthPoint>, lowerLipTop: List<MouthPoint>): MouthMeasurement? {
        if (upperLipBottom.size < 3 || lowerLipTop.size < 3) return null
        val upperY = upperLipBottom.sumOf { it.y.toDouble() } / upperLipBottom.size
        val lowerY = lowerLipTop.sumOf { it.y.toDouble() } / lowerLipTop.size
        val points = upperLipBottom + lowerLipTop
        val width = points.maxOf { it.x } - points.minOf { it.x }
        if (width < 1f) return null
        val openness = (abs(lowerY - upperY) / width).toFloat().coerceIn(0f, 1.5f)
        return MouthMeasurement(
            openness = openness,
            widthPx = width,
            pointCount = points.size,
        )
    }

    /**
     * MediaPipe 얼굴 랜드마크 468점의 입술 MAR.
     * 세로 3쌍의 평균을 입꼬리 너비로 나누므로 얼굴 크기와 거리에 덜 흔들린다.
     */
    fun mediapipeMar(points: List<MouthPoint>): MouthMeasurement? {
        if (points.size < 468) return null
        val width = distance(points, 78, 308)
        if (width < 1f) return null
        val vertical = (
            distance(points, 13, 14) +
                distance(points, 82, 87) +
                distance(points, 312, 317)
            ) / 3f
        return MouthMeasurement(
            openness = (vertical / width).coerceIn(0f, 1.5f),
            widthPx = width,
            pointCount = points.size,
        )
    }

    fun openness(mar: Float, jawOpen: Float): Float {
        val ratio = mar.coerceIn(0f, 1f)
        if (jawOpen < 0f) return ratio
        return (0.45f * ratio + 0.55f * jawOpen.coerceIn(0f, 1f)).coerceIn(0f, 1.5f)
    }

    private fun distance(points: List<MouthPoint>, from: Int, to: Int): Float {
        val start = points[from]
        val end = points[to]
        return hypot(start.x - end.x, start.y - end.y)
    }
}
