package com.example.augmented_reality.presentation.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.augmented_reality.core.matching.SpeakerJudgeMode
import com.example.augmented_reality.domain.model.SubtitleMode
import com.example.augmented_reality.presentation.theme.Ink
import com.example.augmented_reality.presentation.theme.Panel

@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val cameraGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.CAMERA,
    ) == PackageManager.PERMISSION_GRANTED
    val micGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
    ) {
        Text("설정", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onBackground)
        Spacer(Modifier.height(8.dp))
        Text(
            "일반 자막은 화면 아래에 문장만 보여 줍니다. 화자 위치 자막은 입 움직임과 음성이 같은 시각에 맞는 얼굴 위에 붙이고, 확신할 수 없으면 일반 자막으로 내려갑니다.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        SectionTitle("자막 표시 모드")
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = settings.subtitleMode == SubtitleMode.GLOBAL,
                onClick = { viewModel.setMode(SubtitleMode.GLOBAL) },
                label = { Text("일반 자막") },
            )
            FilterChip(
                selected = settings.subtitleMode == SubtitleMode.SPEAKER_ANCHORED,
                onClick = { viewModel.setMode(SubtitleMode.SPEAKER_ANCHORED) },
                label = { Text("화자 위치 자막") },
            )
        }
        Spacer(Modifier.height(16.dp))
        SectionTitle("자막 글자 크기 ${settings.fontSizeSp.toInt()}sp")
        Slider(
            value = settings.fontSizeSp,
            onValueChange = viewModel::setFontSize,
            valueRange = 16f..32f,
        )
        SectionTitle("자막 배경 투명도 ${(settings.backgroundAlpha * 100).toInt()}%")
        Slider(
            value = settings.backgroundAlpha,
            onValueChange = viewModel::setAlpha,
            valueRange = 0.45f..0.95f,
        )
        SectionTitle("최종 자막 유지 ${settings.captionHoldMs / 1000}초")
        Slider(
            value = settings.captionHoldMs / 1000f,
            onValueChange = viewModel::setCaptionHoldSeconds,
            valueRange = 2f..12f,
        )
        SectionTitle("화자 판별")
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = settings.speakerJudge == SpeakerJudgeMode.LIP,
                onClick = { viewModel.setSpeakerJudge(SpeakerJudgeMode.LIP) },
                label = { Text("입술") },
            )
            FilterChip(
                selected = settings.speakerJudge == SpeakerJudgeMode.VOICE,
                onClick = { viewModel.setSpeakerJudge(SpeakerJudgeMode.VOICE) },
                label = { Text("목소리") },
            )
            FilterChip(
                selected = settings.speakerJudge == SpeakerJudgeMode.FUSION,
                onClick = { viewModel.setSpeakerJudge(SpeakerJudgeMode.FUSION) },
                label = { Text("목소리+입술") },
            )
        }
        Text(
            "따로 등록하지 않습니다. 한 사람만 말하는 구간을 대화 중에 기억하고, 같은 목소리가 반복될수록 그 얼굴에 더 가중치를 둡니다. 앱을 닫으면 지워집니다. 한국어 인식 음성은 기존처럼 CLOVA Speech로 전송됩니다.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(12.dp))
        SectionTitle("음성 인식 언어")
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = settings.languageTag == "ko-KR",
                onClick = { viewModel.setLanguage("ko-KR") },
                label = { Text("한국어") },
            )
            FilterChip(
                selected = settings.languageTag == "en-US",
                onClick = { viewModel.setLanguage("en-US") },
                label = { Text("English") },
            )
        }
        Spacer(Modifier.height(12.dp))
        ToggleRow(
            title = "GCC-PHAT 방향 추정",
            checked = settings.directionEstimationEnabled,
            onCheckedChange = viewModel::setDirectionEnabled,
        )
        Text(
            "기본은 꺼 둡니다. 켜면 음성 인식과 마이크가 겹칠 수 있습니다. 화자 자막은 이 스위치와 별도로 동작합니다.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        ToggleRow(
            title = "디버그 정보",
            checked = settings.debugMode,
            onCheckedChange = viewModel::setDebug,
        )
        ToggleRow(
            title = "스터디 시간 기록",
            checked = settings.studyLogEnabled,
            onCheckedChange = viewModel::setStudyLog,
        )
        Text(
            "켠 경우에만 자막 시각과 화자 번호를 기기에 남깁니다. 음성 원본과 대화 전문은 저장하지 않습니다.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "카메라 권한 ${if (cameraGranted) "허용" else "거부"} · 마이크 권한 ${if (micGranted) "허용" else "거부"}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
            Text("돌아가기")
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = MaterialTheme.colorScheme.secondary, modifier = Modifier.padding(bottom = 6.dp))
}

@Composable
private fun ToggleRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp)
            .background(Panel, RoundedCornerShape(14.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurface)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
