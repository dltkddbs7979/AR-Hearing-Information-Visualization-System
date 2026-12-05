package com.example.augmented_reality.presentation.camera

import android.Manifest
import android.content.pm.PackageManager
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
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
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalDensity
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
import com.example.augmented_reality.domain.model.SubtitleMode
import com.example.augmented_reality.presentation.overlay.ArOverlay
import com.example.augmented_reality.presentation.overlay.SubtitleBubble
import com.example.augmented_reality.presentation.theme.Amber
import com.example.augmented_reality.presentation.theme.Coral
import com.example.augmented_reality.presentation.theme.Ink
import com.example.augmented_reality.presentation.theme.PanelRaised

@Composable
fun ConversationScreen(
    onClose: () -> Unit,
    viewModel: ConversationViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val orientation = LocalConfiguration.current.orientation
    val density = LocalDensity.current
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    val cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    val latestPreview = rememberUpdatedState(previewView)
    val latestCameraGranted = rememberUpdatedState(cameraGranted)
    LaunchedEffect(Unit) {
        if (micGranted) viewModel.startSession()
    }
    LaunchedEffect(previewView, cameraGranted) {
        val view = previewView ?: return@LaunchedEffect
        if (cameraGranted && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            viewModel.bindCamera(lifecycleOwner, view)
        }
    }
    LaunchedEffect(orientation) {
        viewModel.refreshCameraRotation()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && latestCameraGranted.value) {
                latestPreview.value?.let { view ->
                    viewModel.bindCamera(lifecycleOwner, view)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.unbindCamera()
        }
    }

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
                val bottomInset = with(density) { if (ui.listening) 210.dp.toPx() else 320.dp.toPx() }
                ArOverlay(
                    faces = ui.faces,
                    anchors = ui.anchors,
                    activeTrackId = ui.match?.trackId,
                    showTrackIds = ui.settings.debugMode,
                    namesByTrack = ui.namesByTrack,
                    fontSizeSp = ui.settings.fontSizeSp,
                    backgroundAlpha = ui.settings.backgroundAlpha,
                    bottomInsetPx = bottomInset,
                )
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Ink.copy(alpha = 0.88f))
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MatchReadoutCard(ui.matchReadout, enrolled = ui.enrolledCount > 0)
            if (ui.matchingNote.isNotBlank()) {
                Text(ui.matchingNote, color = Amber, fontSize = 13.sp)
            }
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
            if (ui.settings.directionEstimationEnabled && ui.capability != DirectionCapability.SUPPORTED_MULTI_CHANNEL) {
                Text(
                    text = ui.audioNote.ifBlank { capabilityText(ui.capability) },
                    color = Amber,
                    fontSize = 13.sp,
                )
            } else if (ui.settings.directionEstimationEnabled && ui.direction.geometryAssumed && ui.audioNote.isNotBlank()) {
                Text(
                    text = ui.audioNote,
                    color = Amber,
                    fontSize = 13.sp,
                )
            }
            ui.anchors.filter { it.isGlobal }.forEach { anchor ->
                SubtitleBubble(
                    text = anchor.text,
                    isFinal = anchor.isFinal,
                    fontSizeSp = ui.settings.fontSizeSp,
                    backgroundAlpha = ui.settings.backgroundAlpha,
                    modifier = Modifier.fillMaxWidth(),
                )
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
                    Text(statusLine(ui), color = Color.White, fontSize = 14.sp)
                    Text(speakerLine(ui), color = Color(0xFFB7C3CE), fontSize = 12.sp)
                }
                Button(
                    onClick = onClose,
                    colors = ButtonDefaults.buttonColors(containerColor = Amber),
                ) {
                    Text(stringResource(R.string.end_conversation))
                }
                SubtitleModeButton(
                    speakerAnchored = ui.settings.subtitleMode == SubtitleMode.SPEAKER_ANCHORED,
                    onClick = viewModel::toggleSubtitleMode,
                    modifier = Modifier.padding(start = 8.dp),
                )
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
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.project_title),
                color = Color.White,
                fontSize = 14.sp,
                modifier = Modifier
                    .background(Ink.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
            if (cameraGranted) {
                Surface(
                    onClick = viewModel::toggleCamera,
                    shape = RoundedCornerShape(12.dp),
                    color = if (ui.camera.frontCamera) Amber else Ink.copy(alpha = 0.55f),
                    contentColor = if (ui.camera.frontCamera) Color(0xFF2A1D00) else Color.White,
                ) {
                    Text(
                        text = if (ui.camera.frontCamera) "후면" else "셀카",
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MatchReadoutCard(readout: MatchReadout, enrolled: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xCC071018), RoundedCornerShape(10.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text("매칭 값", color = Amber, fontSize = 12.sp)
        if (!enrolled) {
            Text("등록된 목소리·얼굴이 없습니다. 첫 화면에서 등록하세요.", color = Color.White, fontSize = 12.sp)
            return
        }
        val voice = if (readout.voiceSimilarity < 0f) "대기" else "${(readout.voiceSimilarity * 100).toInt()}%"
        val distance = if (readout.faceDistance < 0f) "대기" else "%.2f".format(readout.faceDistance)
        val verdict = when {
            readout.voiceRejected -> "OTHER"
            readout.accepted -> "일치"
            else -> "불일치"
        }
        Text("저장 ${readout.savedName.ifBlank { "-" }} · 판정 $verdict · 트랙 ${readout.trackId ?: "-"}", color = Color.White, fontSize = 12.sp)
        if (readout.modelLine.isNotBlank()) {
            Text(readout.modelLine, color = Color(0xFFFFD27A), fontSize = 12.sp)
        }
        Text("목소리 유사도 $voice · 피치 ${readout.livePitchHz.toInt()} / 저장 ${readout.storedPitchHz.toInt()} Hz", color = Color(0xFFD5E2EA), fontSize = 12.sp)
        Text("얼굴 거리 $distance (1.80 이하면 일치)", color = Color(0xFFD5E2EA), fontSize = 12.sp)
        Text(
            "비율 %.2f / 저장 %.2f · 입 %.2f / 저장 %.2f".format(
                readout.liveAspect,
                readout.storedAspect,
                readout.liveMouth,
                readout.storedMouth,
            ),
            color = Color(0xFFD5E2EA),
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun SubtitleModeButton(
    speakerAnchored: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = if (speakerAnchored) Amber else PanelRaised,
        contentColor = if (speakerAnchored) Color(0xFF2A1D00) else Color.White,
    ) {
        Text(
            text = if (speakerAnchored) "발화자" else "일반",
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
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

private fun capabilityText(capability: DirectionCapability): String = when (capability) {
    DirectionCapability.UNKNOWN -> "방향 추정 지원 여부를 확인하는 중입니다."
    DirectionCapability.SUPPORTED_MULTI_CHANNEL -> "다채널 방향 추정"
    DirectionCapability.UNSUPPORTED_SINGLE_CHANNEL ->
        "GCC-PHAT용 분리 채널이 없습니다. 화자 자막은 입 움직임과 음성 구간으로 계속 시도합니다."
    DirectionCapability.UNSUPPORTED_DUPLICATE_CHANNELS ->
        "두 채널이 같은 신호라 GCC-PHAT는 꺼집니다. 화자 자막은 입 움직임과 음성 구간으로 계속 시도합니다."
    DirectionCapability.FAILED -> "마이크를 열지 못했습니다. 얼굴 검출과 음성 인식은 가능한 범위에서 유지합니다."
}

private fun statusLine(ui: ConversationUiState): String {
    val recognition = ui.recognition.message.ifBlank { "음성 인식 대기" }
    return if (ui.direction.isValid) {
        "$recognition · 방위 ${ui.direction.azimuth.toInt()}°"
    } else {
        recognition
    }
}

private fun speakerLine(ui: ConversationUiState): String {
    val match = ui.match ?: return "아직 연결할 발화가 없습니다."
    val who = when (match.matchingStatus) {
        MatchingStatus.MATCHED -> ui.activeSpeakerName.ifBlank { "화자 #${match.trackId}" }
        MatchingStatus.GLOBAL_MODE -> "일반 자막 모드"
        MatchingStatus.AMBIGUOUS -> if (ui.enrolledCount >= 2) {
            "두 사람이 겹쳐 말해 한 얼굴에 붙이지 않음"
        } else {
            "후보가 비슷해 화자를 확정하지 않음"
        }
        MatchingStatus.LOW_CONFIDENCE -> "신뢰도가 낮아 화자를 확정하지 않음"
        MatchingStatus.DIRECTION_UNAVAILABLE -> "방향을 쓸 수 없어 일반 자막"
        MatchingStatus.NO_FACE -> "얼굴이 없어 일반 자막"
        MatchingStatus.COORDINATE_INVALID -> "화면 좌표가 아직 준비되지 않음"
        MatchingStatus.VOICE_INACTIVE -> "음성과 맞지 않아 일반 자막"
        MatchingStatus.MOUTH_REJECTED -> "입 모양이 불명확해 일반 자막"
    }
    return "$who · 점수 ${(match.matchingConfidence * 100).toInt()}%"
}

private fun debugText(ui: ConversationUiState): String {
    val faces = ui.faces.joinToString("\n") { face ->
        "id=${face.trackId} state=${face.state} q=${"%.2f".format(face.mouthQuality)} motion=${"%.3f".format(face.mouthMotionScore)} sustained=${face.mouthSustained} h=${face.boundingBox.height.toInt()} hits=${face.hitCount}"
    }
    val latency = if (ui.recognition.partialLatencyMs >= 0) "${ui.recognition.partialLatencyMs}ms" else "-"
    return buildString {
        appendLine("faces=${ui.frameStats.faceCount} fps=${"%.1f".format(ui.frameStats.fps)} process=${ui.frameStats.lastProcessMs}ms")
        appendLine("analysis=${ui.frameStats.analysisWidth}x${ui.frameStats.analysisHeight} rot=${ui.frameStats.rotationDegrees}")
        appendLine("asr=${ui.recognition.backend} onDevice=${ui.recognition.usingOnDevice} partialLatency=$latency")
        appendLine("vad=${ui.voice.active} rms=${"%.1f".format(ui.voice.rmsDb)} source=${ui.voice.source}")
        appendLine("azimuth=${ui.direction.azimuth} raw=${ui.direction.rawAzimuth} conf=${ui.direction.confidence}")
        appendLine("method=${ui.direction.estimationMethod} valid=${ui.direction.isValid} assumed=${ui.direction.geometryAssumed}")
        appendLine("capability=${ui.capability} source=${ui.profile?.selectedSource} ch=${ui.profile?.channelCount}")
        appendLine("match=${ui.match?.matchingStatus} track=${ui.match?.trackId} score=${ui.match?.matchingConfidence}")
        appendLine("speech=${ui.anchors.joinToString(" | ") { it.text }}")
        if (ui.direction.estimationMethod == EstimationMethod.GCC_PHAT) {
            appendLine("gcc-phat")
        }
        if (faces.isNotBlank()) append(faces)
    }
}
