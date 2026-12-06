package com.example.augmented_reality.data.recognition

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.example.augmented_reality.BuildConfig
import com.example.augmented_reality.core.matching.CaptionTiming
import com.example.augmented_reality.core.recognition.ClovaTranscriptParser
import com.example.augmented_reality.core.util.MonotonicClock
import com.example.augmented_reality.domain.model.RecognitionPhase
import com.example.augmented_reality.domain.model.RecognitionStatus
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.SyllableStamp
import com.example.augmented_reality.domain.model.VoiceActivity
import com.example.augmented_reality.domain.model.VoiceCue
import com.nbp.cdncp.nest.grpc.proto.v1.NestConfig
import com.nbp.cdncp.nest.grpc.proto.v1.NestData
import com.nbp.cdncp.nest.grpc.proto.v1.NestRequest
import com.nbp.cdncp.nest.grpc.proto.v1.NestResponse
import com.nbp.cdncp.nest.grpc.proto.v1.NestServiceGrpc
import com.nbp.cdncp.nest.grpc.proto.v1.RequestType
import io.grpc.ManagedChannel
import io.grpc.Metadata
import io.grpc.okhttp.OkHttpChannelBuilder
import io.grpc.stub.MetadataUtils
import io.grpc.stub.StreamObserver
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@Singleton
class ClovaSpeechRepository @Inject constructor(
    private val clock: MonotonicClock,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val timing = CaptionTiming()
    private val _segment = MutableStateFlow<SpeechSegment?>(null)
    private val _status = MutableStateFlow(RecognitionStatus(engine = "CLOVA Speech", backend = "CLOVA Speech"))
    private val _voice = MutableStateFlow(VoiceActivity(source = "CLOVA Speech"))
    val segment: StateFlow<SpeechSegment?> = _segment
    val status: StateFlow<RecognitionStatus> = _status
    val voice: StateFlow<VoiceActivity> = _voice

    var onFatal: ((String) -> Unit)? = null
    @Volatile var pcmListener: ((ByteArray, Long) -> Unit)? = null

    private val running = AtomicBoolean(false)
    private val userStop = AtomicBoolean(false)
    private val recordRef = AtomicReference<AudioRecord?>(null)
    private val speechIds = AtomicLong(1)
    private var sessionSerial = 0
    private var sessionId = ""
    private var reconnects = 0
    private var worker: Thread? = null

    fun configured(): Boolean = BuildConfig.CLOVA_SPEECH_SECRET.isNotBlank()

    fun start() {
        if (running.get()) return
        if (!configured()) {
            publishStatus(RecognitionPhase.UNAVAILABLE, "CLOVA Speech 키가 없습니다. Android 음성 인식으로 전환합니다.")
            return
        }
        userStop.set(false)
        running.set(true)
        sessionSerial += 1
        sessionId = "clova-$sessionSerial"
        publishStatus(RecognitionPhase.LISTENING, "CLOVA Speech 연결 중")
        val thread = Thread({ runStream() }, "clova-speech")
        worker = thread
        thread.start()
    }

    fun stop() {
        userStop.set(true)
        running.set(false)
        try {
            recordRef.get()?.stop()
        } catch (_: Exception) {
        }
        worker?.join(800)
        worker = null
        publishStatus(RecognitionPhase.IDLE, "CLOVA Speech 중지")
    }

    private fun runStream() {
        var record: AudioRecord? = null
        var channel: ManagedChannel? = null
        try {
            val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) {
                fail("이 기기가 16kHz 모노 녹음을 열지 못했습니다.")
                return
            }
            record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                min * 2,
            )
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                fail("마이크를 CLOVA Speech에 열지 못했습니다.")
                return
            }
            recordRef.set(record)
            record.startRecording()
            val preRoll = readPreRoll(record)
            val originMs = clock.elapsedRealtimeMs() - preRoll.durationMs
            channel = OkHttpChannelBuilder.forAddress(HOST, PORT)
                .useTransportSecurity()
                .build()
            val metadata = Metadata()
            metadata.put(
                Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER),
                "Bearer ${BuildConfig.CLOVA_SPEECH_SECRET}",
            )
            val requests = NestServiceGrpc.newStub(channel)
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata))
                .recognize(responses(originMs))
            requests.onNext(
                NestRequest.newBuilder()
                    .setType(RequestType.CONFIG)
                    .setConfig(
                        NestConfig.newBuilder()
                            .setConfig(ClovaTranscriptParser.configJson(timing.speechEndMs, 8_000L))
                            .build(),
                    )
                    .build(),
            )
            publishStatus(RecognitionPhase.LISTENING, "CLOVA Speech 듣는 중")
            var seq = 1
            sendChunk(requests, preRoll.pcm, seq++)
            val buffer = ByteArray(SAMPLE_RATE * 2 / 25)
            while (running.get()) {
                val read = record.read(buffer, 0, buffer.size)
                if (read <= 0) continue
                val piece = buffer.copyOf(read)
                sendChunk(requests, piece, seq++)
                val heardAt = clock.elapsedRealtimeMs()
                pcmListener?.invoke(piece, heardAt)
            }
            requests.onCompleted()
        } catch (error: Exception) {
            Log.w(TAG, "CLOVA Speech 스트림이 끊겼습니다.", error)
            fail(error.message ?: "CLOVA Speech 연결에 실패했습니다.")
        } finally {
            running.set(false)
            try {
                record?.stop()
            } catch (_: Exception) {
            }
            record?.release()
            recordRef.compareAndSet(record, null)
            channel?.shutdown()
        }
    }

    private fun responses(originMs: Long) = object : StreamObserver<NestResponse> {
        override fun onNext(value: NestResponse) {
            val contents = value.contents
            val control = ClovaTranscriptParser.control(contents)
            if (control?.failed == true) {
                fail(control.message)
                return
            }
            val transcript = ClovaTranscriptParser.transcript(contents) ?: return
            val start = originMs + transcript.startOffsetMs
            val end = originMs + transcript.endOffsetMs
            val syllables = transcript.syllables.map {
                SyllableStamp(it.text, originMs + it.startMs, originMs + it.endMs)
            }
            val now = clock.elapsedRealtimeMs()
            val segment = SpeechSegment(
                speechId = speechIds.getAndIncrement(),
                recognizedText = transcript.text,
                startTimestamp = start,
                endTimestamp = end,
                recognitionConfidence = transcript.confidence,
                isFinal = transcript.epdType.isNotBlank(),
                confidenceKnown = transcript.confidenceKnown,
                sessionId = sessionId,
                audioSpeakerId = transcript.speakerLabel,
                speechTimed = true,
                syllables = syllables,
            )
            scope.launch {
                _segment.value = segment
                _voice.value = VoiceActivity(
                    active = !segment.isFinal,
                    timestamp = now,
                    cue = if (segment.isFinal) VoiceCue.ENDED else VoiceCue.STARTED,
                    source = "CLOVA Speech",
                )
                publishStatus(
                    if (segment.isFinal) RecognitionPhase.LISTENING else RecognitionPhase.SPEAKING,
                    "CLOVA Speech",
                )
            }
        }

        override fun onError(t: Throwable) {
            Log.w(TAG, "CLOVA Speech 응답 오류", t)
            fail(t.message ?: "CLOVA Speech 응답 오류")
        }

        override fun onCompleted() {
            if (!userStop.get()) fail("CLOVA Speech 연결이 종료되었습니다.")
        }
    }

    private fun sendChunk(
        requests: StreamObserver<NestRequest>,
        pcm: ByteArray,
        seq: Int,
    ) {
        if (pcm.isEmpty()) return
        requests.onNext(
            NestRequest.newBuilder()
                .setType(RequestType.DATA)
                .setData(
                    NestData.newBuilder()
                        .setChunk(com.google.protobuf.ByteString.copyFrom(pcm))
                        .setExtraContents("""{"seqId":$seq}""")
                        .build(),
                )
                .build(),
        )
    }

    private fun readPreRoll(record: AudioRecord): PreRoll {
        val limit = SAMPLE_RATE * 2 * timing.preRollMs / 1_000L
        val started = clock.elapsedRealtimeMs()
        val chunks = ArrayList<ByteArray>()
        var total = 0
        val buffer = ByteArray(SAMPLE_RATE * 2 / 20)
        while (running.get() && clock.elapsedRealtimeMs() - started < timing.preRollMs && total < limit) {
            val read = record.read(buffer, 0, buffer.size)
            if (read <= 0) continue
            chunks += buffer.copyOf(read)
            total += read
        }
        val pcm = ByteArray(total)
        var offset = 0
        for (chunk in chunks) {
            chunk.copyInto(pcm, offset)
            offset += chunk.size
        }
        val duration = if (SAMPLE_RATE == 0) 0L else total * 1_000L / (SAMPLE_RATE * 2)
        return PreRoll(pcm, duration)
    }

    private fun fail(message: String) {
        if (!running.getAndSet(false) && userStop.get()) return
        reconnects += 1
        scope.launch {
            publishStatus(RecognitionPhase.ERROR, message, recoverable = true)
            if (!userStop.get()) onFatal?.invoke(message)
        }
    }

    private fun publishStatus(phase: RecognitionPhase, message: String, recoverable: Boolean = false) {
        _status.value = RecognitionStatus(
            phase = phase,
            message = message,
            recoverable = recoverable,
            backend = "CLOVA Speech",
            engine = "CLOVA Speech gRPC",
            restartCount = reconnects,
            lastError = if (phase == RecognitionPhase.ERROR) message else "",
            utteranceOpen = running.get(),
        )
    }

    private data class PreRoll(val pcm: ByteArray, val durationMs: Long)

    private companion object {
        const val HOST = "clovaspeech-gw.ncloud.com"
        const val PORT = 50051
        const val SAMPLE_RATE = 16_000
        const val TAG = "ClovaSpeech"
    }
}
