package com.example.augmented_reality.presentation.enroll

import android.os.SystemClock
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.augmented_reality.presentation.home.VOICE_SLOT_COUNT
import com.example.augmented_reality.core.audio.SpeakerScores
import com.example.augmented_reality.core.audio.VoicePrints
import com.example.augmented_reality.core.matching.KnownPerson
import com.example.augmented_reality.data.audio.NeuralSpeakers
import com.example.augmented_reality.data.audio.VoiceCapture
import com.example.augmented_reality.data.camera.CameraXController
import com.example.augmented_reality.data.people.KnownPeopleStore
import com.example.augmented_reality.domain.model.CameraStatus
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.TrackState
import com.example.augmented_reality.domain.repository.FaceRepository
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

data class VoiceSlotUi(
    val index: Int,
    val saved: Boolean,
    val name: String,
)

data class EnrollmentUiState(
    val enrolling: Boolean = false,
    val names: List<String> = emptyList(),
    val slots: List<VoiceSlotUi> = (1..VOICE_SLOT_COUNT).map { VoiceSlotUi(it, false, "") },
    val selectedSlot: Int = 1,
    val message: String = "카메라를 보고 8초 동안 이어서 말하세요. 무음은 빼고 그 말소리로 저장합니다.",
    val camera: CameraStatus = CameraStatus(),
    val lastPitchHz: Float = 0f,
    val lastAspect: Float = 0f,
)

@HiltViewModel
class EnrollmentViewModel @Inject constructor(
    private val facesRepository: FaceRepository,
    private val camera: CameraXController,
    private val voiceCapture: VoiceCapture,
    private val peopleStore: KnownPeopleStore,
    private val neural: NeuralSpeakers,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val people = ArrayList<KnownPerson>()
    private val _ui = MutableStateFlow(EnrollmentUiState())
    val ui: StateFlow<EnrollmentUiState> = _ui
    private var latestFaces = emptyList<FaceTrack>()
    private var enrollJob: kotlinx.coroutines.Job? = null

    init {
        val slot = savedStateHandle.get<Int>("slot")?.coerceIn(1, VOICE_SLOT_COUNT) ?: 1
        people.addAll(peopleStore.load())
        _ui.update { it.copy(selectedSlot = slot) }
        publish("목소리 $slot 칸입니다. 카메라를 보고 8초 동안 이어서 말하세요.")
        viewModelScope.launch {
            facesRepository.tracks.collect { latestFaces = it }
        }
        viewModelScope.launch {
            camera.status.collect { status -> _ui.update { it.copy(camera = status) } }
        }
    }

    fun start() {
        facesRepository.reset()
        camera.setFrontCamera(true)
    }

    fun bindCamera(lifecycleOwner: LifecycleOwner, previewView: PreviewView) {
        camera.bind(lifecycleOwner, previewView)
    }

    fun unbindCamera() {
        camera.unbind()
    }

    fun selectSlot(slot: Int) {
        if (enrollJob?.isActive == true || slot !in 1..VOICE_SLOT_COUNT) return
        _ui.update { it.copy(selectedSlot = slot) }
        publish("목소리 $slot 칸입니다. 카메라를 보고 8초 동안 이어서 말하세요.")
    }

    fun enroll() {
        if (enrollJob?.isActive == true) return
        val slot = _ui.value.selectedSlot.coerceIn(1, VOICE_SLOT_COUNT)
        enrollJob = viewModelScope.launch {
            _ui.update { it.copy(enrolling = true, message = "목소리 $slot 칸을 8초 동안 듣습니다. 끊지 말고 말하세요.") }
            val motion = HashMap<Long, Float>()
            val aspectSum = HashMap<Long, Float>()
            val mouthSum = HashMap<Long, Float>()
            val counts = HashMap<Long, Int>()
            val samplesDeferred = async(Dispatchers.IO) { voiceCapture.capture(8_000) }
            val started = SystemClock.elapsedRealtime()
            while (samplesDeferred.isActive && SystemClock.elapsedRealtime() - started < 9_000L) {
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
                publish("말하는 얼굴을 찾지 못했습니다. 셀카로 얼굴을 보이게 하고 다시 말하세요.")
                return@launch
            }
            _ui.update { it.copy(message = "CAM++, ERes2NetV2, WeSpeaker로 목소리를 저장합니다.") }
            val embeddings = withContext(Dispatchers.Default) {
                neural.embed(samples).mapValues { (_, vector) -> vector.toList() }
            }
            val print = VoicePrints.extract(samples, 16_000, minFrames = 20)
            if (embeddings.isEmpty() && print == null) {
                publish("8초를 들었지만 마이크 입력이 거의 없습니다. 입을 마이크에 가깝게 하고 다시 말하세요.")
                return@launch
            }
            val count = (counts[trackId] ?: 1).coerceAtLeast(1)
            val person = KnownPerson(
                id = slot.toLong(),
                name = "목소리 $slot",
                trackId = -1L,
                aspect = (aspectSum[trackId] ?: count.toFloat()) / count,
                mouthRatio = (mouthSum[trackId] ?: 0f) / count,
                pitchHz = print?.pitchHz ?: 0f,
                mfcc = print?.mfcc ?: emptyList(),
                embeddings = embeddings,
            )
            val existing = people.indexOfFirst { it.id == person.id }
            if (existing >= 0) people[existing] = person else people += person
            peopleStore.save(people.toList())
            _ui.update { it.copy(lastPitchHz = person.pitchHz, lastAspect = person.aspect) }
            val stored = if (embeddings.isEmpty()) {
                "MFCC"
            } else {
                embeddings.keys.joinToString(", ") { SpeakerScores.labels[it] ?: it }
            }
            publish("${person.name} 저장됨. $stored, 피치 ${person.pitchHz.toInt()}Hz, 얼굴 비율 ${"%.2f".format(person.aspect)}.")
        }
    }

    fun clearSelected() {
        if (enrollJob?.isActive == true) return
        val slot = _ui.value.selectedSlot
        people.removeAll { it.id == slot.toLong() }
        if (people.isEmpty()) peopleStore.clear() else peopleStore.save(people.toList())
        _ui.update { it.copy(lastPitchHz = 0f, lastAspect = 0f) }
        publish("목소리 $slot 칸을 지웠습니다.")
    }

    override fun onCleared() {
        enrollJob?.cancel()
        voiceCapture.stopLive()
        camera.unbind()
        super.onCleared()
    }

    private fun publish(message: String) {
        _ui.update {
            it.copy(
                enrolling = false,
                names = people.map { person -> person.name },
                slots = (1..VOICE_SLOT_COUNT).map { index ->
                    val saved = people.firstOrNull { person -> person.id == index.toLong() }
                    VoiceSlotUi(index, saved != null, saved?.name.orEmpty())
                },
                message = message,
            )
        }
    }

    private fun mouthRatio(face: FaceTrack): Float {
        return if (face.boundingBox.height > 1f) face.mouthWidthPx / face.boundingBox.height else 0f
    }
}
