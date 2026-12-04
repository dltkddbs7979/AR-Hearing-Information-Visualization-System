package com.example.augmented_reality.presentation.overlay

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.augmented_reality.core.matching.BubbleSpec
import com.example.augmented_reality.core.matching.SubtitleLayout
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.SubtitleAnchor
import com.example.augmented_reality.domain.model.TrackState
import com.example.augmented_reality.presentation.theme.Amber
import com.example.augmented_reality.presentation.theme.Aqua
import com.example.augmented_reality.presentation.theme.Foam

@Composable
fun ArOverlay(
    faces: List<FaceTrack>,
    anchors: List<SubtitleAnchor>,
    activeTrackId: Long?,
    showTrackIds: Boolean,
    fontSizeSp: Float,
    backgroundAlpha: Float,
    bottomInsetPx: Float,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            faces.forEach { face ->
                val box = face.screenBox ?: return@forEach
                val active = face.trackId == activeTrackId && face.state == TrackState.ACTIVE
                val color = when {
                    active -> Amber
                    face.state == TrackState.TEMPORARILY_LOST -> Color.White.copy(alpha = 0.35f)
                    else -> Foam.copy(alpha = 0.85f)
                }
                drawRoundRect(
                    color = color,
                    topLeft = Offset(box.left, box.top),
                    size = Size(box.width, box.height),
                    cornerRadius = CornerRadius(18f, 18f),
                    style = Stroke(width = if (active) 7f else 3f),
                )
            }
        }
        if (showTrackIds) {
            faces.forEach { face ->
                val box = face.screenBox ?: return@forEach
                Text(
                    text = "#${face.trackId}",
                    color = Aqua,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.offset {
                        IntOffset(box.left.toInt().coerceAtLeast(0), box.top.toInt().coerceAtLeast(0))
                    },
                )
            }
        }
        SubtitleLayer(
            anchors = anchors.filterNot { it.isGlobal }.groupBy { it.trackId }.values.map { group -> group.maxBy { it.timestamp } }.sortedByDescending { it.timestamp },
            faces = faces,
            fontSizeSp = fontSizeSp,
            backgroundAlpha = backgroundAlpha,
            bottomInsetPx = bottomInsetPx,
        )
    }
}

@Composable
private fun SubtitleLayer(
    anchors: List<SubtitleAnchor>,
    faces: List<FaceTrack>,
    fontSizeSp: Float,
    backgroundAlpha: Float,
    bottomInsetPx: Float,
) {
    val screenWidth = LocalConfiguration.current.screenWidthDp
    val screenWidthPx = with(LocalDensity.current) { screenWidth.dp.toPx() }.coerceAtLeast(1f)
    Layout(
        content = {
            anchors.forEach { anchor ->
                SubtitleBubble(
                    text = anchor.text,
                    attribution = if (anchor.contentVerified) null else "추정",
                    isFinal = anchor.isFinal,
                    fontSizeSp = fontSizeSp * ((faces.firstOrNull { it.trackId == anchor.trackId }?.screenBox?.width ?: screenWidthPx*.13f) / (screenWidthPx*.13f)).coerceIn(0.78f,1.25f),
                    modifier = Modifier.widthIn(max = (screenWidth * 0.48f).dp),
                    backgroundAlpha = backgroundAlpha,
                )
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val placeables = measurables.map { measurable ->
            measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        }
        val specs = anchors.zip(placeables).map { (anchor, placeable) ->
            BubbleSpec(
                id = anchor.speechId,
                anchorX = anchor.screenX,
                anchorY = anchor.screenY,
                width = placeable.width.toFloat(),
                height = placeable.height.toFloat(),
                isGlobal = false,
            )
        }
        val placed = SubtitleLayout.place(
            bubbles = specs,
            viewWidth = constraints.maxWidth.toFloat(),
            viewHeight = constraints.maxHeight.toFloat(),
            margin = 16f,
            bottomInset = bottomInsetPx,
        )
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEachIndexed { index, placeable ->
                val position = placed[index]
                if (position.visible) placeable.place(position.left.toInt(), position.top.toInt())
            }
        }
    }
}

@Composable
fun SubtitleBubble(
    text: String,
    isFinal: Boolean,
    fontSizeSp: Float,
    backgroundAlpha: Float,
    modifier: Modifier = Modifier,
    attribution: String? = null,
) {
    Box(
        modifier = modifier
            .padding(2.dp),
    ) {
        Surface(
            color = Color(0xFF071018).copy(alpha = backgroundAlpha),
            contentColor = Foam,
            shape = RoundedCornerShape(18.dp),
            shadowElevation = 6.dp,
        ) {
            Text(
                text = (attribution?.let { "$it\n" } ?: "") + text,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                fontSize = fontSizeSp.sp,
                fontWeight = if (isFinal) FontWeight.SemiBold else FontWeight.Medium,
                lineHeight = (fontSizeSp * 1.35f).sp,
            )
        }
    }
}
