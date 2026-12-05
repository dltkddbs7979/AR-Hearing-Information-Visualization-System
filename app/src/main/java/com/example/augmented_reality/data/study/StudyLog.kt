package com.example.augmented_reality.data.study

import android.content.Context
import com.example.augmented_reality.domain.model.SpeakerMatch
import com.example.augmented_reality.domain.model.SpeechSegment
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/** 원본 음성과 대화 전문은 저장하지 않는다. 자막 시각과 화자 번호만 남긴다. */
@Singleton
class StudyLog @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val file = File(context.filesDir, "study-log.jsonl")

    fun append(segment: SpeechSegment, match: SpeakerMatch, audioSpeakerId: String?) {
        val row = JSONObject()
            .put("at", segment.endTimestamp)
            .put("session", segment.sessionId)
            .put("utterance", segment.speechId)
            .put("track", match.trackId ?: JSONObject.NULL)
            .put("speaker", audioSpeakerId ?: JSONObject.NULL)
            .put("final", segment.isFinal)
            .put("chars", segment.recognizedText.length)
            .put("audioStart", segment.startTimestamp)
            .put("audioEnd", segment.endTimestamp)
        file.appendText(row.toString() + "\n")
    }
}
