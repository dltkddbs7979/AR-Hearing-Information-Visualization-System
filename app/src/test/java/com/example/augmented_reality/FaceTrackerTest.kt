package com.example.augmented_reality

import com.example.augmented_reality.core.vision.FaceTracker
import com.example.augmented_reality.domain.model.BoundingBox
import com.example.augmented_reality.domain.model.Detection
import com.example.augmented_reality.domain.model.TrackState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceTrackerTest {
    private val tracker = FaceTracker(lostHoldMs = 900L)

    @Test
    fun smallMovementKeepsTheSameTrackId() {
        val first = tracker.update(listOf(detection(0f, 0f, 80f, 80f)), timestampMs = 0L, 640, 480)
        val second = tracker.update(listOf(detection(12f, 4f, 92f, 84f)), timestampMs = 40L, 640, 480)
        assertEquals(1, second.size)
        assertEquals(first.first().trackId, second.first().trackId)
        assertEquals(TrackState.ACTIVE, second.first().state)
    }

    @Test
    fun twoFacesKeepIdsWhenDetectionOrderChanges() {
        val first = tracker.update(
            listOf(detection(0f, 0f, 70f, 80f), detection(300f, 0f, 370f, 80f)),
            timestampMs = 0L,
            640,
            480,
        )
        val leftId = first.minBy { it.centerX }.trackId
        val rightId = first.maxBy { it.centerX }.trackId
        val second = tracker.update(
            listOf(detection(304f, 2f, 374f, 82f), detection(6f, 2f, 76f, 82f)),
            timestampMs = 50L,
            640,
            480,
        )
        assertEquals(leftId, second.minBy { it.centerX }.trackId)
        assertEquals(rightId, second.maxBy { it.centerX }.trackId)
    }

    @Test
    fun temporaryLossKeepsTheTrackThenExpires() {
        val created = tracker.update(listOf(detection(20f, 20f, 100f, 110f)), timestampMs = 1_000L, 640, 480)
        val lost = tracker.update(emptyList(), timestampMs = 1_400L, 640, 480)
        assertEquals(TrackState.TEMPORARILY_LOST, lost.first().state)
        assertEquals(created.first().trackId, lost.first().trackId)
        val returned = tracker.update(listOf(detection(24f, 22f, 104f, 112f)), timestampMs = 1_700L, 640, 480)
        assertEquals(created.first().trackId, returned.first().trackId)
        val expired = tracker.update(emptyList(), timestampMs = 3_000L, 640, 480)
        assertTrue(expired.isEmpty())
    }

    @Test
    fun sourceTrackingIdIsPreferred() {
        val first = tracker.update(
            listOf(detection(0f, 0f, 40f, 40f, sourceId = 7)),
            timestampMs = 0L,
            320,
            240,
        )
        val second = tracker.update(
            listOf(detection(180f, 0f, 220f, 40f, sourceId = 7)),
            timestampMs = 30L,
            320,
            240,
        )
        assertEquals(first.first().trackId, second.first().trackId)
    }

    private fun detection(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        sourceId: Int? = null,
    ) = Detection(
        box = BoundingBox(left, top, right, bottom),
        sourceTrackingId = sourceId,
        confidence = 0.9f,
    )
}
