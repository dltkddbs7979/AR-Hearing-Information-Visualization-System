package com.example.augmented_reality.core.util

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

fun angularDistance(first: Float, second: Float): Float {
    val raw = abs(first - second) % 360f
    return if (raw > 180f) 360f - raw else raw
}

fun lerpAngle(from: Float, to: Float, alpha: Float): Float {
    var delta = (to - from) % 360f
    if (delta > 180f) delta -= 360f
    if (delta < -180f) delta += 360f
    var result = from + delta * alpha
    if (result > 180f) result -= 360f
    if (result < -180f) result += 360f
    return result
}

fun circularMean(samples: List<Pair<Float, Float>>): Pair<Float, Float> {
    var x = 0.0
    var y = 0.0
    var weightSum = 0.0
    for ((degrees, weight) in samples) {
        if (weight <= 0f) continue
        val radians = degrees * PI / 180.0
        x += cos(radians) * weight
        y += sin(radians) * weight
        weightSum += weight
    }
    if (weightSum <= 0.0) return 0f to 0f
    val angle = Math.toDegrees(atan2(y, x)).toFloat()
    val concentration = (hypot(x, y) / weightSum).toFloat().coerceIn(0f, 1f)
    return angle to concentration
}
