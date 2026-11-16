package com.example.augmented_reality.domain.usecase

import com.example.augmented_reality.core.matching.SpeakerMatchingEngine
import com.example.augmented_reality.domain.model.AudioDirection
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.SpeakerMatch
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.SubtitleMode
import javax.inject.Inject

data class MatchRequest(
    val speech: SpeechSegment,
    val faces: List<FaceTrack>,
    val direction: AudioDirection,
    val faceAzimuths: Map<Long, Float>,
    val coordinateValid: Boolean,
    val subtitleMode: SubtitleMode,
    val now: Long,
)

class MatchSpeakerUseCase @Inject constructor(
    private val engine: SpeakerMatchingEngine,
) {
    fun execute(request: MatchRequest): SpeakerMatch {
        return engine.match(
            speech = request.speech,
            faces = request.faces,
            direction = request.direction,
            faceAzimuths = request.faceAzimuths,
            coordinateValid = request.coordinateValid,
            forceGlobal = request.subtitleMode == SubtitleMode.GLOBAL,
            now = request.now,
        )
    }
}
