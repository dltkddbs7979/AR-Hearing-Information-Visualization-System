package com.example.augmented_reality.presentation.home

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.augmented_reality.R
import com.example.augmented_reality.presentation.theme.Amber
import com.example.augmented_reality.presentation.theme.Ink
import com.example.augmented_reality.presentation.theme.Panel

@Composable
fun HomeScreen(
    onStart: () -> Unit,
    onEnroll: (Int) -> Unit,
    onSettings: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val profile by viewModel.profile.collectAsStateWithLifecycle()
    val probing by viewModel.probing.collectAsStateWithLifecycle()
    val slots by viewModel.slots.collectAsStateWithLifecycle()
    var cameraGranted by remember { mutableStateOf(false) }
    var micGranted by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        cameraGranted = result[Manifest.permission.CAMERA] == true
        micGranted = result[Manifest.permission.RECORD_AUDIO] == true
        if (micGranted) viewModel.probe()
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                cameraGranted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CAMERA,
                ) == PackageManager.PERMISSION_GRANTED
                micGranted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (micGranted) viewModel.probe()
                viewModel.refreshPeople()
            }
        }
        viewModel.refreshPeople()
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink)
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.project_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
            text = stringResource(R.string.project_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "말하는 얼굴 위에 한국어 자막을 붙입니다. 입 움직임과 음성이 맞지 않거나 입이 잘 안 보이면 화면 아래 자막으로 둡니다.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        StatusCard(
            title = stringResource(R.string.camera_permission),
            value = if (cameraGranted) stringResource(R.string.permission_granted) else stringResource(R.string.permission_denied),
        )
        StatusCard(
            title = stringResource(R.string.mic_permission),
            value = if (micGranted) stringResource(R.string.permission_granted) else stringResource(R.string.permission_denied),
        )
        StatusCard(
            title = stringResource(R.string.direction_support),
            value = when {
                !micGranted -> "마이크 권한 후 확인합니다."
                probing -> "입력 장치와 채널을 확인하는 중입니다."
                else -> viewModel.capabilityLabel(profile?.capability)
            },
        )
        if (profile != null) {
            Text(
                text = "입력 ${profile?.channelCount ?: 0}채널 · ${profile?.sampleRate ?: 0}Hz · ${profile?.selectedSource}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        slots.forEach { slot ->
            VoiceSlotCard(
                index = slot.index,
                savedName = slot.name,
                enabled = cameraGranted && micGranted,
                onSave = {
                    if (cameraGranted && micGranted) {
                        onEnroll(slot.index)
                    } else {
                        permissionLauncher.launch(
                            arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
                        )
                    }
                },
                onClear = { viewModel.clearSlot(slot.index) },
            )
        }
        Button(
            onClick = {
                if (cameraGranted && micGranted) {
                    onStart()
                } else {
                    permissionLauncher.launch(
                        arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO),
                    )
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Amber),
        ) {
            Text(
                text = if (cameraGranted && micGranted) {
                    stringResource(R.string.start_conversation)
                } else {
                    stringResource(R.string.permission_grant)
                },
                fontWeight = FontWeight.Bold,
            )
        }
        OutlinedButton(
            onClick = onSettings,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp),
        ) {
            Text(stringResource(R.string.open_settings))
        }
        if (!cameraGranted || !micGranted) {
            OutlinedButton(
                onClick = {
                    val intent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null),
                    )
                    context.startActivity(intent)
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.permission_settings))
            }
        }
    }
}

@Composable
private fun VoiceSlotCard(
    index: Int,
    savedName: String?,
    enabled: Boolean,
    onSave: () -> Unit,
    onClear: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("목소리 $index", color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold)
        Text(
            text = if (savedName == null) "비어 있음. 이 칸에 얼굴과 목소리를 저장합니다." else "저장됨 · $savedName",
            color = MaterialTheme.colorScheme.onSurface,
        )
        Button(
            onClick = onSave,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Amber),
        ) {
            Text(
                when {
                    !enabled -> "권한 허용 후 저장"
                    savedName == null -> "이 칸에 저장"
                    else -> "이 칸 다시 저장"
                },
            )
        }
        if (savedName != null) {
            OutlinedButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) {
                Text("이 칸 지우기")
            }
        }
    }
}

@Composable
private fun StatusCard(title: String, value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel, RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) {
        Text(text = title, color = MaterialTheme.colorScheme.secondary, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        Text(text = value, color = MaterialTheme.colorScheme.onSurface)
    }
}
