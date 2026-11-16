package com.example.augmented_reality.core.matching

data class BubbleSpec(
    val id: Long,
    val anchorX: Float,
    val anchorY: Float,
    val width: Float,
    val height: Float,
    val isGlobal: Boolean,
)

data class PlacedBubble(
    val id: Long,
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

object SubtitleLayout {
    fun place(
        bubbles: List<BubbleSpec>,
        viewWidth: Float,
        viewHeight: Float,
        margin: Float,
        bottomInset: Float,
        gap: Float = 8f,
    ): List<PlacedBubble> {
        if (viewWidth <= 0f || viewHeight <= 0f) {
            return bubbles.map { PlacedBubble(it.id, 0f, 0f, it.width, it.height) }
        }
        val placed = mutableListOf<PlacedBubble>()
        var globalTop = viewHeight - bottomInset - margin
        for (bubble in bubbles.filter { it.isGlobal }.asReversed()) {
            globalTop -= bubble.height
            val left = bubble.anchorX - bubble.width / 2f
            val clamped = clamp(left, globalTop, bubble.width, bubble.height, viewWidth, viewHeight, margin)
            placed += PlacedBubble(bubble.id, clamped.first, clamped.second, bubble.width, bubble.height)
            globalTop = clamped.second - gap
        }
        for (bubble in bubbles.filterNot { it.isGlobal }) {
            val preferredLeft = bubble.anchorX - bubble.width / 2f
            val preferredTop = bubble.anchorY - bubble.height - gap
            val resolved = resolveSpeaker(preferredLeft, preferredTop, bubble, placed, viewWidth, viewHeight, margin, gap)
            placed += PlacedBubble(bubble.id, resolved.first, resolved.second, bubble.width, bubble.height)
        }
        return bubbles.map { bubble ->
            placed.first { it.id == bubble.id }
        }
    }

    fun clamp(
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        viewWidth: Float,
        viewHeight: Float,
        margin: Float,
    ): Pair<Float, Float> {
        val maxLeft = viewWidth - width - margin
        val maxTop = viewHeight - height - margin
        return coerceRange(left, margin, maxLeft) to coerceRange(top, margin, maxTop)
    }

    private fun resolveSpeaker(
        preferredLeft: Float,
        preferredTop: Float,
        bubble: BubbleSpec,
        placed: List<PlacedBubble>,
        viewWidth: Float,
        viewHeight: Float,
        margin: Float,
        gap: Float,
    ): Pair<Float, Float> {
        var top = preferredTop
        repeat(8) {
            val clamped = clamp(preferredLeft, top, bubble.width, bubble.height, viewWidth, viewHeight, margin)
            val hit = placed.firstOrNull { overlaps(clamped.first, clamped.second, bubble.width, bubble.height, it, gap) }
            if (hit == null) return clamped
            top = hit.top - bubble.height - gap
        }
        return clamp(preferredLeft, top, bubble.width, bubble.height, viewWidth, viewHeight, margin)
    }

    private fun overlaps(
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        other: PlacedBubble,
        gap: Float,
    ): Boolean {
        return left < other.left + other.width + gap &&
            left + width + gap > other.left &&
            top < other.top + other.height + gap &&
            top + height + gap > other.top
    }

    private fun coerceRange(value: Float, min: Float, max: Float): Float {
        if (max < min) return min
        return value.coerceIn(min, max)
    }
}
