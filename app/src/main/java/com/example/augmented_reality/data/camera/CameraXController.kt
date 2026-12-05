package com.example.augmented_reality.data.camera

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.WindowManager
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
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
    private var boundOwner: LifecycleOwner? = null
    private var boundPreview: PreviewView? = null
    private var previewUseCase: Preview? = null
    private var analysisUseCase: ImageAnalysis? = null
    private var displayListener: DisplayManager.DisplayListener? = null

    fun bind(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        ensureDisplayListener()
        boundOwner = lifecycleOwner
        boundPreview = previewView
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
                    frontCamera = preferFront,
                    message = "화면이 준비되면 카메라를 다시 시도해 주세요.",
                )
                return@launch
            }
            try {
                val provider = ProcessCameraProvider.getInstance(previewView.context).await()
                if (generation != this@CameraXController.generation) return@launch
                val hasBackCamera = hasCamera(provider, CameraSelector.DEFAULT_BACK_CAMERA, "후면")
                val hasFrontCamera = hasCamera(provider, CameraSelector.DEFAULT_FRONT_CAMERA, "전면")
                val useFront = when {
                    preferFront && hasFrontCamera -> true
                    !preferFront && hasBackCamera -> false
                    hasFrontCamera -> true
                    else -> false
                }
                if (preferFront && !hasFrontCamera) preferFront = false
                val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                faces.setMirrored(useFront)
                val rotation = currentRotation(previewView)
                var lastError: Exception? = null
                for (mode in AnalysisMode.entries) {
                    if (generation != this@CameraXController.generation) return@launch
                    try {
                        val preview = Preview.Builder().build().also { useCase ->
                            useCase.targetRotation = rotation
                            useCase.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        provider.unbindAll()
                        val analysis = if (mode == AnalysisMode.PREVIEW_ONLY) {
                            null
                        } else {
                            buildAnalysis(mode, rotation)
                        }
                        if (analysis == null) {
                            provider.bindToLifecycle(lifecycleOwner, selector, preview)
                        } else {
                            provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                        }
                        previewUseCase = preview
                        analysisUseCase = analysis
                        scheduleRotationRefresh(previewView, generation)
                        val cameraName = if (useFront) "전면 카메라" else "후면 카메라"
                        _status.value = CameraStatus(
                            running = true,
                            frontCamera = useFront,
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
                    frontCamera = useFront,
                    message = cameraFailureMessage(lastError),
                )
            } catch (error: Exception) {
                Log.e(TAG, "카메라 연결에 실패했습니다.", error)
                if (generation == this@CameraXController.generation) {
                    _status.value = CameraStatus(
                        running = false,
                        frontCamera = preferFront,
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
        if (mode == AnalysisMode.LIMITED) {
            builder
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
        LIMITED,
        DEFAULT,
        PREVIEW_ONLY,
    }

    fun refreshRotation() {
        val view = boundPreview ?: return
        applyTargetRotation(currentRotation(view))
        view.requestLayout()
    }

    fun toggleCamera() {
        setFrontCamera(!preferFront)
    }

    fun setFrontCamera(front: Boolean) {
        if (preferFront == front) return
        preferFront = front
        faces.reset()
        val owner = boundOwner
        val preview = boundPreview
        if (owner != null && preview != null) bind(owner, preview)
    }

    private fun hasCamera(provider: ProcessCameraProvider, selector: CameraSelector, label: String): Boolean {
        return try {
            provider.hasCamera(selector)
        } catch (error: Exception) {
            Log.w(TAG, "$label 카메라를 확인하지 못했습니다.", error)
            false
        }
    }

    fun unbind() {
        generation += 1
        bindJob?.cancel()
        previewUseCase = null
        analysisUseCase = null
        boundOwner = null
        boundPreview = null
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                future.get().unbindAll()
            } catch (error: Exception) {
                Log.w(TAG, "카메라 해제에 실패했습니다.", error)
            }
        }, ContextCompat.getMainExecutor(context))
        _status.value = CameraStatus(frontCamera = preferFront)
    }

    fun shutdown() {
        displayListener?.let { listener ->
            val manager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            manager.unregisterDisplayListener(listener)
        }
        displayListener = null
        unbind()
        faces.shutdown()
    }

    private fun ensureDisplayListener() {
        if (displayListener != null) return
        val manager = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                val view = boundPreview ?: return
                val display = view.display ?: return
                if (display.displayId != displayId) return
                view.post {
                    if (boundPreview !== view) return@post
                    applyTargetRotation(display.rotation)
                    view.requestLayout()
                }
            }
        }
        displayListener = listener
        manager.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    private fun scheduleRotationRefresh(view: PreviewView, generation: Int) {
        val refresh = Runnable {
            if (generation != this.generation) return@Runnable
            applyTargetRotation(currentRotation(view))
            view.requestLayout()
        }
        view.post(refresh)
        view.postDelayed(refresh, 250)
    }

    private fun applyTargetRotation(rotation: Int) {
        previewUseCase?.targetRotation = rotation
        analysisUseCase?.targetRotation = rotation
    }

    private fun currentRotation(view: PreviewView): Int {
        view.display?.rotation?.let { return it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            view.context.display?.rotation?.let { return it }
        }
        val windowManager = view.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        @Suppress("DEPRECATION")
        return windowManager.defaultDisplay.rotation
    }

    private companion object {
        const val TAG = "ArHearingCamera"
    }
}
