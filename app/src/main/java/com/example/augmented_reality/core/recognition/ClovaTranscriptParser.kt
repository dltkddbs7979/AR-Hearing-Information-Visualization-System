package com.example.augmented_reality.core.recognition

import com.example.augmented_reality.domain.model.SyllableStamp

data class ClovaTranscript(
    val text: String,
    val startOffsetMs: Long,
    val endOffsetMs: Long,
    val confidence: Float,
    val confidenceKnown: Boolean,
    val epdType: String,
    val speakerLabel: String?,
    val syllables: List<SyllableStamp>,
)

data class ClovaControl(
    val failed: Boolean,
    val message: String,
)

/**
 * 실시간 gRPC 응답에서 문서에 있는 transcription 필드만 읽는다.
 * 화자 번호는 응답 JSON에 diarization.label 또는 speaker.label이 있을 때만 꺼낸다.
 * 요청 설정에는 화자 분할 필드를 넣지 않는다. 실시간 명세에 그 필드가 없다.
 */
object ClovaTranscriptParser {
    fun configJson(gapThresholdMs: Long, durationThresholdMs: Long): String {
        return """{"transcription":{"language":"ko"},"semanticEpd":{"skipEmptyText":true,"useWordEpd":true,"usePeriodEpd":true,"gapThreshold":$gapThresholdMs,"durationThreshold":$durationThresholdMs,"syllableThreshold":0}}"""
    }

    fun control(contents: String): ClovaControl? {
        val root = Json.readObject(contents) ?: return ClovaControl(true, "응답이 JSON이 아닙니다.")
        val status = root.obj("recognize")?.str("status").orEmpty()
        if (status.isNotBlank() && !status.equals("Success", ignoreCase = true)) {
            return ClovaControl(true, status)
        }
        val configStatus = root.obj("config")?.str("status").orEmpty()
        if (configStatus.isNotBlank() && !configStatus.equals("Success", ignoreCase = true)) {
            return ClovaControl(true, configStatus)
        }
        val known = root.has("responseType") || root.has("recognize") || root.has("config") || root.has("transcription")
        if (!known) return ClovaControl(true, "인식 응답 형식이 아닙니다.")
        return null
    }

    fun transcript(contents: String): ClovaTranscript? {
        val root = Json.readObject(contents) ?: return null
        val transcription = root.obj("transcription") ?: return null
        val text = transcription.str("text")
        if (text.isBlank()) return null
        val start = transcription.long("startTimestamp")
        val end = transcription.long("endTimestamp", start)
        val confidence = transcription.doubleOrNull("confidence")
        val syllables = transcription.arr("alignInfos").mapNotNull { item ->
            val word = item.str("word")
            if (word.isEmpty()) return@mapNotNull null
            SyllableStamp(
                text = word,
                startMs = item.long("start", start),
                endMs = item.long("end", start),
            )
        }
        return ClovaTranscript(
            text = text,
            startOffsetMs = start,
            endOffsetMs = end.coerceAtLeast(start),
            confidence = confidence?.toFloat()?.coerceIn(0f, 1f) ?: 0f,
            confidenceKnown = confidence != null,
            epdType = transcription.str("epdType"),
            speakerLabel = speakerLabel(transcription),
            syllables = syllables,
        )
    }

    private fun speakerLabel(transcription: Json.Obj): String? {
        val diarization = transcription.obj("diarization")?.str("label").orEmpty()
        if (diarization.isNotBlank()) return diarization
        return transcription.obj("speaker")?.str("label")?.takeIf { it.isNotBlank() }
    }
}

/** 유닛 테스트에서 Android org.json 스텁에 의존하지 않는 최소 JSON 읽기. */
private sealed class Json {
    class Obj(val fields: Map<String, Json>) : Json()
    class Arr(val items: List<Json>) : Json()
    class Str(val value: String) : Json()
    class Num(val value: String) : Json()
    data object Other : Json()

    fun obj(key: String): Obj? = (this as? Obj)?.fields?.get(key) as? Obj

    fun arr(key: String): List<Json> = ((this as? Obj)?.fields?.get(key) as? Arr)?.items.orEmpty()

    fun str(key: String): String = when (val value = (this as? Obj)?.fields?.get(key)) {
        is Str -> value.value
        is Num -> value.value
        else -> ""
    }

    fun long(key: String, default: Long = 0L): Long {
        val raw = (this as? Obj)?.fields?.get(key) as? Num ?: return default
        return raw.value.toLongOrNull() ?: raw.value.toDoubleOrNull()?.toLong() ?: default
    }

    fun doubleOrNull(key: String): Double? {
        val raw = (this as? Obj)?.fields?.get(key) as? Num ?: return null
        return raw.value.toDoubleOrNull()
    }

    fun has(key: String): Boolean = (this as? Obj)?.fields?.containsKey(key) == true

    companion object {
        fun readObject(text: String): Obj? = runCatching { Parser(text).parse() as? Obj }.getOrNull()
    }

    private class Parser(private val text: String) {
        private var index = 0

        fun parse(): Json {
            skip()
            val value = value()
            skip()
            if (index != text.length) error("trailing")
            return value
        }

        private fun value(): Json {
            skip()
            return when (peek()) {
                '{' -> objectValue()
                '[' -> arrayValue()
                '"' -> Str(string())
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                else -> number()
            }
        }

        private fun objectValue(): Obj {
            expect('{')
            val fields = LinkedHashMap<String, Json>()
            skip()
            if (peek() == '}') {
                index++
                return Obj(fields)
            }
            while (index < text.length) {
                skip()
                val key = string()
                skip()
                expect(':')
                fields[key] = value()
                skip()
                when (peek()) {
                    ',' -> index++
                    '}' -> {
                        index++
                        return Obj(fields)
                    }
                    else -> error("object")
                }
            }
            error("object")
        }

        private fun arrayValue(): Arr {
            expect('[')
            val items = ArrayList<Json>()
            skip()
            if (peek() == ']') {
                index++
                return Arr(items)
            }
            while (index < text.length) {
                items += value()
                skip()
                when (peek()) {
                    ',' -> index++
                    ']' -> {
                        index++
                        return Arr(items)
                    }
                    else -> error("array")
                }
            }
            error("array")
        }

        private fun string(): String {
            expect('"')
            val out = StringBuilder()
            while (index < text.length) {
                val char = text[index++]
                when (char) {
                    '"' -> return out.toString()
                    '\\' -> out.append(escape())
                    else -> out.append(char)
                }
            }
            error("string")
        }

        private fun escape(): Char {
            if (index >= text.length) error("escape")
            return when (val char = text[index++]) {
                '"', '\\', '/' -> char
                'b' -> '\b'
                'f' -> '\u000C'
                'n' -> '\n'
                'r' -> '\r'
                't' -> '\t'
                'u' -> {
                    val hex = text.substring(index, (index + 4).coerceAtMost(text.length))
                    index += hex.length
                    hex.toInt(16).toChar()
                }
                else -> char
            }
        }

        private fun number(): Num {
            val start = index
            if (peek() == '-') index++
            while (index < text.length && text[index] in '0'..'9') index++
            if (peek() == '.') {
                index++
                while (index < text.length && text[index] in '0'..'9') index++
            }
            if (peek() == 'e' || peek() == 'E') {
                index++
                if (peek() == '+' || peek() == '-') index++
                while (index < text.length && text[index] in '0'..'9') index++
            }
            if (index == start) error("number")
            return Num(text.substring(start, index))
        }

        private fun literal(token: String): Other {
            if (!text.startsWith(token, index)) error(token)
            index += token.length
            return Other
        }

        private fun skip() {
            while (index < text.length && text[index].isWhitespace()) index++
        }

        private fun peek(): Char = if (index < text.length) text[index] else '\u0000'

        private fun expect(char: Char) {
            if (peek() != char) error("expected $char")
            index++
        }
    }
}
