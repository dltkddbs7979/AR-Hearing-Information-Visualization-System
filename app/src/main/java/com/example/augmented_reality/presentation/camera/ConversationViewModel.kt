package com.example.augmented_reality.presentation.camera

import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.augmented_reality.core.coordinate.CoordinateMapper
import com.example.augmented_reality.core.matching.SubtitlePresenter
import com.example.augmented_reality.core.matching.VisualMatchRequest
import com.example.augmented_reality.core.matching.VoiceActivityWindow
import com.example.augmented_reality.data.camera.CameraXController
import com.example.augmented_reality.domain.model.ActiveSpeakerConfig
import com.example.augmented_reality.domain.model.AppSettings
import com.example.augmented_reality.domain.model.AudioDirection
import com.example.augmented_reality.domain.model.AudioInputProfile
import com.example.augmented_reality.domain.model.CameraStatus
import com.example.augmented_reality.domain.model.DirectionCapability
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.FrameStats
import com.example.augmented_reality.domain.model.RecognitionStatus
import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.domain.model.SpeakerMatch
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.SubtitleAnchor
import com.example.augmented_reality.domain.model.SubtitleMode
import com.example.augmented_reality.domain.model.ViewGeometry
import com.example.augmented_reality.domain.model.VoiceActivity
import com.example.augmented_reality.domain.repository.AudioDirectionRepository
import com.example.augmented_reality.domain.repository.FaceRepository
import com.example.augmented_reality.domain.repository.SettingsRepository
import com.example.augmented_reality.domain.repository.SpeechRecognitionRepository
import com.example.augmented_reality.domain.usecase.MatchSpeakerUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ConversationUiState(
    val faces: List<FaceTrack> = emptyList(),
    val anchors: List<SubtitleAnchor> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val recognition: RecognitionStatus = RecognitionStatus(),
    val direction: AudioDirection = AudioDirection.invalid(0L),
    val capability: DirectionCapability = DirectionCapability.UNKNOWN,
    val audioNote: String = "",
    val match: SpeakerMatch? = null,
    val camera: CameraStatus = CameraStatus(),
    val frameStats: FrameStats = FrameStats(),
    val profile: AudioInputProfile? = null,
    val voice: VoiceActivity = VoiceActivity(),
)

@HiltViewModel
class ConversationViewModel @Inject constructor(
    private val facesRepository: FaceRepository,
    private val speech: SpeechRecognitionRepository,
    private val audio: AudioDirectionRepository,
    private val settingsRepository: SettingsRepository,
    private val camera: CameraXController,
    private val matchSpeaker: MatchSpeakerUseCase,
    private val speakerConfig: ActiveSpeakerConfig,
) : ViewModel() {
    private val presenter = SubtitlePresenter()
    private val voiceWindow = VoiceActivityWindow()
    private val _ui = MutableStateFlow(ConversationUiState())
    val ui: StateFlow<ConversationUiState> = _ui

    private var sessionStarted = false
    private var handedMicToSpeech = false
    private var viewWidth = 0f
    private var viewHeight = 0f
    private var latestFaces = emptyList<FaceTrack>()
    private var latestDirection = AudioDirection.invalid(0L)
    private var latestSegment: SpeechSegment? = null
    private var latestStats = FrameStats()
    private var latestSettings = AppSettings()
    private var latestVoice = VoiceActivity()
    private var voiceActive = false
    private var lastAlignedKey: String? = null
    private val subtitleModeMutex = Mutex()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                val languageChanged = sessionStarted && settings.languageTag != latestSettings.languageTag
                val directionChanged = sessionStarted &&
                    settings.directionEstimationEnabled != latestSettings.directionEstimationEnabled
                val modeChanged = settings.subtitleMode != latestSettings.subtitleMode
                latestSettings = settings
                if (languageChanged) speech.updateLanguage(settings.languageTag)
                if (directionChanged) audio.setEnabled(settings.directionEstimationEnabled)
                if (modeChanged) {
                    val segment = latestSegment
                    if (segment != null) alignSpeech(segment, force = true) else publish()
                } else {
                    publish()
                }
            }
        }
        viewModelScope.launch {
            facesRepository.tracks.collect {
                latestFaces = it
                val segment = latestSegment
                if (segment != null && !segment.isFinal) {
                    alignSpeech(segment, force = true)
                } else {
                    reposition()
                }
            }
        }
        viewModelScope.launch {
            facesRepository.frameStats.collect {
                latestStats = it
                publish()
            }
        }
        viewModelScope.launch {
            speech.segment.collect { segment ->
                if (segment == null) return@collect
                latestSegment = segment
                alignSpeech(segment, force = true)
            }
        }
        viewModelScope.launch {
            speech.voice.collect { voice ->
                latestVoice = voice
                if (voice.timestamp > 0L && voice.active != voiceActive) {
                    voiceWindow.onVoice(voice.active, voice.timestamp)
                    voiceActive = voice.active
                    val segment = latestSegment
                    if (segment != null && !segment.isFinal) alignSpeech(segment, force = true)
                } else {
                    _ui.update { it.copy(voice = voice) }
                }
            }
        }
        viewModelScope.launch {
            speech.status.collect { status ->
                _ui.update { it.copy(recognition = status) }
                if (status.micConflict && !handedMicToSpeech) {
                    handedMicToSpeech = true
                    audio.setEnabled(false)
                    speech.retry()
                }
            }
        }
        viewModelScope.launch {
            audio.direction.collect { direction ->
                latestDirection = direction
                val segment = latestSegment
                if (segment != null && !segment.isFinal) {
                    alignSpeech(segment, force = true)
                } else {
                    publish()
                }
            }
        }
        viewModelScope.launch {
            audio.capability.collect { capability ->
                _ui.update { it.copy(capability = capability) }
            }
        }
        viewModelScope.launch {
            audio.note.collect { note ->
                _ui.update { it.copy(audioNote = note) }
            }
        }
        viewModelScope.launch {
            audio.profile.collect { profile ->
                _ui.update { it.copy(profile = profile) }
            }
        }
        viewModelScope.launch {
            camera.status.collect { status ->
                _ui.update { it.copy(camera = status) }
            }
        }
    }

    fun startSession() {
        if (sessionStarted) return
        sessionStarted = true
        handedMicToSpeech = !latestSettings.directionEstimationEnabled
        facesRepository.reset()
        presenter.clear()
        voiceWindow.clear()
        voiceActive = false
        matchSpeaker.resetVisual()
        audio.start(latestSettings.directionEstimationEnabled)
        speech.start(latestSettings.languageTag)
    }

    fun toggleSubtitleMode() {
        viewModelScope.launch {
            subtitleModeMutex.withLock {
                settingsRepository.update { current ->
                    val next = if (current.subtitleMode == SubtitleMode.SPEAKER_ANCHORED) {
                        SubtitleMode.GLOBAL
                    } else {
                        SubtitleMode.SPEAKER_ANCHORED
                    }
                    current.copy(subtitleMode = next)
                }
            }
        }
    }

    fun retryRecognition() {
        handedMicToSpeech = true
        audio.setEnabled(false)
        speech.retry()
    }

    fun onViewSize(width: Float, height: Float) {
        if (width <= 0f || height <= 0f) return
        val becameValid = viewWidth <= 1f || viewHeight <= 1f
        viewWidth = width
        viewHeight = height
        if (becameValid) {
            latestSegment?.let { alignSpeech(it, force = true) }
        } else {
            reposition()
        }
    }

    fun bindCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        camera.bind(lifecycleOwner, previewView)
    }

    fun unbindCamera() {
        camera.unbind()
    }

    override fun onCleared() {
        speech.stop()
        audio.stop()
        camera.shutdown()
        super.onCleared()
    }

    private fun alignSpeech(segment: SpeechSegment, force: Boolean) {
        val geometry = geometry()
        val key = "${segment.speechId}:${segment.isFinal}:${segment.recognizedText}:${geometry.isValid}"
        if (!force && key == lastAlignedKey) {
            reposition()
            return
        }
        if (!geometry.isValid) {
            publishGlobal(segment)
            return
        }
        lastAlignedKey = key
        val now = segment.endTimestamp
        val faces = screenFaces(geometry)
        val since = segment.startTimestamp - speakerConfig.timingPadMs - speakerConfig.historyMs
        val match = matchSpeaker.executeVisual(
            VisualMatchRequest(
                speech = segment,
                faces = faces,
                mouthSamples = facesRepository.recentMouth(since),
                voice = voiceWindow.snapshot(now),
                coordinateValid = geometry.isValid,
                subtitleMode = latestSettings.subtitleMode,
                now = now,
            ),
        )
        presenter.onSpeech(segment, match, faces, geometry, now)
        presenter.onFaces(faces, now)
        _ui.update {
            it.copy(
                faces = faces,
                anchors = presenter.snapshot(now),
                match = match,
                direction = latestDirection,
                settings = latestSettings,
                frameStats = latestStats,
                voice = latestVoice,
            )
        }
    }

    private fun publishGlobal(segment: SpeechSegment) {
        val now = segment.endTimestamp
        val fallback = ViewGeometry(
            analysisWidth = 1,
            analysisHeight = 1,
            rotationDegrees = 0,
            viewWidth = viewWidth.coerceAtLeast(2f),
            viewHeight = viewHeight.coerceAtLeast(2f),
            mirrored = false,
        )
        val match = SpeakerMatch(
            speechId = segment.speechId,
            trackId = null,
            matchingConfidence = 0f,
            matchingTimestamp = now,
            matchingStatus = MatchingStatus.NO_FACE,
        )
        presenter.onSpeech(segment, match, emptyList(), fallback, now)
        _ui.update {
            it.copy(
                anchors = presenter.snapshot(now),
                match = match,
                settings = latestSettings,
                voice = latestVoice,
                frameStats = latestStats,
            )
        }
    }

    private fun reposition() {
        val geometry = geometry()
        val faces = screenFaces(geometry)
        val now = latestStats.timestamp
        if (geometry.isValid) presenter.onFaces(faces, now)
        _ui.update {
            it.copy(
                faces = faces,
                anchors = presenter.snapshot(now),
                settings = latestSettings,
                direction = latestDirection,
                frameStats = latestStats,
            )
        }
    }

    private fun publish() {
        _ui.update {
            it.copy(
                settings = latestSettings,
                direction = latestDirection,
                frameStats = latestStats,
            )
        }
    }

    private fun screenFaces(geometry: ViewGeometry): List<FaceTrack> {
        return latestFaces.map { CoordinateMapper.toScreen(it, geometry) }
    }

    private fun geometry(): ViewGeometry {
        return ViewGeometry(
            analysisWidth = latestStats.analysisWidth,
            analysisHeight = latestStats.analysisHeight,
            rotationDegrees = latestStats.rotationDegrees,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
            mirrored = latestStats.mirrored,
        )
    }
}
