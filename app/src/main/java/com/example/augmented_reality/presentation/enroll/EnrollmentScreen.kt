package com.example.augmented_reality.presentation.enroll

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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.augmented_reality.presentation.theme.Amber
import com.example.augmented_reality.presentation.theme.Coral
import com.example.augmented_reality.presentation.theme.Ink

@Composable
fun EnrollmentScreen(
    onBack: () -> Unit,
    viewModel: EnrollmentViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    var previewView by remember { mutableStateOf<PreviewView?>(null) }
    val cameraGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED
    val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    val latestPreview = rememberUpdatedState(previewView)

    LaunchedEffect(Unit) { viewModel.start() }
    LaunchedEffect(previewView, cameraGranted) {
        val view = previewView ?: return@LaunchedEffect
        if (cameraGranted && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            viewModel.bindCamera(lifecycleOwner, view)
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && cameraGranted) {
                latestPreview.value?.let { viewModel.bindCamera(lifecycleOwner, it) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.unbindCamera()
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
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
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Ink.copy(alpha = 0.9f))
                .navigationBarsPadding()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("목소리·얼굴 등록", color = Amber, fontSize = 16.sp)
            Text(ui.message, color = Color.White, fontSize = 14.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ui.slots.forEach { slot ->
                    val selected = slot.index == ui.selectedSlot
                    Button(
                        onClick = { viewModel.selectSlot(slot.index) },
                        enabled = !ui.enrolling,
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) Amber else Color(0xFF243040),
                        ),
                    ) {
                        Text("${slot.index}\n${if (slot.saved) "저장됨" else "비어 있음"}")
                    }
                }
            }
            if (!cameraGranted || !micGranted) {
                Text("카메라와 마이크 권한이 필요합니다.", color = Coral, fontSize = 13.sp)
            }
            if (ui.camera.message.isNotBlank() && !ui.camera.running) {
                Text(ui.camera.message, color = Coral, fontSize = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = viewModel::enroll,
                    enabled = cameraGranted && micGranted && !ui.enrolling,
                    colors = ButtonDefaults.buttonColors(containerColor = Amber),
                ) {
                    Text(if (ui.enrolling) "듣는 중" else "목소리 ${ui.selectedSlot} 저장")
                }
                if (ui.slots.any { it.index == ui.selectedSlot && it.saved }) {
                    Button(onClick = viewModel::clearSelected, enabled = !ui.enrolling) {
                        Text("이 칸 지우기")
                    }
                }
                Button(onClick = onBack, enabled = !ui.enrolling) {
                    Text("돌아가기")
                }
            }
        }
        Text(
            text = "등록은 대화와 따로 저장됩니다",
            color = Color.White,
            fontSize = 13.sp,
            modifier = Modifier
                .statusBarsPadding()
                .padding(16.dp)
                .background(Ink.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}
