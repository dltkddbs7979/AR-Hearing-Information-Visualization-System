package com.example.augmented_reality.data.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import com.example.augmented_reality.core.audio.PitchEstimator
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.sqrt

@Singleton
class VoiceCapture @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    @Volatile var running: Boolean = false
        private set
    @Volatile var latestHz: Float? = null
        private set
    @Volatile var updatedAtMs: Long = 0L
        private set

    private val lock = Any()
    private var liveThread: Thread? = null

    @SuppressLint("MissingPermission")
    fun capture(
        durationMs: Int,
        sampleRate: Int = SAMPLE_RATE,
        source: Int = MediaRecorder.AudioSource.MIC,
    ): FloatArray {
        synchronized(lock) {
            stopLiveLocked()
            val record = open(sampleRate, source) ?: return FloatArray(0)
            val output = ArrayList<Float>(sampleRate * durationMs / 1000)
            try {
                record.startRecording()
                val buffer = ShortArray(max(record.bufferSizeInFrames, 640))
                val deadline = SystemClock.elapsedRealtime() + durationMs
                while (SystemClock.elapsedRealtime() < deadline) {
                    val count = record.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    if (count == 0) continue
                    for (index in 0 until count) {
                        output += buffer[index] / 32768f
                    }
                }
            } catch (_: Exception) {
                return FloatArray(0)
            } finally {
                release(record)
            }
            return output.toFloatArray()
        }
    }

    @SuppressLint("MissingPermission")
    fun startLive(sampleRate: Int = SAMPLE_RATE) {
        synchronized(lock) {
            if (running) return
            val record = open(sampleRate) ?: return
            running = true
            latestHz = null
            liveThread = Thread({
                try {
                    record.startRecording()
                    val buffer = ShortArray(640)
                    val window = FloatArray(640)
                    while (running) {
                        val count = record.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        if (count < window.size) continue
                        for (index in window.indices) window[index] = buffer[index] / 32768f
                        val hz = PitchEstimator.hz(window, sampleRate)
                        if (hz != null) {
                            latestHz = hz
                            updatedAtMs = SystemClock.elapsedRealtime()
                        }
                    }
                } catch (_: Exception) {
                    latestHz = null
                } finally {
                    running = false
                    release(record)
                }
            }, "voice-pitch").also { it.start() }
        }
    }

    @SuppressLint("MissingPermission")
    fun captureVoiced(
        sampleRate: Int = SAMPLE_RATE,
        minVoicedMs: Int = 450,
        maxMs: Int = 1_600,
    ): FloatArray {
        synchronized(lock) {
            stopLiveLocked()
            val record = open(sampleRate) ?: return FloatArray(0)
            val voiced = ArrayList<Float>(sampleRate)
            try {
                record.startRecording()
                val buffer = ShortArray(640)
                val started = SystemClock.elapsedRealtime()
                var voicedMs = 0
                while (SystemClock.elapsedRealtime() - started < maxMs && voicedMs < minVoicedMs) {
                    val count = record.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    if (count == 0) continue
                    var energy = 0.0
                    for (index in 0 until count) {
                        val sample = buffer[index] / 32768f
                        energy += sample * sample
                    }
                    if (sqrt(energy / count) < 0.008) continue
                    for (index in 0 until count) voiced += buffer[index] / 32768f
                    voicedMs += count * 1_000 / sampleRate
                }
            } catch (_: Exception) {
                return FloatArray(0)
            } finally {
                release(record)
            }
            return voiced.toFloatArray()
        }
    }

    fun stopLive() {
        synchronized(lock) { stopLiveLocked() }
    }

    private fun stopLiveLocked() {
        running = false
        liveThread?.join(400)
        liveThread = null
        latestHz = null
    }

    @SuppressLint("MissingPermission")
    private fun open(
        sampleRate: Int,
        source: Int = MediaRecorder.AudioSource.VOICE_RECOGNITION,
    ): AudioRecord? {
        if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val min = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (min <= 0) return null
        val record = try {
            AudioRecord(
                source,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                max(min, 640 * 2) * 2,
            )
        } catch (_: Exception) {
            return null
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }
        return record
    }

    private fun release(record: AudioRecord) {
        try {
            record.stop()
        } catch (_: Exception) {
        }
        record.release()
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
    }
}
