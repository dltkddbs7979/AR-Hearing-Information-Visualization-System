package com.example.augmented_reality.data.recognition

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import com.example.augmented_reality.core.matching.continuedUtterance
import com.example.augmented_reality.core.util.MonotonicClock
import com.example.augmented_reality.domain.model.RecognitionPhase
import com.example.augmented_reality.domain.model.RecognitionStatus
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.VoiceActivity
import com.example.augmented_reality.domain.model.VoiceCue
import com.example.augmented_reality.domain.repository.SpeechRecognitionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Singleton
class SpeechRecognitionRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: MonotonicClock,
) : SpeechRecognitionRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _segment = MutableStateFlow<SpeechSegment?>(null)
    private val _status = MutableStateFlow(RecognitionStatus())
    private val _voice = MutableStateFlow(VoiceActivity())
    override val segment: StateFlow<SpeechSegment?> = _segment
    override val status: StateFlow<RecognitionStatus> = _status
    override val voice: StateFlow<VoiceActivity> = _voice

    private var recognizer: SpeechRecognizer? = null
    private var running = false
    private var listening = false
    private var languageTag = "ko-KR"
    private var usingOnDevice = false
    private var allowOnDevice = true
    private var onDeviceFailures = 0
    private var nextSpeechId = 1L
    private var activeSpeechId = 0L
    private var utteranceStart = 0L
    private var firstPartialAt = 0L
    private var partialLatencyMs = -1L
    private var finalLatencyMs = -1L
    private var onDevicePartialMs = -1L
    private var servicePartialMs = -1L
    private var restartCount = 0
    private var lastError = ""
    private var partialText = ""
    private var finalText = ""
    private var segmentedSession = false
    private var segmentedRejected = false
    private var modelDownloadStarted = false
    private var consecutiveFailures = 0
    private var restartJob: Job? = null
    private var lastText = ""
    private var ignoreThroughText: String? = null
    private var ignoreUntilMs = 0L
    private var cutting = false
    private var singleShot = false
    private var utteranceOpen = false
    private var sessionSerial = 0
    private var sessionId = "android-0"
    private var lastCallbackAt = 0L
    private var segmentMisses = 0
    private var heartbeatJob: Job? = null
    private var followJob: Job? = null
    private var lastPublishedFinal = ""
    private var lastPublishedFinalAt = 0L
    private var awaitingResult = false

    override fun start(languageTag: String) {
        this.languageTag = languageTag
        singleShot = false
        if (running) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _status.value = status(
                phase = RecognitionPhase.UNAVAILABLE,
                message = "이 기기에서 음성 인식 서비스를 사용할 수 없습니다.",
            )
            return
        }
        running = true
        consecutiveFailures = 0
        sessionSerial += 1
        sessionId = "android-$sessionSerial"
        createRecognizer()
        startListening()
    }

    override fun startUtterance(languageTag: String) {
        this.languageTag = languageTag
        restartJob?.cancel()
        singleShot = true
        utteranceOpen = true
        running = true
        consecutiveFailures = 0
        createRecognizer()
        startListening()
    }

    override fun updateLanguage(languageTag: String) {
        if (this.languageTag == languageTag) return
        this.languageTag = languageTag
        if (!running) return
        restartJob?.cancel()
        cancelRecognizer()
        scheduleRestart(delayMs = 300L, failure = false)
    }

    override fun retry() {
        consecutiveFailures = 0
        if (!running) {
            start(languageTag)
            return
        }
        restartJob?.cancel()
        cancelRecognizer()
        destroyRecognizer()
        scheduleRestart(delayMs = 450L, failure = false)
    }

    override fun cutUtterance() {
        if (!running) return
        val now = clock.elapsedRealtimeMs()
        val text = lastText
        val speechId = activeSpeechId
        val start = utteranceStart
        cutting = true
        ignoreThroughText = text.takeIf { it.isNotBlank() }
        ignoreUntilMs = now + 1_200L
        activeSpeechId = 0L
        lastText = ""
        firstPartialAt = 0L
        if (speechId != 0L && text.isNotBlank()) {
            _segment.value = SpeechSegment(
                speechId = speechId,
                recognizedText = text,
                startTimestamp = start,
                endTimestamp = now,
                recognitionConfidence = 0f,
                isFinal = true,
                confidenceKnown = false,
                sessionId = sessionId,
            )
            markSpeechInactive(now)
        }
        cancelRecognizer()
        if (singleShot) {
            finishSingleShot("화자 전환")
            return
        }
        scheduleRestart(delayMs = 80L, failure = false, minDelayMs = 80L)
    }

    override fun stop() {
        running = false
        listening = false
        singleShot = false
        utteranceOpen = false
        restartJob?.cancel()
        followJob?.cancel()
        heartbeatJob?.cancel()
        activeSpeechId = 0L
        markSpeechInactive(clock.elapsedRealtimeMs())
        try {
            recognizer?.stopListening()
        } catch (error: Exception) {
            Log.w(TAG, "음성 인식 중지에 실패했습니다.", error)
        }
        destroyRecognizer()
        _status.value = status(phase = RecognitionPhase.IDLE, message = "음성 인식 중지")
    }

    private fun createRecognizer() {
        destroyRecognizer()
        usingOnDevice = allowOnDevice &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
        recognizer = if (usingOnDevice) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }
        recognizer?.setRecognitionListener(listener)
        segmentedSession = !segmentedRejected && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        Log.i(TAG, "SpeechRecognizer onDevice=$usingOnDevice segmented=$segmentedSession language=$languageTag")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            queryKoreanSupport()
        }
    }

    private fun startListening() {
        if (!running || listening) return
        cutting = false
        if (recognizer == null) createRecognizer()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 2_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2_400L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_800L)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            if (usingOnDevice) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            if (segmentedSession) {
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, true)
            }
        }
        try {
            listening = true
            recognizer?.startListening(intent)
            touchRecognizer()
            _status.value = status(
                phase = RecognitionPhase.LISTENING,
                message = engineLabel(),
            )
        } catch (error: Exception) {
            listening = false
            Log.e(TAG, "음성 인식을 시작하지 못했습니다.", error)
            if (singleShot) {
                finishSingleShot("음성 인식을 시작하지 못했습니다.")
                return
            }
            scheduleRestart(delayMs = 800L, failure = true)
        }
    }

    private fun scheduleRestart(delayMs: Long, failure: Boolean, minDelayMs: Long = 40L) {
        if (!running) return
        if (failure) consecutiveFailures += 1 else consecutiveFailures = 0
        if (consecutiveFailures >= 6) {
            _status.value = status(
                phase = RecognitionPhase.ERROR,
                message = "음성 인식을 여러 번 재시작하지 못했습니다.",
                recoverable = true,
            )
            return
        }
        restartCount += 1
        followJob?.cancel()
        heartbeatJob?.cancel()
        restartJob?.cancel()
        restartJob = scope.launch {
            delay(delayMs.coerceAtLeast(minDelayMs))
            if (running) startListening()
        }
    }

    private fun touchRecognizer() {
        lastCallbackAt = clock.elapsedRealtimeMs()
        if (!running || singleShot) return
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            delay(2_200L)
            if (!running || singleShot) return@launch
            val quietFor = clock.elapsedRealtimeMs() - lastCallbackAt
            if (awaitingResult && quietFor < 8_000L) {
                touchRecognizer()
                return@launch
            }
            if (quietFor < 2_000L) return@launch
            Log.i(TAG, "인식 콜백이 끊겨 다시 듣습니다.")
            awaitingResult = false
            listening = false
            cancelRecognizer()
            startListening()
        }
    }

    private fun armSegmentFollowThrough() {
        followJob?.cancel()
        followJob = scope.launch {
            delay(220L)
            if (!running || singleShot) return@launch
            if (clock.elapsedRealtimeMs() - lastCallbackAt < 120L) return@launch
            segmentMisses += 1
            if (segmentMisses >= 2) {
                segmentedRejected = true
                segmentedSession = false
                Log.w(TAG, "구간 세션이 유지되지 않아 문장마다 바로 다시 듣습니다.")
                destroyRecognizer()
            }
            listening = false
            startListening()
        }
    }

    private fun cancelRecognizer() {
        listening = false
        try {
            recognizer?.cancel()
        } catch (error: Exception) {
            Log.w(TAG, "음성 인식 취소에 실패했습니다.", error)
        }
    }

    private fun destroyRecognizer() {
        try {
            recognizer?.destroy()
        } catch (error: Exception) {
            Log.w(TAG, "음성 인식기 해제에 실패했습니다.", error)
        }
        recognizer = null
        listening = false
    }

    private fun ensureUtterance(now: Long) {
        if (activeSpeechId == 0L) {
            activeSpeechId = nextSpeechId++
            utteranceStart = now
            firstPartialAt = 0L
            partialLatencyMs = -1L
        }
    }

    private fun markSpeechActive(now: Long) {
        val current = _voice.value
        if (current.active) {
            _voice.value = current.copy(timestamp = now, cue = VoiceCue.LEVEL)
            return
        }
        _voice.value = VoiceActivity(
            active = true,
            rmsDb = current.rmsDb,
            timestamp = now,
            cue = VoiceCue.STARTED,
            source = "SpeechRecognizer",
        )
    }

    private fun markSpeechInactive(now: Long) {
        val current = _voice.value
        if (!current.active && current.cue == VoiceCue.ENDED) return
        _voice.value = VoiceActivity(
            active = false,
            rmsDb = current.rmsDb,
            timestamp = now,
            cue = VoiceCue.ENDED,
            source = "SpeechRecognizer",
        )
    }

    private fun status(
        phase: RecognitionPhase,
        message: String,
        recoverable: Boolean = false,
        micConflict: Boolean = false,
    ) = RecognitionStatus(
        phase = phase,
        message = message,
        usingOnDevice = usingOnDevice,
        recoverable = recoverable,
        micConflict = micConflict,
        backend = "SpeechRecognizer",
        partialLatencyMs = partialLatencyMs,
        finalLatencyMs = finalLatencyMs,
        onDevicePartialMs = onDevicePartialMs,
        servicePartialMs = servicePartialMs,
        utteranceOpen = utteranceOpen,
        restartCount = restartCount,
        lastError = lastError,
        engine = engineLabel(),
        segmentedSession = segmentedSession,
        partialText = partialText,
        finalText = finalText,
    )

    private fun engineLabel(): String {
        val mode = if (usingOnDevice) "온디바이스" else "시스템"
        val segment = if (segmentedSession) " · 구간" else ""
        return "$mode ko-KR$segment"
    }

    private fun acceptText(text: String, isFinal: Boolean, confidence: Float, confidenceKnown: Boolean) {
        if (text.isBlank()) {
            if (isFinal) ignoreThroughText = null
            return
        }
        val ignored = ignoreThroughText
        val now = clock.elapsedRealtimeMs()
        if (ignored != null && now <= ignoreUntilMs) {
            val continued = continuedUtterance(text, ignored)
            if (continued == null) {
                if (isFinal) ignoreThroughText = null
                return
            }
            ignoreThroughText = null
            publish(continued, isFinal, confidence, confidenceKnown)
            return
        }
        ignoreThroughText = null
        publish(text, isFinal, confidence, confidenceKnown)
    }

    private fun publish(text: String, isFinal: Boolean, confidence: Float, confidenceKnown: Boolean) {
        if (text.isBlank()) return
        val now = clock.elapsedRealtimeMs()
        if (isFinal && text == lastPublishedFinal && now - lastPublishedFinalAt < 400L) return
        ensureUtterance(now)
        _segment.value = SpeechSegment(
            speechId = activeSpeechId,
            recognizedText = text,
            startTimestamp = utteranceStart,
            endTimestamp = now,
            recognitionConfidence = confidence,
            isFinal = isFinal,
            confidenceKnown = confidenceKnown,
            sessionId = sessionId,
        )
        if (isFinal) {
            finalText = text
            lastPublishedFinal = text
            lastPublishedFinalAt = now
            partialText = ""
            lastText = ""
            if (utteranceStart > 0L) finalLatencyMs = (now - utteranceStart).coerceAtLeast(0L)
            activeSpeechId = 0L
            markSpeechInactive(now)
        } else {
            partialText = text
            lastText = text
            markSpeechActive(now)
            if (firstPartialAt == 0L) {
                firstPartialAt = now
                partialLatencyMs = (now - utteranceStart).coerceAtLeast(0L)
                if (usingOnDevice) onDevicePartialMs = partialLatencyMs else servicePartialMs = partialLatencyMs
            }
        }
        val current = _status.value
        _status.value = status(phase = current.phase, message = current.message.ifBlank { engineLabel() })
    }

    private fun queryKoreanSupport() {
        val active = recognizer ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        }
        try {
            active.checkRecognitionSupport(
                request,
                context.mainExecutor,
                object : RecognitionSupportCallback {
                    override fun onSupportResult(support: RecognitionSupport) {
                        val installed = support.installedOnDeviceLanguages.any(::isKorean)
                        val supported = support.supportedOnDeviceLanguages.any(::isKorean)
                        Log.i(TAG, "ko-KR onDevice installed=$installed supported=$supported")
                        if (usingOnDevice && !installed) {
                            allowOnDevice = false
                            destroyRecognizer()
                            createRecognizer()
                            if (running) startListening()
                        }
                        if (supported && !installed && !modelDownloadStarted) {
                            modelDownloadStarted = true
                            requestKoreanModel()
                        }
                    }

                    override fun onError(error: Int) {
                        Log.w(TAG, "한국어 인식 지원 확인에 실패했습니다. error=$error")
                    }
                },
            )
        } catch (error: Exception) {
            Log.w(TAG, "한국어 인식 지원을 확인하지 못했습니다.", error)
        }
    }

    private fun requestKoreanModel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) return
        val downloader = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } catch (error: Exception) {
            Log.w(TAG, "한국어 모델 다운로드용 인식기를 만들지 못했습니다.", error)
            return
        }
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        }
        try {
            downloader.triggerModelDownload(
                request,
                context.mainExecutor,
                object : ModelDownloadListener {
                    override fun onProgress(completedPercent: Int) {
                        _status.value = status(
                            phase = _status.value.phase,
                            message = "한국어 모델 다운로드 $completedPercent%",
                        )
                    }

                    override fun onSuccess() {
                        downloader.destroy()
                        allowOnDevice = true
                        onDeviceFailures = 0
                        if (running && !usingOnDevice) {
                            destroyRecognizer()
                            createRecognizer()
                            startListening()
                        }
                    }

                    override fun onScheduled() = Unit

                    override fun onError(error: Int) {
                        downloader.destroy()
                        Log.w(TAG, "한국어 모델 다운로드에 실패했습니다. error=$error")
                    }
                },
            )
        } catch (error: Exception) {
            downloader.destroy()
            Log.w(TAG, "한국어 모델 다운로드를 시작하지 못했습니다.", error)
        }
    }

    private fun isKorean(tag: String): Boolean {
        return tag.equals(languageTag, ignoreCase = true) || tag.equals("ko", ignoreCase = true)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            touchRecognizer()
            _status.value = status(
                phase = RecognitionPhase.LISTENING,
                message = engineLabel(),
            )
        }

        override fun onBeginningOfSpeech() {
            val now = clock.elapsedRealtimeMs()
            touchRecognizer()
            ensureUtterance(now)
            markSpeechActive(now)
            _status.value = status(
                phase = RecognitionPhase.SPEAKING,
                message = "발화 감지",
            )
        }

        override fun onRmsChanged(rmsdB: Float) {
            touchRecognizer()
            val current = _voice.value
            _voice.value = current.copy(
                rmsDb = rmsdB,
                timestamp = clock.elapsedRealtimeMs(),
                cue = VoiceCue.LEVEL,
            )
        }

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() {
            awaitingResult = true
            if (!segmentedSession) listening = false
            markSpeechInactive(clock.elapsedRealtimeMs())
            _status.value = status(
                phase = RecognitionPhase.SPEAKING,
                message = "인식 결과 대기",
            )
        }

        override fun onError(error: Int) {
            if (!running) return
            if (cutting) {
                cutting = false
                listening = false
                return
            }
            listening = false
            awaitingResult = false
            markSpeechInactive(clock.elapsedRealtimeMs())
            val quiet = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
            val micConflict = error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
            lastError = errorMessage(error)
            if (singleShot && (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY)) {
                finishSingleShot(lastError)
                return
            }
            if (segmentedSession && error == SpeechRecognizer.ERROR_CLIENT) {
                segmentedRejected = true
                segmentedSession = false
                Log.w(TAG, "구간 세션을 지원하지 않아 일반 인식으로 전환합니다.")
                destroyRecognizer()
                scheduleRestart(delayMs = 40L, failure = false, minDelayMs = 40L)
                return
            }
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                destroyRecognizer()
                scheduleRestart(delayMs = 150L, failure = false, minDelayMs = 80L)
                return
            }
            if (usingOnDevice && !quiet && error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                onDeviceFailures += 1
                if (onDeviceFailures >= 2) {
                    allowOnDevice = false
                    destroyRecognizer()
                }
            }
            val message = errorMessage(error)
            Log.w(TAG, "SpeechRecognizer error=$error $message")
            if (!quiet) {
                _status.value = status(
                    phase = RecognitionPhase.ERROR,
                    message = message,
                    recoverable = error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
                    micConflict = micConflict,
                )
            }
            if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                if (singleShot) finishSingleShot(message)
                return
            }
            if (singleShot) {
                finishSingleShot(message)
                return
            }
            val delay = when {
                quiet -> 40L
                error == SpeechRecognizer.ERROR_NETWORK ||
                    error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> 1_500L
                else -> 200L
            }
            scheduleRestart(delay, failure = !quiet && !micConflict, minDelayMs = if (quiet) 40L else 120L)
            if (micConflict) consecutiveFailures = (consecutiveFailures - 1).coerceAtLeast(0)
        }

        override fun onResults(results: Bundle?) {
            listening = false
            awaitingResult = false
            consecutiveFailures = 0
            val text = textFrom(results)
            val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
            val confidence = scores?.firstOrNull()
            acceptText(text, isFinal = true, confidence = confidence ?: 0f, confidenceKnown = confidence != null)
            if (singleShot) {
                finishSingleShot("발화 종료")
                return
            }
            if (segmentedSession) {
                listening = true
                armSegmentFollowThrough()
                return
            }
            scheduleRestart(delayMs = 40L, failure = false, minDelayMs = 40L)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            consecutiveFailures = 0
            touchRecognizer()
            val text = textFrom(partialResults)
            acceptText(text, isFinal = false, confidence = 0f, confidenceKnown = false)
        }

        override fun onSegmentResults(segmentResults: Bundle) {
            segmentMisses = 0
            awaitingResult = false
            listening = true
            followJob?.cancel()
            touchRecognizer()
            consecutiveFailures = 0
            val text = textFrom(segmentResults)
            val confidence = segmentResults.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)?.firstOrNull()
            acceptText(text, isFinal = true, confidence = confidence ?: 0f, confidenceKnown = confidence != null)
        }

        override fun onEndOfSegmentedSession() {
            if (!running) return
            followJob?.cancel()
            listening = false
            if (singleShot) {
                finishSingleShot("발화 종료")
                return
            }
            scheduleRestart(delayMs = 40L, failure = false, minDelayMs = 40L)
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun errorMessage(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_AUDIO -> "마이크를 자막 인식에 열지 못했습니다. 다시 연결합니다."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        -> "네트워크 연결이 불안정합니다. 온디바이스 인식을 지원하지 않으면 인식이 지연됩니다."
        SpeechRecognizer.ERROR_CLIENT -> "음성 인식 서비스를 사용할 수 없습니다."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "마이크 권한이 없습니다."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "음성 인식기가 사용 중입니다."
        SpeechRecognizer.ERROR_SERVER,
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED,
        -> "음성 인식 서버 오류가 발생했습니다."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
        -> "선택한 언어를 이 기기에서 사용할 수 없습니다."
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "음성 인식 요청이 많습니다. 잠시 후 다시 시도합니다."
        SpeechRecognizer.ERROR_NO_MATCH -> "인식된 문장이 없습니다."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "음성이 감지되지 않았습니다."
        else -> "음성 인식 오류가 발생했습니다."
    }

    private fun finishSingleShot(message: String) {
        singleShot = false
        running = false
        listening = false
        awaitingResult = false
        utteranceOpen = false
        restartJob?.cancel()
        followJob?.cancel()
        heartbeatJob?.cancel()
        _status.value = status(phase = RecognitionPhase.IDLE, message = message)
    }

    private fun textFrom(bundle: Bundle?): String {
        if (bundle == null) return ""
        val stable = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
        if (stable.isNotBlank()) return stable
        return bundle.getString(UNSTABLE_TEXT).orEmpty()
    }

    private companion object {
        const val UNSTABLE_TEXT = "android.speech.extra.UNSTABLE_TEXT"
        const val TAG = "ArHearingSpeech"
    }
}
