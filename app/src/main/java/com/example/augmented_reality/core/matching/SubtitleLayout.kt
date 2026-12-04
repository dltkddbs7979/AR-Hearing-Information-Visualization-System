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
    val visible: Boolean = true,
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
        val usableHeight = (viewHeight - bottomInset).coerceAtLeast(0f)
        for (bubble in bubbles.filterNot { it.isGlobal }) {
            val position = resolveSpeaker(bubble, placed.filter { it.visible }, viewWidth, usableHeight, margin, gap)
            placed += if (position == null) PlacedBubble(bubble.id,0f,0f,bubble.width,bubble.height,false)
                else PlacedBubble(bubble.id,position.first,position.second,bubble.width,bubble.height)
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
        bubble: BubbleSpec, placed: List<PlacedBubble>, viewWidth: Float,
        viewHeight: Float, margin: Float, gap: Float,
    ): Pair<Float, Float>? {
        if (bubble.width + 2*margin > viewWidth || bubble.height + 2*margin > viewHeight) return null
        val preferredLeft = bubble.anchorX-bubble.width/2
        val preferredTop = bubble.anchorY-bubble.height-gap
        val xs = mutableListOf(preferredLeft, margin, viewWidth-margin-bubble.width)
        val ys = mutableListOf(preferredTop, bubble.anchorY+gap, margin, viewHeight-margin-bubble.height)
        placed.forEach { other ->
            xs += other.left-bubble.width-gap; xs += other.left+other.width+gap
            ys += other.top-bubble.height-gap; ys += other.top+other.height+gap
        }
        return xs.flatMap { x -> ys.map { y -> clamp(x,y,bubble.width,bubble.height,viewWidth,viewHeight,margin) } }
            .distinct().filter { (x,y) -> placed.none { overlaps(x,y,bubble.width,bubble.height,it,gap) } }
            .minByOrNull { (x,y) -> (x-preferredLeft)*(x-preferredLeft)+(y-preferredTop)*(y-preferredTop) }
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
