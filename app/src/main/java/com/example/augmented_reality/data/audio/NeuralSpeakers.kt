package com.example.augmented_reality.data.audio

import android.content.Context
import com.example.augmented_reality.core.audio.SpeakerScores
import com.example.augmented_reality.core.matching.KnownPerson
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * sherpa-onnx 화자 임베딩.
 * CAM++(중·영 16 kHz advanced), ERes2NetV2(짧은 발화), WeSpeaker ResNet34(CN-Celeb).
 * SpeechBrain ECAPA-TDNN은 sherpa가 읽는 ONNX로 배포되지 않아 넣지 않는다.
 * 모델 파일이 없으면 [identify]는 ran=false를 돌려 MFCC 비교가 이어서 동작한다.
 */
@Singleton
class NeuralSpeakers @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    data class Verdict(
        val ran: Boolean,
        val personId: Long?,
        val similarity: Float,
        val detail: String,
        val rejected: Boolean,
    )

    private val models = listOf(
        SpeakerModel(SpeakerScores.CAMPPLUS, "campplus.onnx"),
        SpeakerModel(SpeakerScores.ERES2NET, "eres2netv2.onnx"),
        SpeakerModel(SpeakerScores.WESPEAKER, "wespeaker.onnx"),
    )
    private val extractors = LinkedHashMap<String, SpeakerEmbeddingExtractor>()
    private var prepared = false

    fun embed(samples: FloatArray): Map<String, FloatArray> {
        ensureLoaded()
        if (samples.size < 8_000) return emptyMap()
        val vectors = LinkedHashMap<String, FloatArray>()
        for ((name, extractor) in extractors) {
            val vector = runCatching { compute(extractor, samples) }.getOrNull() ?: continue
            if (vector.isNotEmpty()) vectors[name] = vector
        }
        return vectors
    }

    fun identify(samples: FloatArray, people: List<KnownPerson>): Verdict {
        ensureLoaded()
        if (extractors.isEmpty()) {
            return Verdict(ran = false, personId = null, similarity = -1f, detail = "", rejected = false)
        }
        val sample = embed(samples)
        val enrolled = people.filter { person -> person.embeddings.isNotEmpty() }
        if (sample.isEmpty() || enrolled.isEmpty()) {
            return Verdict(
                ran = true,
                personId = null,
                similarity = 0f,
                detail = if (sample.isEmpty()) {
                    "임베딩을 만들지 못했습니다"
                } else {
                    "저장된 임베딩이 없습니다. 첫 화면에서 다시 저장하세요."
                },
                rejected = true,
            )
        }
        val ranked = enrolled.map { person ->
            person to SpeakerScores.votes(sample, person.embeddings)
        }.sortedByDescending { (_, votes) -> SpeakerScores.mean(votes) }
        val best = ranked.first()
        val bestMean = SpeakerScores.mean(best.second)
        val secondMean = ranked.getOrNull(1)?.second?.let(SpeakerScores::mean)
        val separated = secondMean == null || bestMean - secondMean >= 0.08f
        val accepted = SpeakerScores.accepts(best.second) && separated
        val scores = SpeakerScores.detail(best.second)
        return Verdict(
            ran = true,
            personId = if (accepted) best.first.id else null,
            similarity = bestMean,
            detail = if (accepted) scores else "$scores · OTHER",
            rejected = !accepted,
        )
    }

    private fun compute(extractor: SpeakerEmbeddingExtractor, samples: FloatArray): FloatArray {
        val stream = extractor.createStream()
        return try {
            stream.acceptWaveform(samples, 16_000)
            stream.inputFinished()
            extractor.compute(stream)
        } finally {
            stream.release()
        }
    }

    private fun ensureLoaded() {
        if (prepared) return
        synchronized(this) {
            if (prepared) return
            for (model in models) {
                val file = copyAsset(model.fileName) ?: continue
                val extractor = runCatching {
                    SpeakerEmbeddingExtractor(
                        assetManager = null,
                        config = SpeakerEmbeddingExtractorConfig(
                            model = file.absolutePath,
                            numThreads = 2,
                            debug = false,
                            provider = "cpu",
                        ),
                    )
                }.getOrNull() ?: continue
                extractors[model.id] = extractor
            }
            prepared = true
        }
    }

    private fun copyAsset(name: String): File? {
        val dest = File(context.filesDir, "speaker-models/$name")
        if (dest.exists() && dest.length() > 1_000_000L) return dest
        return try {
            dest.parentFile?.mkdirs()
            context.assets.open("speakers/$name").use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            if (dest.length() > 1_000_000L) dest else null
        } catch (_: Exception) {
            null
        }
    }

    private data class SpeakerModel(val id: String, val fileName: String)
}
