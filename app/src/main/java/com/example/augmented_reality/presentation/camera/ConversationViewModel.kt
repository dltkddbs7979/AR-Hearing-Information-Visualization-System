package com.example.augmented_reality.presentation.camera

import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.augmented_reality.core.coordinate.CoordinateMapper
import com.example.augmented_reality.core.matching.SubtitlePresenter
import com.example.augmented_reality.core.util.MonotonicClock
import com.example.augmented_reality.core.vision.VisualSpeakerMatcher
import com.example.augmented_reality.data.camera.CameraXController
import com.example.augmented_reality.data.camera.KoreanLipVerifier
import com.example.augmented_reality.domain.model.*
import com.example.augmented_reality.domain.repository.*
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

data class ConversationUiState(
    val faces: List<FaceTrack> = emptyList(),
    val anchors: List<SubtitleAnchor> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val recognition: RecognitionStatus = RecognitionStatus(),
    val match: SpeakerMatch? = null,
    val camera: CameraStatus = CameraStatus(),
    val frameStats: FrameStats = FrameStats(),
    val lipScores: Map<Long,Float> = emptyMap(),
    val rmsUsed: Boolean = false,
    val modelStatus: String = "한국어 모델 확인 중",
    val verificationNote: String = "",
    val verificationMs: Long = 0,
    val callbackToUiMs: Long = 0,
)

@HiltViewModel
class ConversationViewModel @Inject constructor(
    private val facesRepository: FaceRepository,
    private val speech: SpeechRecognitionRepository,
    private val settingsRepository: SettingsRepository,
    private val camera: CameraXController,
    private val clock: MonotonicClock,
    private val verifier: KoreanLipVerifier,
) : ViewModel() {
    private val presenter = SubtitlePresenter()
    private val matcher = VisualSpeakerMatcher()
    private val _ui = MutableStateFlow(ConversationUiState())
    val ui: StateFlow<ConversationUiState> = _ui
    private var sessionStarted = false
    private var sessionStart = 0L
    private var viewWidth = 0f
    private var viewHeight = 0f
    private var latestFaces = emptyList<FaceTrack>()
    private var latestSegment: SpeechSegment? = null
    private var latestStats = FrameStats()
    private var latestSettings = AppSettings()
    private var lastMatchAt = 0L
    private var verifiedMatch: SpeakerMatch? = null
    private var verificationJob: Job? = null
    private val ends = LinkedHashMap<Long,Long>()
    init {
        viewModelScope.launch { settingsRepository.settings.collect { settings ->
            val languageChanged = sessionStarted && settings.languageTag != latestSettings.languageTag
            latestSettings = settings
            verifier.enabled = settings.koreanVerification && settings.directionEstimationEnabled && settings.languageTag == "ko-KR" && settings.subtitleMode == SubtitleMode.SPEAKER_ANCHORED
            if (!verifier.enabled) { verifier.clear(); verifiedMatch=null }
            if (languageChanged) speech.updateLanguage(settings.languageTag)
            _ui.update { it.copy(settings=settings) }
            latestSegment?.takeIf { clock.elapsedRealtimeMs()-it.endTimestamp<6000L }?.let { align(it) }
        } }
        viewModelScope.launch { facesRepository.frameStats.collect { stats -> latestStats=stats } }
        viewModelScope.launch { facesRepository.tracks.collect { tracks ->
            if (!sessionStarted) return@collect
            latestFaces=tracks
            val now=clock.elapsedRealtimeMs()
            matcher.onFaces(tracks,now)
            val segment=latestSegment
            if (segment != null && !segment.isFinal && now-lastMatchAt >= 220L && now-segment.endTimestamp < 2000L) align(segment)
            else reposition()
        } }
        viewModelScope.launch { speech.cues.collect { cue ->
            if (!sessionStarted || cue.timestamp < sessionStart) return@collect
            matcher.onCue(cue)
            if(cue.kind==SpeechCueKind.END) { ends[cue.speechId]=cue.timestamp; while(ends.size>16) ends.remove(ends.keys.first()) }
        } }
        viewModelScope.launch { speech.segment.collect { segment ->
            if (!sessionStarted || segment == null || segment.endTimestamp < sessionStart) return@collect
            if (latestSegment?.speechId != segment.speechId) {
                verifiedMatch=null
                _ui.update { it.copy(verificationNote="",verificationMs=0) }
            }
            latestSegment=segment
            // Publish original STT before attempting any visual match or inference.
            showImmediately(segment)
            align(segment)
            if(segment.isFinal) scheduleVerification(segment)
            if (latestSettings.debugMode) android.util.Log.d("KLS_METRIC", "id=${segment.speechId},final=${segment.isFinal},callback_to_state_ms=${_ui.value.callbackToUiMs},faces=${_ui.value.frameStats.faceCount},fps=${_ui.value.frameStats.fps}")
        } }
        viewModelScope.launch { speech.status.collect { status -> _ui.update { it.copy(recognition=status) } } }
        viewModelScope.launch { camera.status.collect { status -> _ui.update { it.copy(camera=status) } } }
        viewModelScope.launch { verifier.status.collect { status -> _ui.update { it.copy(modelStatus=status) } } }
        viewModelScope.launch { while (true) { delay(300); if(sessionStarted) reposition() } }
    }
    fun startSession() {
        if (sessionStarted) return
        sessionStarted=true; sessionStart=clock.elapsedRealtimeMs(); latestSegment=null; latestFaces=emptyList(); latestStats=FrameStats(); verifiedMatch=null; ends.clear(); matcher.clear(); presenter.clear(); facesRepository.reset()
        speech.start(latestSettings.languageTag)
    }
    fun stopSession() {
        if(!sessionStarted) return
        sessionStarted=false; verificationJob?.cancel(); speech.stop(); camera.unbind(); verifier.clear(); latestSegment=null; latestFaces=emptyList(); verifiedMatch=null; presenter.clear(); matcher.clear(); ends.clear()
        _ui.update { it.copy(anchors=emptyList(),faces=emptyList(),match=null,verificationNote="") }
    }
    fun retryRecognition() { speech.retry() }
    fun onViewSize(width: Float, height: Float) {
        if(width<=0 || height<=0) return
        val first = viewWidth<=1 || viewHeight<=1
        viewWidth=width; viewHeight=height
        if(first) latestSegment?.let { align(it) } else reposition()
    }
    fun bindCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) { camera.bind(lifecycleOwner,previewView) }
    fun unbindCamera() { camera.unbind() }
    fun switchCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        verificationJob?.cancel(); verifier.clear(); matcher.clear(); presenter.clear(); verifiedMatch=null; latestFaces=emptyList(); latestStats=FrameStats(); facesRepository.reset()
        latestSegment?.let { showImmediately(it) }
        camera.switchCamera(lifecycleOwner,previewView)
    }
    override fun onCleared() { speech.stop(); camera.shutdown(); verifier.clear(); super.onCleared() }
    private fun geometry(): ViewGeometry = ViewGeometry(latestStats.analysisWidth,latestStats.analysisHeight,latestStats.rotationDegrees,viewWidth,viewHeight,latestStats.mirrored)
    private fun captionGeometry(): ViewGeometry = geometry().let { if (it.isValid) it else ViewGeometry(1,1,0,viewWidth,viewHeight,false) }
    private fun screenFaces(g: ViewGeometry): List<FaceTrack> = latestFaces.map { CoordinateMapper.toScreen(it,g) }.filter { f ->
        val b=f.screenBox
        b!=null && b.right>0 && b.left<g.viewWidth && b.bottom>0 && b.top<g.viewHeight && clock.elapsedRealtimeMs()-f.timestamp<700
    }
    private fun showImmediately(segment: SpeechSegment) {
        val now=clock.elapsedRealtimeMs(); val faces=screenFaces(geometry())
        val old=_ui.value.match?.takeIf { it.speechId==segment.speechId && (it.contentVerified || latestSettings.showCandidates) && faces.any { f -> f.trackId==it.trackId && f.isTracking } }
        val match=old ?: SpeakerMatch(segment.speechId,null,0f,now,MatchingStatus.LOW_CONFIDENCE)
        presenter.onSpeech(segment,match,faces,captionGeometry(),now)
        _ui.update { it.copy(anchors=presenter.snapshot(now),callbackToUiMs=(now-segment.endTimestamp).coerceAtLeast(0)) }
    }
    private fun align(segment: SpeechSegment) {
        val now=clock.elapsedRealtimeMs(); lastMatchAt=now
        val g=geometry(); val faces=screenFaces(g)
        val enabled=latestSettings.directionEstimationEnabled && latestSettings.subtitleMode==SubtitleMode.SPEAKER_ANCHORED
        val candidate=matcher.match(segment,faces,enabled,g.isValid,now)
        val verified=verifiedMatch?.takeIf { enabled && verifier.enabled && it.speechId==segment.speechId && faces.any { f -> f.trackId==it.trackId && f.isTracking } }
        val match=verified ?: if(latestSettings.showCandidates) candidate else candidate.copy(trackId=null,matchingStatus=if(candidate.matchingStatus==MatchingStatus.MATCHED) MatchingStatus.LOW_CONFIDENCE else candidate.matchingStatus)
        presenter.onSpeech(segment,match,faces,captionGeometry(),now)
        presenter.onFaces(faces,now)
        _ui.update { it.copy(faces=faces,anchors=presenter.snapshot(now),settings=latestSettings,match=match,frameStats=latestStats,lipScores=matcher.lastScores,rmsUsed=matcher.rmsUsed) }
    }
    private fun scheduleVerification(segment: SpeechSegment) {
        if (!verifier.enabled || !sessionStarted) return
        // Never queue up native inference; skip when still processing the previous utterance.
        if (verificationJob?.isActive == true) { _ui.update { it.copy(verificationNote="이전 추론 실행 중 · 이번 문장 미검증") }; return }
        val end=ends[segment.speechId] ?: run { _ui.update { it.copy(verificationNote="발화 종료 시점 없음 · 미검증") }; return }
        val visible=screenFaces(geometry()).filter { it.isTracking }
        val scores=matcher.lastScores
        // Require motion evidence for at least one; never ignore a plausible third candidate.
        if (visible.isEmpty() || visible.any { it.trackId !in scores }) return
        val candidates=visible.filter { (scores[it.trackId] ?: 0f) >= .18f }.sortedByDescending { scores[it.trackId] }
        if (candidates.isEmpty() || (scores[candidates.first().trackId] ?: 0f)<.34f || candidates.size>2) return
        val ids=candidates.map { it.trackId }.toSet()
        val request=verifier.request(segment.recognizedText,ids,segment.startTimestamp,end)
            ?: run { _ui.update { it.copy(verificationNote="모델 또는 발화 영상 부족 · 미검증") }; return }
        val started=sessionStart
        verificationJob=viewModelScope.launch {
            _ui.update { it.copy(verificationNote="한국어 문장 검증 중 · STT 계속") }
            val result=withContext(Dispatchers.Default) { verifier.verify(request) }
            if (!sessionStarted || started!=sessionStart || !verifier.enabled) return@launch
            _ui.update { it.copy(verificationNote=result.note,verificationMs=result.elapsedMs) }
            if (latestSettings.debugMode) android.util.Log.d("KLS_METRIC", "id=${segment.speechId},inference_ms=${result.elapsedMs},matched=${result.match!=null}")
            val selected=result.match ?: return@launch
            val now=clock.elapsedRealtimeMs()
            if (now-segment.endTimestamp>3500 || screenFaces(geometry()).none { it.trackId==selected.id && it.isTracking }) return@launch
            val confirmed = SpeakerMatch(segment.speechId,selected.id,selected.targetScore,now,MatchingStatus.MATCHED,contentVerified=true)
            if (latestSegment?.speechId == segment.speechId) {
                verifiedMatch=confirmed
                align(segment)
            } else {
                presenter.onSpeech(segment,confirmed,screenFaces(geometry()),captionGeometry(),now)
                reposition()
            }
        }
    }
    private fun reposition() {
        val g=geometry(); val faces=screenFaces(g); val now=clock.elapsedRealtimeMs()
        if(g.isValid) presenter.onFaces(faces,now)
        _ui.update { it.copy(faces=faces,anchors=presenter.snapshot(now),settings=latestSettings,frameStats=latestStats) }
    }
}
