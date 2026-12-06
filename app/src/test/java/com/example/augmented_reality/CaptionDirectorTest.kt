package com.example.augmented_reality

import com.example.augmented_reality.core.matching.CaptionDirector
import com.example.augmented_reality.core.matching.SpeakerJudgeMode
import com.example.augmented_reality.core.matching.VoiceHint
import com.example.augmented_reality.core.matching.SubtitlePresenter
import com.example.augmented_reality.core.recognition.ClovaTranscriptParser
import com.example.augmented_reality.domain.model.BoundingBox
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.domain.model.SpeakerMatch
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.SyllableStamp
import com.example.augmented_reality.domain.model.TimedMouthSample
import com.example.augmented_reality.domain.model.TrackState
import com.example.augmented_reality.domain.model.ViewGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptionDirectorTest {
    private val director = CaptionDirector()

    @Test
    fun aConfidentVoiceStaysWhenAnotherMouthOpens() {
        val lips = talking(2L, 0L, 900L)
        val hint = VoiceHint(
            ran = true,
            trackId = 1L,
            confidence = 0.7f,
            margin = 0.3f,
            unknown = false,
            overlap = false,
            shortUtterance = false,
        )
        val placed = director.accept(
            speech(1, 0L, 800L, "안녕하세요"),
            lips,
            hint,
            SpeakerJudgeMode.FUSION,
        )
        assertEquals(1L, placed.single().trackId)
    }

    @Test
    fun anUncertainVoiceFallsBackToTheMovingMouth() {
        val lips = talking(2L, 0L, 900L)
        val hint = VoiceHint(
            ran = true,
            trackId = null,
            confidence = 0f,
            margin = 0.02f,
            unknown = true,
            overlap = false,
            shortUtterance = false,
            bestScore = 0.40f,
        )
        val placed = director.accept(
            speech(1, 0L, 800L, "안녕하세요"),
            lips,
            hint,
            SpeakerJudgeMode.FUSION,
        )
        assertEquals(2L, placed.single().trackId)
    }

    @Test
    fun aClearlyDifferentVoiceIsNotGivenToEitherFace() {
        val lips = talking(2L, 0L, 900L)
        val hint = VoiceHint(
            ran = true,
            trackId = null,
            confidence = 0f,
            margin = 0.04f,
            unknown = true,
            overlap = false,
            shortUtterance = false,
            bestScore = 0.12f,
            evidence = 4,
        )
        val placed = director.accept(
            speech(1, 0L, 800L, "안녕하세요"),
            lips,
            hint,
            SpeakerJudgeMode.FUSION,
        )
        assertEquals(2L, placed.single().trackId)
    }

    @Test
    fun lateResultStaysOnTheFaceThatSpoke() {
        val lips = talking(1L, 1_000L, 1_800L) + talking(2L, 3_000L, 4_200L)
        val placed = director.accept(speech(id = 1, start = 1_000L, end = 1_800L, text = "안녕하세요"), lips)
        assertEquals(1L, placed.single().trackId)
    }

    @Test
    fun nextSpeakerDoesNotReceiveThePreviousSentence() {
        val lips = talking(1L, 1_000L, 1_800L) + talking(2L, 2_000L, 3_200L)
        val first = director.accept(speech(1, 1_000L, 1_800L, "안녕하세요"), lips).single()
        val second = director.accept(speech(2, 2_000L, 3_000L, "네 알겠습니다"), lips).single()
        assertEquals(1L, first.trackId)
        assertEquals(2L, second.trackId)
        assertEquals("안녕하세요", first.text)
    }

    @Test
    fun alternatingTurnsStayWithEachFace() {
        val lips = talking(1L, 0L, 800L) + talking(2L, 1_000L, 1_800L) + talking(1L, 2_000L, 2_800L)
        val captions = listOf(
            director.accept(speech(1, 0L, 700L, "하나"), lips).single(),
            director.accept(speech(2, 1_000L, 1_700L, "둘"), lips).single(),
            director.accept(speech(3, 2_000L, 2_700L, "셋"), lips).single(),
        )
        assertEquals(listOf(1L, 2L, 1L), captions.map { it.trackId })
    }

    @Test
    fun outOfOrderResultsUseTheSpeechInterval() {
        val lips = talking(1L, 1_000L, 1_600L) + talking(2L, 2_000L, 2_800L)
        val later = director.accept(speech(2, 2_000L, 2_700L, "나중 말"), lips).single()
        val earlier = director.accept(speech(1, 1_000L, 1_500L, "먼저 한 말"), lips).single()
        assertEquals(2L, later.trackId)
        assertEquals(1L, earlier.trackId)
    }

    @Test
    fun speakerLabelStaysMappedInsideOneSessionOnly() {
        val agree = talking(101L, 0L, 900L)
        director.accept(speech(1, 0L, 800L, "가", speaker = "1"), agree)
        director.accept(speech(2, 1_000L, 1_800L, "나", speaker = "1"), talking(101L, 1_000L, 1_800L))
        director.accept(speech(3, 2_000L, 2_800L, "다", speaker = "1"), talking(101L, 2_000L, 2_800L))
        val yawn = director.accept(
            speech(4, 3_000L, 3_800L, "라", speaker = "1"),
            talking(102L, 3_000L, 3_800L),
        ).single()
        assertEquals(101L, yawn.trackId)
        val nextSession = director.accept(
            speech(5, 4_000L, 4_800L, "다른 세션", speaker = "1", session = "clova-2"),
            talking(102L, 4_000L, 4_800L),
        ).single()
        assertEquals(102L, nextSession.trackId)
    }

    @Test
    fun uncertainMouthsStayOnAFace() {
        val lips = talking(1L, 0L, 900L) + talking(2L, 0L, 900L)
        val placed = director.accept(speech(1, 0L, 800L, "겹친 말"), lips).single()
        assertEquals(1L, placed.trackId)
    }

    @Test
    fun aMergedSentenceIsSplitBySyllableTime() {
        val lips = talking(1L, 0L, 900L) + talking(2L, 1_000L, 1_900L)
        val placed = director.accept(
            speech(
                id = 1,
                start = 0L,
                end = 1_800L,
                text = "안녕네",
                syllables = listOf(
                    SyllableStamp("안", 100L, 300L),
                    SyllableStamp("녕", 300L, 500L),
                    SyllableStamp("네", 1_200L, 1_500L),
                ),
            ),
            lips,
        )
        assertEquals(setOf(1L, 2L), placed.map { it.trackId }.toSet())
        assertTrue(placed.any { it.trackId == 1L && it.text.contains("안") })
        assertTrue(placed.any { it.trackId == 2L && it.text.contains("네") })
    }

    @Test
    fun aFinalResultIgnoresALaterPartial() {
        val lips = talking(1L, 0L, 800L)
        director.accept(speech(1, 0L, 700L, "확정", final = true), lips)
        val again = director.accept(speech(1, 0L, 700L, "이전 조각", final = false), lips)
        assertTrue(again.isEmpty() || again.single().text == "확정")
    }

    @Test
    fun configJsonDoesNotInventDiarization() {
        val json = ClovaTranscriptParser.configJson(400L, 8_000L)
        assertFalse(json.contains("diarization"))
        assertTrue(json.contains("\"language\":\"ko\""))
        val parsed = ClovaTranscriptParser.transcript(
            """{"responseType":["transcription"],"transcription":{"text":"입니다.","startTimestamp":190,"endTimestamp":840,"confidence":0.9,"epdType":"gap","alignInfos":[{"word":"입","start":190,"end":340,"confidence":0.9}]}}""",
        )
        assertEquals("입니다.", parsed?.text)
        assertNull(parsed?.speakerLabel)
        assertEquals(190L, parsed?.syllables?.single()?.startMs)
        val labeled = ClovaTranscriptParser.transcript(
            """{"transcription":{"text":"네","startTimestamp":10,"endTimestamp":80,"epdType":"period","diarization":{"label":"2"}}}""",
        )
        assertEquals("2", labeled?.speakerLabel)
    }

    @Test
    fun lockedCaptionDoesNotMoveWhenTheOtherFaceIsTalking() {
        val presenter = SubtitlePresenter(finalTtlMs = 5_000L, followLerp = 1f)
        val geometry = ViewGeometry(100, 100, 0, 400f, 800f, mirrored = false)
        val first = face(1L, 40f)
        val second = face(2L, 200f)
        presenter.onSpeech(speech(1, 0L, 500L, "안녕"), match(1L, 1L), listOf(first, second), geometry, 500L)
        presenter.onSpeech(speech(1, 0L, 500L, "안녕"), match(1L, 2L), listOf(first, second), geometry, 800L)
        val shown = presenter.snapshot(800L).single()
        assertEquals(1L, shown.trackId)
        assertEquals("안녕", shown.text)
        presenter.onFaces(listOf(second), 1_200L)
        assertEquals(1L, presenter.snapshot(1_200L).single().trackId)
        presenter.onFaces(listOf(second), 2_300L)
        val parked = presenter.snapshot(2_300L).single()
        assertEquals(1L, parked.trackId)
        assertFalse(parked.isGlobal)
    }

    private fun speech(
        id: Long,
        start: Long,
        end: Long,
        text: String,
        speaker: String? = null,
        session: String = "clova-1",
        final: Boolean = true,
        syllables: List<SyllableStamp> = emptyList(),
    ) = SpeechSegment(
        speechId = id,
        recognizedText = text,
        startTimestamp = start,
        endTimestamp = end,
        recognitionConfidence = 0.9f,
        isFinal = final,
        confidenceKnown = true,
        sessionId = session,
        audioSpeakerId = speaker,
        speechTimed = true,
        syllables = syllables,
    )

    private fun match(speechId: Long, trackId: Long) = SpeakerMatch(
        speechId = speechId,
        trackId = trackId,
        matchingConfidence = 0.9f,
        matchingTimestamp = 0L,
        matchingStatus = MatchingStatus.MATCHED,
    )

    private fun talking(trackId: Long, from: Long, to: Long): List<TimedMouthSample> {
        val samples = ArrayList<TimedMouthSample>()
        var time = from
        while (time <= to) {
            samples += TimedMouthSample(trackId, time, motion = 0.2f, quality = 0.8f, sustained = true)
            time += 50L
        }
        return samples
    }

    private fun face(id: Long, x: Float) = FaceTrack(
        trackId = id,
        boundingBox = BoundingBox(x, 40f, x + 80f, 160f),
        centerX = x + 40f,
        centerY = 100f,
        timestamp = 0L,
        trackingConfidence = 1f,
        isTracking = true,
        state = TrackState.ACTIVE,
        screenBox = BoundingBox(x, 80f, x + 80f, 200f),
        screenCenterX = x + 40f,
        screenCenterY = 140f,
        mouthQuality = 0.8f,
        mouthPointCount = 12,
        mouthWidthPx = 30f,
    )
}
