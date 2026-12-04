package com.example.augmented_reality.core.vision

import kotlin.math.abs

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
}
