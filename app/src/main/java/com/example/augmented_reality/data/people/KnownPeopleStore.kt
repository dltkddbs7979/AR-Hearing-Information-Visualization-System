package com.example.augmented_reality.data.people

import android.content.Context
import com.example.augmented_reality.core.matching.KnownPerson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class KnownPeopleStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val directory = File(context.filesDir, "known-people").apply { mkdirs() }
    private val faces = File(directory, "faces.txt")
    private val voices = File(directory, "voices.txt")
    private val legacy = File(context.filesDir, "known-people.txt")

    fun load(): List<KnownPerson> {
        if (faces.exists()) {
            val voiceById = if (voices.exists()) voices.readLines().mapNotNull(::parseVoice).toMap() else emptyMap()
            return faces.readLines().mapNotNull { line -> parseFace(line, voiceById) }
        }
        if (!legacy.exists()) return emptyList()
        return legacy.readLines().mapNotNull(::parseLegacy)
    }

    fun save(people: List<KnownPerson>) {
        directory.mkdirs()
        faces.writeText(
            people.joinToString("\n") { person ->
                listOf(
                    person.id,
                    person.name.replace('\t', ' '),
                    person.aspect,
                    person.mouthRatio,
                ).joinToString("\t")
            },
        )
        voices.writeText(
            people.joinToString("\n") { person ->
                val coefficients = person.mfcc.joinToString(",") { "%.5f".format(it) }
                val embeddings = encodeEmbeddings(person.embeddings)
                listOf(person.id, person.pitchHz, coefficients, embeddings).joinToString("\t")
            },
        )
    }

    fun clear() {
        faces.delete()
        voices.delete()
        legacy.delete()
    }

    private fun parseFace(line: String, voicesById: Map<Long, VoiceRecord>): KnownPerson? {
        val parts = line.split('\t')
        if (parts.size < 4) return null
        val id = parts[0].toLongOrNull() ?: return null
        val aspect = parts[2].toFloatOrNull() ?: return null
        val mouth = parts[3].toFloatOrNull() ?: return null
        val voice = voicesById[id]
        return KnownPerson(
            id = id,
            name = parts[1].ifBlank { "친구 $id" },
            trackId = -1L,
            aspect = aspect,
            mouthRatio = mouth,
            pitchHz = voice?.pitchHz ?: 0f,
            mfcc = voice?.mfcc ?: emptyList(),
            embeddings = voice?.embeddings ?: emptyMap(),
        )
    }

    private fun parseVoice(line: String): Pair<Long, VoiceRecord>? {
        val parts = line.split('\t')
        if (parts.size < 3) return null
        val id = parts[0].toLongOrNull() ?: return null
        val pitch = parts[1].toFloatOrNull() ?: return null
        val mfcc = parts[2].split(",").mapNotNull { it.toFloatOrNull() }
        val embeddings = if (parts.size >= 4) decodeEmbeddings(parts[3]) else emptyMap()
        return id to VoiceRecord(pitch, mfcc, embeddings)
    }

    private fun encodeEmbeddings(embeddings: Map<String, List<Float>>): String {
        return embeddings.entries.joinToString("|") { (name, values) ->
            name + ":" + values.joinToString(",") { "%.5f".format(it) }
        }
    }

    private fun decodeEmbeddings(text: String): Map<String, List<Float>> {
        if (text.isBlank()) return emptyMap()
        val decoded = LinkedHashMap<String, List<Float>>()
        text.split("|").forEach { entry ->
            val name = entry.substringBefore(":", "")
            val values = entry.substringAfter(":", "").split(",").mapNotNull { it.toFloatOrNull() }
            if (name.isNotBlank() && values.isNotEmpty()) decoded[name] = values
        }
        return decoded
    }

    private fun parseLegacy(line: String): KnownPerson? {
        val parts = line.split('\t')
        if (parts.size < 5) return null
        val id = parts[0].toLongOrNull() ?: return null
        val aspect = parts[2].toFloatOrNull() ?: return null
        val mouth = parts[3].toFloatOrNull() ?: return null
        val pitch = parts[4].toFloatOrNull() ?: return null
        return KnownPerson(
            id = id,
            name = parts[1].ifBlank { "친구 $id" },
            trackId = -1L,
            aspect = aspect,
            mouthRatio = mouth,
            pitchHz = pitch,
        )
    }

    private data class VoiceRecord(
        val pitchHz: Float,
        val mfcc: List<Float>,
        val embeddings: Map<String, List<Float>> = emptyMap(),
    )
}
