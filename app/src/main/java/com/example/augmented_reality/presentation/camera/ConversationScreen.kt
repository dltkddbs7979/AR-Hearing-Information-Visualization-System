package com.example.augmented_reality.presentation.camera

import android.Manifest
import android.content.pm.PackageManager
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.augmented_reality.R
import com.example.augmented_reality.domain.model.DirectionCapability
import com.example.augmented_reality.domain.model.EstimationMethod
import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.presentation.overlay.ArOverlay
import com.example.augmented_reality.presentation.overlay.SubtitleBubble
import com.example.augmented_reality.presentation.theme.Amber
import com.example.augmented_reality.presentation.theme.Coral
import com.example.augmented_reality.presentation.theme.Ink

@Composable
fun ConversationScreen(
    onClose: () -> Unit,
    viewModel: ConversationViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val orientation = LocalConfiguration.current.orientation
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    val cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    val latestPreview = rememberUpdatedState(previewView)
    val latestCameraGranted = rememberUpdatedState(cameraGranted)
    LaunchedEffect(Unit) {
        if (cameraGranted && micGranted) viewModel.startSession()
    }
    LaunchedEffect(previewView, orientation, cameraGranted) {
        val view = previewView ?: return@LaunchedEffect
        if (cameraGranted && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            viewModel.bindCamera(lifecycleOwner, view)
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.stopSession()
            if (event == Lifecycle.Event.ON_RESUME && latestCameraGranted.value) {
                if (micGranted) viewModel.startSession()
                latestPreview.value?.let { view ->
                    viewModel.bindCamera(lifecycleOwner, view)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.stopSession()
        }
    }

    var panelHeight by remember { mutableStateOf(0) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        if (cameraGranted) {
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        previewView = this
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .onViewSize(viewModel),
            ) {
                val bottomInset = panelHeight.toFloat()
                ArOverlay(
                    faces = ui.faces,
                    anchors = ui.anchors,
                    activeTrackId = ui.match?.trackId,
                    showTrackIds = ui.settings.debugMode,
                    fontSizeSp = ui.settings.fontSizeSp,
                    backgroundAlpha = ui.settings.backgroundAlpha,
                    bottomInsetPx = bottomInset,
                )
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { panelHeight = it.height }
                .fillMaxWidth()
                .background(Ink.copy(alpha = 0.88f))
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!cameraGranted || !micGranted) {
                Text(
                    stringResource(R.string.permission_body),
                    color = Coral,
                )
            }
            if (ui.camera.message.isNotBlank() && !ui.camera.running) {
                Text(ui.camera.message, color = Coral)
                val view = previewView
                if (cameraGranted && view != null) {
                    Button(onClick = { viewModel.bindCamera(lifecycleOwner, view) }) {
                        Text("카메라 다시 시도")
                    }
                }
            }
            if (ui.settings.debugMode) {
                Text(ui.modelStatus, color = Amber, fontSize = 12.sp)
                if (ui.verificationNote.isNotBlank()) Text(ui.verificationNote, color = Color.White, fontSize = 12.sp)
            }
            val unassigned = ui.anchors.filter { it.isGlobal }.sortedByDescending { it.timestamp }
            if (unassigned.isNotEmpty()) {
                Text("화자 미확인", color = Color(0xFFB7C3CE), fontSize = 11.sp)
                Column(Modifier.fillMaxWidth().heightIn(max = 112.dp).verticalScroll(rememberScrollState())) {
                    unassigned.forEach { anchor ->
                        SubtitleBubble(text = anchor.text, isFinal = anchor.isFinal,
                            fontSizeSp = (ui.settings.fontSizeSp * 0.7f).coerceAtLeast(12f),
                            backgroundAlpha = ui.settings.backgroundAlpha,
                            modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            if (ui.recognition.recoverable) {
                Button(onClick = viewModel::retryRecognition) {
                    Text(stringResource(R.string.retry_recognition))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    if (ui.settings.debugMode || ui.recognition.recoverable) {
                        Text(statusLine(ui), color = Color.White, fontSize = 12.sp)
                        Text(speakerLine(ui), color = Color(0xFFB7C3CE), fontSize = 11.sp)
                    }
                }
                Button(onClick = { previewView?.let { viewModel.switchCamera(lifecycleOwner,it) } }) { Text("전환") }
                Button(
                    onClick = onClose,
                    colors = ButtonDefaults.buttonColors(containerColor = Amber),
                ) {
                    Text(stringResource(R.string.end_conversation))
                }
            }
            if (ui.settings.debugMode) {
                Text(
                    text = debugText(ui),
                    color = Color(0xFFD5E2EA),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xCC071018), RoundedCornerShape(10.dp))
                        .padding(8.dp),
                )
            }
        }
        Text(
            text = stringResource(R.string.project_title),
            color = Color.White,
            fontSize = 14.sp,
            modifier = Modifier
                .statusBarsPadding()
                .padding(16.dp)
                .background(Ink.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

private fun Modifier.onViewSize(viewModel: ConversationViewModel): Modifier {
    return this.then(
        onSizeChanged { size ->
            viewModel.onViewSize(size.width.toFloat(), size.height.toFloat())
        },
    )
}

private fun statusLine(ui: ConversationUiState): String {
    val recognition = ui.recognition.message.ifBlank { "음성 인식 대기" }
    return "$recognition · 영상 화자 탐지"
}

private fun speakerLine(ui: ConversationUiState): String {
    val match = ui.match ?: return "아직 연결할 발화가 없습니다."
    val who = when (match.matchingStatus) {
        MatchingStatus.MATCHED -> if(match.contentVerified) "문장 일치 #${match.trackId} (실험)" else "추정 화자 #${match.trackId}"
        MatchingStatus.GLOBAL_MODE -> "일반 자막 모드"
        MatchingStatus.AMBIGUOUS -> "후보가 비슷해 화자를 확정하지 않음"
        MatchingStatus.LOW_CONFIDENCE -> "신뢰도가 낮아 화자를 확정하지 않음"
        MatchingStatus.DIRECTION_UNAVAILABLE -> "화자 근거 부족 · 일반 자막"
        MatchingStatus.NO_FACE -> "얼굴이 없어 일반 자막"
        MatchingStatus.COORDINATE_INVALID -> "화면 좌표가 아직 준비되지 않음"
    }
    return "$who · 점수 ${(match.matchingConfidence * 100).toInt()}/100"
}

private fun debugText(ui: ConversationUiState): String {
    val faces = ui.faces.joinToString("\n") { face ->
        "id=${face.trackId} state=${face.state} center=${face.screenCenterX?.toInt()},${face.screenCenterY?.toInt()} hits=${face.hitCount} lip=${face.lipFeatures != null} mouthROI=${face.mouthBox != null} width=${face.boundingBox.width.toInt()}"
    }
    return buildString {
        appendLine("faces=${ui.frameStats.faceCount} fps=${"%.1f".format(ui.frameStats.fps)} process=${ui.frameStats.lastProcessMs}ms")
        appendLine("analysis=${ui.frameStats.analysisWidth}x${ui.frameStats.analysisHeight} rot=${ui.frameStats.rotationDegrees}")
        appendLine("${ui.frameStats.detectorMode} / lips=${ui.faces.count { it.lipFeatures != null }}")
        appendLine("RMS correlation=${ui.rmsUsed} scores=${ui.lipScores.mapValues { (it.value*100).toInt() }}")
        appendLine("match=${ui.match?.matchingStatus} track=${ui.match?.trackId}")
        appendLine("STT callback→state=${ui.callbackToUiMs}ms / verification=${ui.verificationMs}ms")
        if (faces.isNotBlank()) append(faces)
    }
}
