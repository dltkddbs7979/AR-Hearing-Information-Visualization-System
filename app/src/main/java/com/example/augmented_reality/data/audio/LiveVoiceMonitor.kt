package com.example.augmented_reality.data.audio

import com.example.augmented_reality.core.audio.SpeakerScores
import com.example.augmented_reality.core.util.MonotonicClock
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * CLOVA가 이미 연 마이크 조각을 복사해 둔다.
 * 임베딩은 오디오 스레드가 아니라 별도 코루틴에서 돌리고, 이전 추론이 끝나기 전에는 새로 쌓지 않는다.
 */
@Singleton
class LiveVoiceMonitor @Inject constructor(
    private val neural: NeuralSpeakers,
    private val clock: MonotonicClock,
) {
    data class Snapshot(
        val startMs: Long,
        val endMs: Long,
        val voicedMs: Long,
        val embedding: FloatArray,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val busy = AtomicBoolean(false)
    private val chunks = ArrayDeque<Chunk>()
    private val shots = ArrayDeque<Snapshot>()
    private var job: Job? = null

    @Volatile var modelReady: Boolean = false
    @Volatile var lastInferMs: Long = -1L
    @Volatile var lastDetail: String = ""

    fun offer(pcm: ByteArray, atMs: Long) {
        if (pcm.isEmpty()) return
        val copy = pcm.copyOf()
        synchronized(chunks) {
            chunks.addLast(Chunk(copy, atMs))
            val cutoff = atMs - KEEP_MS
            while (chunks.isNotEmpty() && chunks.first().atMs < cutoff) chunks.removeFirst()
        }
    }

    fun warmup() {
        scope.launch {
            neural.embedModel(SpeakerScores.CAMPPLUS, FloatArray(8_000))
        }
    }

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                delay(HOP_MS)
                if (!busy.compareAndSet(false, true)) continue
                try {
                    analyze()
                } finally {
                    busy.set(false)
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        busy.set(false)
        synchronized(chunks) { chunks.clear() }
        synchronized(shots) { shots.clear() }
    }

    fun snapshots(): List<Snapshot> = synchronized(shots) { shots.toList() }

    private fun analyze() {
        val now = clock.elapsedRealtimeMs()
        val window = synchronized(chunks) {
            chunks.filter { now - it.atMs <= WINDOW_MS }.toList()
        }
        if (window.isEmpty()) return
        val pcm = window.fold(ByteArray(0)) { acc, chunk -> acc + chunk.pcm }
        val samples = pcmToFloat(pcm)
        val voiced = voicedMs(samples)
        if (voiced < MIN_VOICED_MS) {
            lastDetail = "음성 ${voiced}ms"
            return
        }
        val started = System.nanoTime()
        val vector = neural.embedModel(SpeakerScores.CAMPPLUS, samples)
        lastInferMs = (System.nanoTime() - started) / 1_000_000L
        if (vector.isEmpty()) {
            modelReady = false
            lastDetail = "CAM++ 없음"
            return
        }
        modelReady = true
        val start = window.first().atMs - pcmDurationMs(window.first().pcm.size)
        val snapshot = Snapshot(start, window.last().atMs, voiced, vector)
        synchronized(shots) {
            shots.addLast(snapshot)
            while (shots.size > 24) shots.removeFirst()
        }
        lastDetail = "CAM++ ${lastInferMs}ms voice=${voiced}ms"
    }

    private fun pcmToFloat(pcm: ByteArray): FloatArray {
        val count = pcm.size / 2
        return FloatArray(count) { index ->
            val low = pcm[index * 2].toInt() and 0xff
            val high = pcm[index * 2 + 1].toInt()
            ((high shl 8) or low).toShort().toFloat() / 32768f
        }
    }

    private fun voicedMs(samples: FloatArray): Long {
        if (samples.isEmpty()) return 0L
        val frame = 320
        var voicedFrames = 0
        var index = 0
        var frames = 0
        while (index + frame <= samples.size) {
            var energy = 0f
            for (offset in 0 until frame) {
                val sample = samples[index + offset]
                energy += sample * sample
            }
            if (sqrt(energy / frame) >= 0.02f) voicedFrames += 1
            frames += 1
            index += frame
        }
        if (frames == 0) return 0L
        return voicedFrames * frame * 1_000L / 16_000L
    }

    private fun pcmDurationMs(bytes: Int): Long = bytes * 1_000L / (16_000L * 2L)

    private data class Chunk(val pcm: ByteArray, val atMs: Long)

    private companion object {
        const val WINDOW_MS = 1_500L
        const val HOP_MS = 280L
        const val MIN_VOICED_MS = 800L
        const val KEEP_MS = 12_000L
    }
}
