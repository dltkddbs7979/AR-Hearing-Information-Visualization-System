package com.example.augmented_reality.presentation.camera

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.text.style.TextOverflow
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
    val landscape = orientation == Configuration.ORIENTATION_LANDSCAPE
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    var showDebug by remember { mutableStateOf(ui.settings.debugMode) }
    var panelHeightPx by remember { mutableFloatStateOf(0f) }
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
                ArOverlay(
                    faces = ui.faces,
                    anchors = ui.anchors,
                    activeTrackId = ui.match?.trackId,
                    showTrackIds = showDebug,
                    namesByTrack = ui.namesByTrack,
                    fontSizeSp = ui.settings.fontSizeSp,
                    backgroundAlpha = ui.settings.backgroundAlpha,
                    bottomInsetPx = panelHeightPx,
                )
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .onSizeChanged { panelHeightPx = it.height.toFloat() }
                .navigationBarsPadding()
                .padding(horizontal = if (landscape) 10.dp else 16.dp, vertical = if (landscape) 6.dp else 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (ui.pairingPrompt.isNotBlank()) {
                Text(
                    ui.pairingPrompt,
                    color = Color(0xFF071018),
                    fontSize = 16.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Amber, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            if (showDebug) {
                MatchReadoutCard(ui.matchReadout, enrolled = ui.enrolledCount > 0)
                if (ui.matchingNote.isNotBlank()) {
                    Text(ui.matchingNote, color = Amber, fontSize = 13.sp)
                }
                Text(speakerLine(ui), color = Color(0xFFB7C3CE), fontSize = 12.sp)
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
                modifier = Modifier
                    .align(Alignment.End)
                    .background(Ink.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = statusLine(ui),
                    color = Color.White,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = if (landscape) 140.dp else 180.dp),
                )
                SubtitleModeButton(
                    speakerAnchored = ui.settings.subtitleMode == SubtitleMode.SPEAKER_ANCHORED,
                    onClick = viewModel::toggleSubtitleMode,
                )
                Button(
                    onClick = onClose,
                    colors = ButtonDefaults.buttonColors(containerColor = Amber),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(stringResource(R.string.end_conversation), fontSize = 13.sp)
                }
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    onClick = viewModel::beginPairing,
                    shape = RoundedCornerShape(12.dp),
                    color = Ink.copy(alpha = 0.55f),
                    contentColor = Color.White,
                ) {
                    Text(
                        text = "연결",
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                Surface(
                    onClick = { showDebug = !showDebug },
                    shape = RoundedCornerShape(12.dp),
                    color = if (showDebug) Amber else Ink.copy(alpha = 0.55f),
                    contentColor = if (showDebug) Color(0xFF2A1D00) else Color.White,
                ) {
                    Text(
                        text = "디버그",
                        fontSize = 14.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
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
            Text("입 움직임으로 화자를 고릅니다. 목소리나 얼굴을 미리 저장하지 않습니다.", color = Color.White, fontSize = 12.sp)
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
        "id=${face.trackId} mar=${"%.3f".format(face.mar)} jaw=${if (face.jawOpen < 0f) "-" else "%.2f".format(face.jawOpen)} score=${"%.3f".format(face.mouthMotionScore)} sustained=${face.mouthSustained}"
    }
    val latency = if (ui.recognition.partialLatencyMs >= 0) "${ui.recognition.partialLatencyMs}ms" else "-"
    return buildString {
        appendLine("faces=${ui.frameStats.faceCount} detector=${ui.frameStats.detector.ifBlank { "-" }} fps=${"%.1f".format(ui.frameStats.fps)} process=${ui.frameStats.lastProcessMs}ms")
        appendLine("analysis=${ui.frameStats.analysisWidth}x${ui.frameStats.analysisHeight} rot=${ui.frameStats.rotationDegrees}")
        appendLine("engine=${ui.recognition.engine.ifBlank { ui.recognition.backend }} restarts=${ui.recognition.restartCount}")
        appendLine("partial=${latency} final=${if (ui.recognition.finalLatencyMs >= 0) "${ui.recognition.finalLatencyMs}ms" else "-"} onDevice=${if (ui.recognition.onDevicePartialMs >= 0) "${ui.recognition.onDevicePartialMs}ms" else "-"} service=${if (ui.recognition.servicePartialMs >= 0) "${ui.recognition.servicePartialMs}ms" else "-"}")
        appendLine("vad=${ui.voice.active} rms=${"%.1f".format(ui.voice.rmsDb)} cue=${ui.voice.cue}")
        appendLine("partialText=${ui.recognition.partialText}")
        appendLine("finalText=${ui.recognition.finalText}")
        if (ui.recognition.lastError.isNotBlank()) appendLine("lastError=${ui.recognition.lastError}")
        appendLine("azimuth=${ui.direction.azimuth} raw=${ui.direction.rawAzimuth} conf=${ui.direction.confidence}")
        appendLine("method=${ui.direction.estimationMethod} valid=${ui.direction.isValid} assumed=${ui.direction.geometryAssumed}")
        appendLine("capability=${ui.capability} source=${ui.profile?.selectedSource} ch=${ui.profile?.channelCount}")
        appendLine("speaker=${ui.activeSpeakerName.ifBlank { "-" }} match=${ui.match?.matchingStatus} track=${ui.match?.trackId} score=${ui.match?.matchingConfidence}")
        appendLine(ui.captionDebug)
        appendLine("engine=${ui.recognition.engine} session partial=${ui.recognition.partialText}")
        appendLine("speech=${ui.anchors.joinToString(" | ") { it.text }}")
        if (ui.direction.estimationMethod == EstimationMethod.GCC_PHAT) {
            appendLine("gcc-phat")
        }
        if (faces.isNotBlank()) append(faces)
    }
}
