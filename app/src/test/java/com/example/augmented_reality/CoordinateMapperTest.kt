package com.example.augmented_reality

import com.example.augmented_reality.core.coordinate.CoordinateMapper
import com.example.augmented_reality.domain.model.BoundingBox
import com.example.augmented_reality.domain.model.PreviewScale
import com.example.augmented_reality.domain.model.ViewGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoordinateMapperTest {
    @Test
    fun sameAspectMapsCenterToCenter() {
        val geometry = geometry(imageWidth = 100, imageHeight = 100, viewWidth = 200f, viewHeight = 200f)
        val mapped = CoordinateMapper.mapBox(BoundingBox(40f, 40f, 60f, 60f), geometry)!!
        assertEquals(80f, mapped.left, 0.01f)
        assertEquals(120f, mapped.right, 0.01f)
        assertEquals(100f, mapped.centerX, 0.01f)
        assertEquals(100f, mapped.centerY, 0.01f)
    }

    @Test
    fun fillCenterCropsTheWideAxis() {
        val geometry = geometry(imageWidth = 200, imageHeight = 100, viewWidth = 100f, viewHeight = 100f)
        val center = CoordinateMapper.mapPoint(100f, 50f, geometry)!!
        assertEquals(50f, center.first, 0.01f)
        assertEquals(50f, center.second, 0.01f)
        val leftEdge = CoordinateMapper.mapPoint(0f, 50f, geometry)!!
        assertTrue(leftEdge.first < 0f)
    }

    @Test
    fun mirrorFlipsHorizontalPosition() {
        val geometry = geometry(
            imageWidth = 100,
            imageHeight = 100,
            viewWidth = 100f,
            viewHeight = 100f,
            mirrored = true,
        )
        val mapped = CoordinateMapper.mapPoint(10f, 20f, geometry)!!
        assertEquals(90f, mapped.first, 0.01f)
        assertEquals(20f, mapped.second, 0.01f)
    }

    @Test
    fun rotationSwapsUprightDimensions() {
        val geometry = geometry(
            imageWidth = 640,
            imageHeight = 480,
            viewWidth = 480f,
            viewHeight = 640f,
            rotation = 90,
        )
        assertEquals(480, geometry.uprightWidth)
        assertEquals(640, geometry.uprightHeight)
        val center = CoordinateMapper.mapPoint(240f, 320f, geometry)!!
        assertEquals(240f, center.first, 0.01f)
        assertEquals(320f, center.second, 0.01f)
    }

    @Test
    fun faceAzimuthIsZeroAtCenterAndNegativeOnTheLeft() {
        val geometry = geometry(imageWidth = 100, imageHeight = 100, viewWidth = 100f, viewHeight = 100f)
        val center = CoordinateMapper.faceAzimuthDegrees(50f, geometry)!!
        val left = CoordinateMapper.faceAzimuthDegrees(0f, geometry)!!
        val right = CoordinateMapper.faceAzimuthDegrees(100f, geometry)!!
        assertEquals(0f, center, 0.01f)
        assertTrue(left < 0f)
        assertTrue(right > 0f)
        assertEquals(-left, right, 0.01f)
    }

    private fun geometry(
        imageWidth: Int,
        imageHeight: Int,
        viewWidth: Float,
        viewHeight: Float,
        rotation: Int = 0,
        mirrored: Boolean = false,
    ) = ViewGeometry(
        analysisWidth = imageWidth,
        analysisHeight = imageHeight,
        rotationDegrees = rotation,
        viewWidth = viewWidth,
        viewHeight = viewHeight,
        mirrored = mirrored,
        scale = PreviewScale.FILL_CENTER,
    )
}
