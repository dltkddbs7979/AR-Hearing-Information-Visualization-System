package com.example.augmented_reality.data.recognition

import com.example.augmented_reality.domain.model.RecognitionPhase
import com.example.augmented_reality.domain.model.RecognitionStatus
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.VoiceActivity
import com.example.augmented_reality.domain.repository.SpeechRecognitionRepository
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Singleton
class SelectingSpeechRepository @Inject constructor(
    private val androidSpeech: SpeechRecognitionRepositoryImpl,
    private val clova: ClovaSpeechRepository,
) : SpeechRecognitionRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val usingClova = AtomicBoolean(false)
    private val _segment = MutableStateFlow<SpeechSegment?>(null)
    private val _status = MutableStateFlow(RecognitionStatus())
    private val _voice = MutableStateFlow(VoiceActivity())
    private var languageTag = "ko-KR"
    private var fellBack = false

    override val segment: StateFlow<SpeechSegment?> = _segment
    override val status: StateFlow<RecognitionStatus> = _status
    override val voice: StateFlow<VoiceActivity> = _voice

    init {
        scope.launch {
            androidSpeech.segment.collect { value -> if (!usingClova.get() && value != null) _segment.value = value }
        }
        scope.launch {
            clova.segment.collect { value -> if (usingClova.get() && value != null) _segment.value = value }
        }
        scope.launch {
            androidSpeech.status.collect { if (!usingClova.get()) _status.value = it }
        }
        scope.launch {
            clova.status.collect { if (usingClova.get()) _status.value = it }
        }
        scope.launch {
            androidSpeech.voice.collect { if (!usingClova.get()) _voice.value = it }
        }
        scope.launch {
            clova.voice.collect { if (usingClova.get()) _voice.value = it }
        }
    }

    override fun start(languageTag: String) {
        this.languageTag = languageTag
        fellBack = false
        if (!clova.configured()) {
            useAndroid("CLOVA Speech 키가 없어 Android 음성 인식을 사용합니다.")
            return
        }
        usingClova.set(true)
        androidSpeech.stop()
        clova.onFatal = { message ->
            if (!fellBack) {
                fellBack = true
                useAndroid(message)
            }
        }
        clova.start()
    }

    override fun startUtterance(languageTag: String) {
        useAndroid("")
        androidSpeech.startUtterance(languageTag)
    }

    override fun stop() {
        clova.onFatal = null
        usingClova.set(false)
        clova.stop()
        androidSpeech.stop()
        _status.value = RecognitionStatus(phase = RecognitionPhase.IDLE, message = "음성 인식 중지")
    }

    override fun updateLanguage(languageTag: String) {
        this.languageTag = languageTag
        if (usingClova.get()) return
        androidSpeech.updateLanguage(languageTag)
    }

    override fun retry() {
        fellBack = false
        start(languageTag)
    }

    override fun cutUtterance() {
        if (usingClova.get()) return
        androidSpeech.cutUtterance()
    }

    override fun setPcmListener(listener: ((ByteArray, Long) -> Unit)?) {
        clova.pcmListener = listener
    }

    private fun useAndroid(reason: String) {
        usingClova.set(false)
        clova.onFatal = null
        clova.stop()
        if (reason.isNotBlank()) {
            _status.value = RecognitionStatus(
                phase = RecognitionPhase.LISTENING,
                message = reason,
                backend = "SpeechRecognizer",
                engine = "Android SpeechRecognizer",
                recoverable = true,
                lastError = reason,
            )
        }
        androidSpeech.start(languageTag)
    }
}
