package com.example.augmented_reality.presentation.camera

import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.augmented_reality.core.audio.VoicePrint
import com.example.augmented_reality.core.audio.VoicePrints
import com.example.augmented_reality.core.coordinate.CoordinateMapper
import com.example.augmented_reality.core.matching.KnownPerson
import com.example.augmented_reality.core.matching.KnownSpeakerGate
import com.example.augmented_reality.core.matching.LiveFace
import com.example.augmented_reality.core.matching.SpeakerDecision
import com.example.augmented_reality.core.matching.SubtitlePresenter
import com.example.augmented_reality.core.matching.VisualMatchRequest
import com.example.augmented_reality.core.matching.VoiceActivityWindow
import com.example.augmented_reality.core.matching.continuedUtterance
import com.example.augmented_reality.core.matching.enrolledMatch
import com.example.augmented_reality.core.matching.immediateTalker
import com.example.augmented_reality.core.matching.signatureDistance
import com.example.augmented_reality.core.util.MonotonicClock
import com.example.augmented_reality.data.audio.NeuralSpeakers
import com.example.augmented_reality.data.audio.VoiceCapture
import com.example.augmented_reality.data.people.KnownPeopleStore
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
import com.example.augmented_reality.domain.model.TrackState
import com.example.augmented_reality.domain.model.ViewGeometry
import com.example.augmented_reality.domain.model.VoiceActivity
import com.example.augmented_reality.domain.repository.AudioDirectionRepository
import com.example.augmented_reality.domain.repository.FaceRepository
import com.example.augmented_reality.domain.repository.SettingsRepository
import com.example.augmented_reality.domain.repository.SpeechRecognitionRepository
import com.example.augmented_reality.domain.usecase.MatchSpeakerUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    val listening: Boolean = false,
    val enrolling: Boolean = false,
    val enrolledCount: Int = 0,
    val enrolledNames: List<String> = emptyList(),
    val namesByTrack: Map<Long, String> = emptyMap(),
    val activeSpeakerName: String = "",
    val enrollmentMessage: String = "",
    val matchingNote: String = "",
    val matchReadout: MatchReadout = MatchReadout(),
)

data class MatchReadout(
    val savedName: String = "",
    val voiceSimilarity: Float = -1f,
    val faceDistance: Float = -1f,
    val liveAspect: Float = 0f,
    val storedAspect: Float = 0f,
    val liveMouth: Float = 0f,
    val storedMouth: Float = 0f,
    val livePitchHz: Float = 0f,
    val storedPitchHz: Float = 0f,
    val accepted: Boolean = false,
    val trackId: Long? = null,
    val modelLine: String = "",
    val voiceRejected: Boolean = false,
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
    private val clock: MonotonicClock,
    private val voiceCapture: VoiceCapture,
    private val peopleStore: KnownPeopleStore,
    private val neural: NeuralSpeakers,
) : ViewModel() {
    private val presenter = SubtitlePresenter()
    private val voiceWindow = VoiceActivityWindow()
    private val gate = KnownSpeakerGate()
    private val people = ArrayList<KnownPerson>()
    private val _ui = MutableStateFlow(ConversationUiState())
    val ui: StateFlow<ConversationUiState> = _ui

    private var sessionStarted = false
    private var listeningStarted = false
    private var handedMicToSpeech = false
    private var probeRetries = 0
    private var enrollJob: kotlinx.coroutines.Job? = null
    private var latestDecision = SpeakerDecision()
    private var handoffTrackId: Long? = null
    private var sealedSpeechId = 0L
    private var sealedTrackId: Long? = null
    private var frozenSpeechId = 0L
    private var frozenPrefix = ""
    private var overlapSealed = false
    private var lastCutAt = 0L
    private var anchoredSpeechId = 0L
    private var anchoredAt = 0L
    private var turnJob: kotlinx.coroutines.Job? = null
    private var voicedPersonId: Long? = null
    private var voiceRejected = false
    private var lastVoiceSimilarity = -1f
    private var lastModelDetail = ""
    private var lastVoicePitch = 0f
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
                refreshKnownSpeaker()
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
                if (status.micConflict && listeningStarted && turnJob?.isActive != true && probeRetries < 3) {
                    probeRetries += 1
                    voiceCapture.stopLive()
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
        gate.reset()
        people.clear()
        beginWithoutEnrollment()
    }

    fun enrollForegroundFace() {
        if (enrollJob?.isActive == true || listeningStarted || people.size >= 2) return
        enrollJob = viewModelScope.launch {
            _ui.update {
                it.copy(
                    enrolling = true,
                    enrollmentMessage = "등록할 사람이 2초 동안 혼자 말하게 하세요. 다른 사람은 입을 다물어 주세요.",
                )
            }
            val motion = HashMap<Long, Float>()
            val aspectSum = HashMap<Long, Float>()
            val mouthSum = HashMap<Long, Float>()
            val counts = HashMap<Long, Int>()
            val samplesDeferred = async(Dispatchers.IO) { voiceCapture.capture(2_200) }
            val started = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - started < 2_200L) {
                latestFaces.filter { it.state == TrackState.ACTIVE }.forEach { face ->
                    val trackId = face.trackId
                    motion[trackId] = (motion[trackId] ?: 0f) + face.mouthMotionScore
                    aspectSum[trackId] = (aspectSum[trackId] ?: 0f) +
                        face.boundingBox.height / face.boundingBox.width.coerceAtLeast(1f)
                    mouthSum[trackId] = (mouthSum[trackId] ?: 0f) + mouthRatio(face)
                    counts[trackId] = (counts[trackId] ?: 0) + 1
                }
                delay(100)
            }
            val samples = samplesDeferred.await()
            val trackId = motion.maxByOrNull { it.value }?.key
            val totalMotion = trackId?.let { motion[it] } ?: 0f
            if (trackId == null || totalMotion < 0.35f) {
                publishEnrollment("말하는 얼굴을 찾지 못했습니다. 그 사람만 카메라를 보고 다시 말하게 하세요.")
                return@launch
            }
            if (people.any { it.trackId == trackId }) {
                publishEnrollment("이미 등록한 얼굴입니다. 다른 사람이 말하게 하세요.")
                return@launch
            }
            val print = VoicePrints.extract(samples, 16_000)
            if (print == null) {
                publishEnrollment("목소리를 저장하지 못했습니다. 조금 더 크게, 2초 동안 말하고 다시 등록하세요.")
                return@launch
            }
            val count = (counts[trackId] ?: 1).coerceAtLeast(1)
            val person = KnownPerson(
                id = (people.maxOfOrNull { it.id } ?: 0L) + 1L,
                name = "친구 ${people.size + 1}",
                trackId = trackId,
                aspect = (aspectSum[trackId] ?: count.toFloat()) / count,
                mouthRatio = (mouthSum[trackId] ?: 0f) / count,
                pitchHz = print.pitchHz,
                mfcc = print.mfcc,
            )
            people += person
            peopleStore.save(people.toList())
            publishEnrollment(
                if (people.size >= 2) {
                    "얼굴과 목소리를 이 기기에 저장했습니다. 자막 인식을 시작합니다."
                } else {
                    "${person.name} 등록됨. 다른 사람이 말하게 하고 등록하세요."
                },
            )
            if (people.size >= 2) {
                viewModelScope.launch {
                    delay(500)
                    beginListening()
                }
            }
        }
    }

    fun beginListening() {
        if (listeningStarted || people.isEmpty() || _ui.value.enrolling) return
        startRecognition(enrolled = true)
    }

    fun beginWithoutEnrollment() {
        if (listeningStarted || _ui.value.enrolling) return
        people.clear()
        gate.reset()
        latestDecision = SpeakerDecision()
        startRecognition(enrolled = false)
    }

    fun clearEnrollment() {
        enrollJob?.cancel()
        people.clear()
        peopleStore.clear()
        gate.reset()
        latestDecision = SpeakerDecision()
        stopRecognition()
        publishEnrollment("친구 두 명을 한 명씩 등록하세요. 등록할 사람만 2초간 말하고, 다른 사람은 입을 다물어 주세요.")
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

    fun toggleCamera() {
        camera.toggleCamera()
    }

    fun refreshCameraRotation() {
        camera.refreshRotation()
    }

    fun unbindCamera() {
        camera.unbind()
    }

    override fun onCleared() {
        enrollJob?.cancel()
        voiceCapture.stopLive()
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
        val hadFrozen = frozenSpeechId == segment.speechId && frozenPrefix.isNotBlank()
        val forcedTrack = if (!hadFrozen && segment.isFinal && segment.speechId == sealedSpeechId) sealedTrackId else null
        if (!hadFrozen && segment.isFinal && segment.speechId == sealedSpeechId) {
            sealedSpeechId = 0L
            sealedTrackId = null
        }
        val shown = peelFrozen(segment)
        val visual = matchSpeaker.executeVisual(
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
        val live = if (people.isNotEmpty() && latestSettings.subtitleMode == SubtitleMode.SPEAKER_ANCHORED) {
            enrolledMatch(segment.speechId, latestDecision, handoffTrackId, now)
        } else {
            null
        }
        val talkingNow = if (!segment.isFinal && visual.matchingStatus != MatchingStatus.MATCHED) {
            immediateTalker(faces)
        } else {
            null
        }
        val match = when {
            forcedTrack != null -> SpeakerMatch(
                speechId = segment.speechId,
                trackId = forcedTrack,
                matchingConfidence = visual.matchingConfidence,
                matchingTimestamp = now,
                matchingStatus = MatchingStatus.MATCHED,
            )
            visual.matchingStatus == MatchingStatus.MATCHED -> visual
            talkingNow != null -> SpeakerMatch(
                speechId = segment.speechId,
                trackId = talkingNow,
                matchingConfidence = 0.7f,
                matchingTimestamp = now,
                matchingStatus = MatchingStatus.MATCHED,
            )
            visual.matchingStatus == MatchingStatus.AMBIGUOUS -> visual
            live != null && !segment.isFinal -> live
            else -> visual
        }
        if (
            !segment.isFinal &&
            people.isEmpty() &&
            visual.previousTrackId != null &&
            segment.speechId == anchoredSpeechId &&
            now - anchoredAt >= 500L &&
            now - lastCutAt >= 450L
        ) {
            val kept = match.copy(trackId = visual.previousTrackId, matchingStatus = MatchingStatus.MATCHED)
            if (shown.recognizedText.isNotBlank()) {
                presenter.onSpeech(shown, kept, faces, geometry, now)
            }
            presenter.onFaces(faces, now)
            _ui.update {
                it.copy(
                    faces = faces,
                    anchors = presenter.snapshot(now),
                    match = kept,
                    settings = latestSettings,
                    frameStats = latestStats,
                    voice = latestVoice,
                )
            }
            sealOnTrack(visual.previousTrackId)
            return
        }
        if (match.trackId != null && anchoredSpeechId != segment.speechId) {
            anchoredSpeechId = segment.speechId
            anchoredAt = now
        }
        if (shown.recognizedText.isNotBlank()) {
            presenter.onSpeech(shown, match, faces, geometry, now)
        }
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
                namesByTrack = latestDecision.namesByTrack,
                activeSpeakerName = people.firstOrNull { it.id == latestDecision.personId }?.name.orEmpty(),
                matchReadout = readout(latestDecision),
            )
        }
    }

    private fun refreshKnownSpeaker() {
        if (people.isEmpty() || !listeningStarted) return
        val now = clock.elapsedRealtimeMs()
        val liveFaces = latestFaces.map(::liveFace)
        if (liveFaces.isEmpty()) return
        val pitch = voiceCapture.latestHz?.takeIf {
            voiceCapture.updatedAtMs > 0L && now - voiceCapture.updatedAtMs <= 700L
        }
        val decision = gate.update(people.toList(), liveFaces, pitch, now, voicedPersonId, voiceRejected)
        latestDecision = decision
        _ui.update {
            it.copy(
                namesByTrack = decision.namesByTrack,
                activeSpeakerName = people.firstOrNull { person -> person.id == decision.personId }?.name.orEmpty(),
                matchReadout = readout(decision),
            )
        }
        if (latestSettings.subtitleMode != SubtitleMode.SPEAKER_ANCHORED) return
        val open = latestSegment?.takeIf { segment -> !segment.isFinal && segment.recognizedText.isNotBlank() }
        val anchoredFor = if (open?.speechId == anchoredSpeechId) now - anchoredAt else 0L
        val shouldSeal = open != null && decision.previousTrackId != null && now - lastCutAt >= 450L &&
            anchoredFor >= 500L &&
            (decision.changed || (decision.overlap && !overlapSealed))
        if (decision.changed && !shouldSeal) {
            anchoredAt = now
        }
        if (!decision.overlap) {
            overlapSealed = false
        } else if (shouldSeal || open == null) {
            overlapSealed = true
        }
        if (!shouldSeal) return
        sealOnTrack(decision.previousTrackId)
    }

    private fun peelFrozen(segment: SpeechSegment): SpeechSegment {
        if (frozenSpeechId == 0L || segment.speechId != frozenSpeechId || frozenPrefix.isBlank()) return segment
        val rest = continuedUtterance(segment.recognizedText, frozenPrefix)
        if (segment.isFinal) {
            frozenPrefix = ""
            frozenSpeechId = 0L
            sealedSpeechId = 0L
            sealedTrackId = null
        }
        if (rest == null) return segment.copy(recognizedText = "")
        return if (rest == segment.recognizedText.trim()) segment else segment.copy(recognizedText = rest)
    }

    private fun sealOnTrack(trackId: Long?) {
        val open = latestSegment?.takeIf { segment -> !segment.isFinal && segment.recognizedText.isNotBlank() } ?: return
        if (trackId == null) return
        val prefix = open.recognizedText.trim()
        if (prefix.isBlank() || (open.speechId == frozenSpeechId && prefix == frozenPrefix)) return
        sealedSpeechId = open.speechId
        sealedTrackId = trackId
        lastCutAt = clock.elapsedRealtimeMs()
        frozenSpeechId = open.speechId
        frozenPrefix = prefix
        presenter.freeze(open.speechId, lastCutAt)
    }

    private fun startRecognition(enrolled: Boolean) {
        if (listeningStarted) return
        listeningStarted = true
        probeRetries = 0
        voiceCapture.stopLive()
        if (latestSettings.directionEstimationEnabled) {
            audio.start(true)
        } else {
            audio.stop()
        }
        _ui.update {
            it.copy(
                listening = true,
                enrolling = false,
                enrolledCount = people.size,
                enrolledNames = people.map { person -> person.name },
                matchingNote = if (enrolled && people.size >= 2) {
                    "입이 움직이는 사람에게 바로 붙입니다."
                } else if (enrolled) {
                    "저장된 목소리로 화자를 고른 뒤 자막을 붙입니다."
                } else {
                    "듣는 중입니다."
                },
            )
        }
        if (enrolled && people.size == 1) {
            turnJob = viewModelScope.launch { primeSoloThenListen() }
            return
        }
        if (enrolled && people.size >= 2) {
            viewModelScope.launch {
                delay(400)
                if (!listeningStarted) return@launch
                voiceCapture.stopLive()
                speech.start(latestSettings.languageTag)
            }
            return
        }
        viewModelScope.launch {
            delay(400)
            if (!listeningStarted) return@launch
            voiceCapture.stopLive()
            speech.start(latestSettings.languageTag)
        }
    }

    private suspend fun primeSoloThenListen() {
        _ui.update { it.copy(matchingNote = "저장된 목소리와 비교합니다. 1.8초 이상 이어서 말하세요.") }
        val samples = withContext(Dispatchers.IO) {
            voiceCapture.captureVoiced(minVoicedMs = 1_800, maxMs = 4_000)
        }
        if (!listeningStarted) return
        if (!rememberNeural(samples)) {
            val print = VoicePrints.extract(samples, 16_000)
            val person = people.firstOrNull()
            voiceRejected = false
            lastModelDetail = ""
            if (print != null && person != null) {
                lastVoicePitch = print.pitchHz
                lastVoiceSimilarity = VoicePrints.similarity(print, VoicePrint(person.pitchHz, person.mfcc))
                voicedPersonId = VoicePrints.identify(print, people.toList())
            }
        }
        refreshKnownSpeaker()
        val name = people.firstOrNull { it.id == voicedPersonId }?.name
        _ui.update {
            it.copy(
                matchingNote = when {
                    name != null -> "$name 목소리와 맞습니다. 자막을 붙입니다."
                    voiceRejected -> "등록되지 않은 목소리(OTHER)입니다. 자막을 얼굴에 붙이지 않습니다."
                    lastVoiceSimilarity >= 0f -> "목소리 유사도 ${(lastVoiceSimilarity * 100).toInt()}%. 얼굴 거리로 이어서 확인합니다."
                    else -> "목소리 샘플이 짧습니다. 얼굴 거리로 맞춥니다."
                },
                matchReadout = readout(latestDecision),
            )
        }
        voiceCapture.stopLive()
        speech.start(latestSettings.languageTag)
    }

    private suspend fun rememberNeural(samples: FloatArray): Boolean {
        val enrolled = people.toList()
        val verdict = withContext(Dispatchers.Default) { neural.identify(samples, enrolled) }
        if (!verdict.ran) return false
        lastVoiceSimilarity = verdict.similarity
        lastModelDetail = verdict.detail
        voiceRejected = verdict.rejected
        voicedPersonId = verdict.personId
        return true
    }

    private fun readout(decision: SpeakerDecision): MatchReadout {
        val person = people.firstOrNull { it.id == decision.personId } ?: people.firstOrNull()
        val live = latestFaces.firstOrNull { it.trackId == decision.trackId }
            ?: latestFaces.firstOrNull { it.state == TrackState.ACTIVE }
        val distance = if (decision.faceDistance >= 0f) {
            decision.faceDistance
        } else if (person != null && live != null) {
            signatureDistance(person, liveFace(live))
        } else {
            -1f
        }
        return MatchReadout(
            savedName = person?.name.orEmpty(),
            voiceSimilarity = lastVoiceSimilarity,
            faceDistance = distance,
            liveAspect = if (decision.liveAspect > 0f) decision.liveAspect else live?.let { face ->
                face.boundingBox.height / face.boundingBox.width.coerceAtLeast(1f)
            } ?: 0f,
            storedAspect = person?.aspect ?: 0f,
            liveMouth = if (decision.liveMouth > 0f) decision.liveMouth else live?.let(::mouthRatio) ?: 0f,
            storedMouth = person?.mouthRatio ?: 0f,
            livePitchHz = if (lastVoicePitch > 0f) lastVoicePitch else decision.livePitchHz,
            storedPitchHz = person?.pitchHz ?: 0f,
            accepted = decision.trackId != null && !decision.overlap,
            trackId = decision.trackId,
            modelLine = lastModelDetail,
            voiceRejected = voiceRejected,
        )
    }

    private fun stopRecognition() {
        turnJob?.cancel()
        turnJob = null
        voicedPersonId = null
        voiceCapture.stopLive()
        if (!listeningStarted) {
            _ui.update { it.copy(listening = false, namesByTrack = emptyMap(), activeSpeakerName = "") }
            return
        }
        listeningStarted = false
        speech.stop()
        audio.stop()
        presenter.clear()
        _ui.update {
            it.copy(
                listening = false,
                anchors = emptyList(),
                namesByTrack = emptyMap(),
                activeSpeakerName = "",
            )
        }
    }

    private fun publishEnrollment(message: String) {
        _ui.update {
            it.copy(
                listening = listeningStarted,
                enrolling = false,
                enrolledCount = people.size,
                enrolledNames = people.map { person -> person.name },
                enrollmentMessage = message,
            )
        }
    }

    private fun liveFace(face: FaceTrack) = LiveFace(
        trackId = face.trackId,
        aspect = face.boundingBox.height / face.boundingBox.width.coerceAtLeast(1f),
        mouthRatio = mouthRatio(face),
        mouthMotion = face.mouthMotionScore,
        sustained = face.mouthSustained && face.state == TrackState.ACTIVE,
    )

    private fun mouthRatio(face: FaceTrack): Float {
        return if (face.boundingBox.height > 1f) face.mouthWidthPx / face.boundingBox.height else 0f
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
