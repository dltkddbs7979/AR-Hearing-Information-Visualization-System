package com.example.augmented_reality.data.camera

import android.content.Context
import android.util.Log
import android.util.Size
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.augmented_reality.domain.model.CameraStatus
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Singleton
class CameraXController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val faces: FaceRepositoryImpl,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _status = MutableStateFlow(CameraStatus())
    val status: StateFlow<CameraStatus> = _status
    private var generation = 0
    private var bindJob: Job? = null

    fun bind(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        val generation = ++this.generation
        bindJob?.cancel()
        bindJob = scope.launch {
            try {
                val provider = ProcessCameraProvider.getInstance(context).await()
                if (generation != this@CameraXController.generation) return@launch
                val preview = Preview.Builder().build().also { useCase ->
                    useCase.setSurfaceProvider(previewView.surfaceProvider)
                }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setResolutionSelector(
                        ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                ResolutionStrategy(
                                    Size(640, 480),
                                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                                ),
                            )
                            .build(),
                    )
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build()
                analysis.setAnalyzer(faces.executor(), faces.createAnalyzer())
                val hasBackCamera = try {
                    provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                } catch (error: Exception) {
                    Log.w(TAG, "후면 카메라를 확인하지 못했습니다.", error)
                    false
                }
                val selector = if (hasBackCamera) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                faces.setMirrored(!hasBackCamera)
                previewView.display?.rotation?.let { rotation ->
                    preview.targetRotation = rotation
                    analysis.targetRotation = rotation
                }
                provider.unbindAll()
                if (generation != this@CameraXController.generation) return@launch
                provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                _status.value = CameraStatus(
                    running = true,
                    message = if (hasBackCamera) "후면 카메라" else "전면 카메라",
                )
            } catch (error: Exception) {
                Log.e(TAG, "카메라 연결에 실패했습니다.", error)
                if (generation == this@CameraXController.generation) {
                    _status.value = CameraStatus(
                        running = false,
                        message = "카메라를 시작할 수 없습니다.",
                    )
                }
            }
        }
    }

    fun unbind() {
        generation += 1
        bindJob?.cancel()
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                future.get().unbindAll()
            } catch (error: Exception) {
                Log.w(TAG, "카메라 해제에 실패했습니다.", error)
            }
        }, ContextCompat.getMainExecutor(context))
        _status.value = CameraStatus()
    }

    fun shutdown() {
        unbind()
        faces.shutdown()
    }

    private companion object {
        const val TAG = "ArHearingCamera"
    }
}
