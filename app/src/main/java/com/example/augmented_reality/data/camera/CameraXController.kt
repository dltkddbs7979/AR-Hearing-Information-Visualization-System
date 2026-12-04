package com.example.augmented_reality.data.camera

import android.content.Context
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.concurrent.futures.await
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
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
    private var preferFront = false

    fun switchCamera(owner: LifecycleOwner, view: PreviewView) { preferFront = !preferFront; bind(owner,view) }

    fun bind(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        val generation = ++this.generation
        bindJob?.cancel()
        if (!previewView.isAttachedToWindow) {
            previewView.post {
                if (generation == this.generation) {
                    bindAttached(lifecycleOwner, previewView, generation)
                }
            }
            return
        }
        bindAttached(lifecycleOwner, previewView, generation)
    }

    private fun bindAttached(
        lifecycleOwner: LifecycleOwner,
        previewView: PreviewView,
        generation: Int,
    ) {
        bindJob = scope.launch {
            if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                _status.value = CameraStatus(
                    running = false,
                    message = "화면이 준비되면 카메라를 다시 시도해 주세요.",
                )
                return@launch
            }
            try {
                val provider = ProcessCameraProvider.getInstance(previewView.context).await()
                if (generation != this@CameraXController.generation) return@launch
                val hasBackCamera = try {
                    provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                } catch (error: Exception) {
                    Log.w(TAG, "후면 카메라를 확인하지 못했습니다.", error)
                    false
                }
                val useBack = hasBackCamera && (!preferFront || !provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA))
                val selector = if (useBack) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                faces.setMirrored(!useBack)
                val rotation = previewView.display?.rotation ?: Surface.ROTATION_0
                var lastError: Exception? = null
                for (mode in AnalysisMode.entries) {
                    if (generation != this@CameraXController.generation) return@launch
                    try {
                        val previewBuilder = Preview.Builder()
                        if (mode == AnalysisMode.HIGH || mode == AnalysisMode.MEDIUM) previewBuilder.setResolutionSelector(ResolutionSelector.Builder().setAspectRatioStrategy(AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY).build())
                        val preview = previewBuilder.build().also { useCase ->
                            useCase.targetRotation = rotation
                            useCase.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        provider.unbindAll()
                        if (mode == AnalysisMode.PREVIEW_ONLY) {
                            provider.bindToLifecycle(lifecycleOwner, selector, preview)
                        } else {
                            val analysis = buildAnalysis(mode, rotation)
                            provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                        }
                        val cameraName = if (useBack) "후면 카메라" else "전면 카메라"
                        _status.value = CameraStatus(
                            running = true,
                            message = if (mode == AnalysisMode.PREVIEW_ONLY) {
                                "$cameraName. 이 기기에서는 얼굴 분석 없이 화면만 표시합니다."
                            } else {
                                cameraName
                            },
                        )
                        return@launch
                    } catch (error: Exception) {
                        lastError = error
                        Log.e(TAG, "카메라 연결 시도($mode)에 실패했습니다.", error)
                    }
                }
                _status.value = CameraStatus(
                    running = false,
                    message = cameraFailureMessage(lastError),
                )
            } catch (error: Exception) {
                Log.e(TAG, "카메라 연결에 실패했습니다.", error)
                if (generation == this@CameraXController.generation) {
                    _status.value = CameraStatus(
                        running = false,
                        message = cameraFailureMessage(error),
                    )
                }
            }
        }
    }

    private fun buildAnalysis(mode: AnalysisMode, rotation: Int): ImageAnalysis {
        val builder = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setTargetRotation(rotation)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
        if (mode != AnalysisMode.DEFAULT && mode != AnalysisMode.PREVIEW_ONLY) {
            builder
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setAspectRatioStrategy(if (mode == AnalysisMode.HIGH || mode == AnalysisMode.MEDIUM) AspectRatioStrategy.RATIO_16_9_FALLBACK_AUTO_STRATEGY else AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                when (mode) {
                                    AnalysisMode.HIGH -> Size(1920,1080)
                                    AnalysisMode.MEDIUM -> Size(1280,720)
                                    else -> Size(640,480)
                                },
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER,
                            ),
                        )
                        .build(),
                )

        }
        return builder.build().also { analysis ->
            analysis.setAnalyzer(faces.executor(), faces.createAnalyzer())
        }
    }

    private fun cameraFailureMessage(error: Exception?): String {
        val detail = error?.message?.take(120).orEmpty()
        return if (detail.isBlank()) {
            "카메라를 시작할 수 없습니다."
        } else {
            "카메라를 시작할 수 없습니다. $detail"
        }
    }

    private enum class AnalysisMode {
        HIGH,
        MEDIUM,
        LIMITED,
        DEFAULT,
        PREVIEW_ONLY,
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
