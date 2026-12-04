package com.example.augmented_reality.data.audio

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import com.example.augmented_reality.core.audio.AudioDirectionEstimator
import com.example.augmented_reality.core.audio.ChannelIndependence
import com.example.augmented_reality.core.audio.DirectionCapabilityDecider
import com.example.augmented_reality.core.audio.DirectionSmoother
import com.example.augmented_reality.core.audio.GccPhatEstimator
import com.example.augmented_reality.core.audio.MicGeometryConfig
import com.example.augmented_reality.core.audio.estimatorFor
import com.example.augmented_reality.core.util.MonotonicClock
import com.example.augmented_reality.domain.model.AudioDeviceSnapshot
import com.example.augmented_reality.domain.model.AudioDirection
import com.example.augmented_reality.domain.model.AudioInputProfile
import com.example.augmented_reality.domain.model.DirectionCapability
import com.example.augmented_reality.domain.model.EstimationMethod
import com.example.augmented_reality.domain.repository.AudioDirectionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class AudioDirectionRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: MonotonicClock,
    private val gccPhat: GccPhatEstimator,
    private val geometry: MicGeometryConfig,
) : AudioDirectionRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionMutex = Mutex()
    private val smoother = DirectionSmoother()
    private val _direction = MutableStateFlow(AudioDirection.invalid(0L))
    private val _capability = MutableStateFlow(DirectionCapability.UNKNOWN)
    private val _profile = MutableStateFlow<AudioInputProfile?>(null)
    private val _note = MutableStateFlow("")
    override val direction: StateFlow<AudioDirection> = _direction
    override val capability: StateFlow<DirectionCapability> = _capability
    override val profile: StateFlow<AudioInputProfile?> = _profile
    override val note: StateFlow<String> = _note

    @Volatile
    private var running = false
    private var worker: Thread? = null
    private var record: AudioRecord? = null
    private var enabled = true

    override fun start(enabled: Boolean) {
        this.enabled = enabled
        scope.launch {
            sessionMutex.withLock {
                stopLocked()
                if (!enabled) {
                    _note.value = "GCC-PHAT 방향 추정은 꺼져 있습니다. 화자 자막은 입 움직임과 같은 시각의 음성으로 고릅니다."
                    _direction.value = AudioDirection.invalid(
                        clock.elapsedRealtimeMs(),
                        EstimationMethod.UNSUPPORTED,
                    )
                    return@withLock
                }
                val opened = openBest()
                val profile = profileOf(opened)
                _profile.value = profile
                _capability.value = profile.capability
                Log.i(TAG, profile.report)
                if (profile.capability != DirectionCapability.SUPPORTED_MULTI_CHANNEL || opened == null) {
                    opened?.release()
                    _note.value = unsupportedNote(profile.capability)
                    _direction.value = AudioDirection.invalid(
                        clock.elapsedRealtimeMs(),
                        EstimationMethod.UNSUPPORTED,
                    )
                    return@withLock
                }
                startLoop(opened, estimatorFor(profile.capability, gccPhat, geometry))
            }
        }
    }

    override fun setEnabled(enabled: Boolean) {
        if (this.enabled == enabled && running == enabled) return
        start(enabled)
    }

    override fun stop() {
        scope.launch {
            sessionMutex.withLock { stopLocked() }
        }
    }

    override suspend fun probe(): AudioInputProfile = sessionMutex.withLock {
        if (running) {
            return@withLock _profile.value ?: emptyProfile("방향 추정 녹음이 이미 진행 중입니다.")
        }
        val opened = openBest()
        val profile = profileOf(opened)
        opened?.release()
        _profile.value = profile
        _capability.value = profile.capability
        Log.i(TAG, profile.report)
        profile
    }

    private fun startLoop(opened: OpenedCapture, estimator: AudioDirectionEstimator) {
        running = true
        record = opened.record
        _note.value = if (geometry.geometryTrusted) {
            "다채널 입력으로 GCC-PHAT를 계산합니다."
        } else {
            "GCC-PHAT를 계산하지만 마이크 간격 ${geometry.micDistanceMeters}m는 가정값입니다. 방위각은 참고값입니다."
        }
        worker = Thread({
            val channelCount = opened.channelCount
            val rings = List(channelCount) { ChannelRing(opened.sampleRate) }
            val hop = (opened.sampleRate / 8).coerceAtLeast(256)
            var sinceProcess = 0
            var readErrors = 0
            var duplicateChecks = 0
            try {
                opened.record.startRecording()
                val buffer = ShortArray(min(opened.record.bufferSizeInFrames, 2048) * channelCount)
                while (running) {
                    val read = opened.record.read(buffer, 0, buffer.size)
                    if (read < 0) {
                        readErrors += 1
                        if (readErrors >= 5) {
                            _note.value = "마이크 읽기에 실패해 방향 추정을 중지했습니다. 음성 인식은 유지합니다."
                            break
                        }
                        continue
                    }
                    readErrors = 0
                    val frames = read / channelCount
                    if (frames <= 0) continue
                    val channels = Array(channelCount) { FloatArray(frames) }
                    for (frame in 0 until frames) {
                        for (channel in 0 until channelCount) {
                            channels[channel][frame] = buffer[frame * channelCount + channel] / 32768f
                        }
                    }
                    channels.forEachIndexed { index, samples -> rings[index].append(samples) }
                    sinceProcess += frames
                    if (channelCount >= 2 && duplicateChecks < 4 &&
                        rings[opened.leftIndex].filled >= 2048 && rings[opened.rightIndex].filled >= 2048
                    ) {
                        val left = rings[opened.leftIndex].snapshot(2048)
                        val right = rings[opened.rightIndex].snapshot(2048)
                        val matched = if (left != null && right != null) {
                            ChannelIndependence.matchingSampleFraction(left, right)
                        } else {
                            null
                        }
                        if (left != null && right != null && matched != null) {
                            duplicateChecks += 1
                            Log.i(TAG, "채널 일치 비율=$matched")
                            if (ChannelIndependence.areIndependent(left, right) == false) {
                                _capability.value = DirectionCapability.UNSUPPORTED_DUPLICATE_CHANNELS
                                _note.value = "두 채널 샘플이 같아서 방향 추정을 할 수 없습니다."
                                _direction.value = AudioDirection.invalid(
                                    clock.elapsedRealtimeMs(),
                                    EstimationMethod.UNSUPPORTED,
                                )
                                break
                            }
                        }
                    }
                    if (channelCount < 2 || sinceProcess < hop) continue
                    sinceProcess = 0
                    val window = listOf(rings[opened.leftIndex], rings[opened.rightIndex]).map { it.snapshot(2048) }
                    if (window.any { it == null }) continue
                    val estimated = estimator.estimate(
                        channels = window.filterNotNull(),
                        sampleRate = opened.sampleRate,
                        timestampMs = clock.elapsedRealtimeMs(),
                    )
                    _direction.value = smoother.smooth(estimated)
                }
            } catch (error: Exception) {
                Log.e(TAG, "오디오 루프가 중단되었습니다.", error)
                _note.value = "오디오 수집 중 오류가 발생해 방향 추정을 중지했습니다."
            } finally {
                running = false
                releaseRecord(opened.record)
                if (record === opened.record) record = null
            }
        }, "ar-audio-direction")
        worker?.start()
    }

    private fun stopLocked() {
        running = false
        try {
            record?.stop()
        } catch (error: Exception) {
            Log.w(TAG, "AudioRecord 중지에 실패했습니다.", error)
        }
        worker?.join(1_000)
        releaseRecord(record)
        record = null
        worker = null
        smoother.reset()
    }

    private fun openBest(): OpenedCapture? {
        val builtin = builtinMic()
        val sources = listOf(
            MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED",
            MediaRecorder.AudioSource.CAMCORDER to "CAMCORDER",
            MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_RECOGNITION",
            MediaRecorder.AudioSource.MIC to "MIC",
        )
        var monoFallback: OpenedCapture? = null
        var duplicateStereo: OpenedCapture? = null
        val positionMasks = listOf(48_000 to null, 16_000 to builtin)
        for ((source, sourceName) in sources) {
            for ((sampleRate, device) in positionMasks) {
                val opened = tryOpen(
                    source = source,
                    sourceName = sourceName,
                    sampleRate = sampleRate,
                    channelMask = AudioFormat.CHANNEL_IN_STEREO,
                    channelIndexMask = null,
                    device = device,
                )
                when (classify(opened)) {
                    CaptureClass.READY, CaptureClass.SILENCE -> {
                        duplicateStereo?.release()
                        monoFallback?.release()
                        return opened
                    }
                    CaptureClass.MONO -> if (monoFallback == null) monoFallback = opened else opened?.release()
                    CaptureClass.DUPLICATE -> if (duplicateStereo == null) duplicateStereo = opened else opened?.release()
                    CaptureClass.EMPTY -> Unit
                }
            }
        }
        for ((source, sourceName) in sources.take(2)) {
            for (indexMask in intArrayOf(0x3, 0xF)) {
                val opened = tryOpen(
                    source = source,
                    sourceName = "$sourceName#${indexMask.toString(16)}",
                    sampleRate = 48_000,
                    channelMask = null,
                    channelIndexMask = indexMask,
                    device = builtin,
                )
                when (classify(opened)) {
                    CaptureClass.READY, CaptureClass.SILENCE -> {
                        duplicateStereo?.release()
                        monoFallback?.release()
                        return opened
                    }
                    CaptureClass.DUPLICATE -> if (duplicateStereo == null) duplicateStereo = opened else opened?.release()
                    CaptureClass.MONO -> if (monoFallback == null) monoFallback = opened else opened?.release()
                    CaptureClass.EMPTY -> Unit
                }
            }
        }
        if (duplicateStereo != null) {
            monoFallback?.release()
            return duplicateStereo
        }
        return monoFallback
    }

    private enum class CaptureClass {
        EMPTY,
        READY,
        MONO,
        SILENCE,
        DUPLICATE,
    }

    private fun classify(opened: OpenedCapture?): CaptureClass {
        if (opened == null) return CaptureClass.EMPTY
        if (opened.channelCount < 2) return CaptureClass.MONO
        return when (opened.channelsIndependent) {
            true -> CaptureClass.READY
            null -> CaptureClass.SILENCE
            false -> CaptureClass.DUPLICATE
        }
    }

    private fun builtinMic(): AudioDeviceInfo? {
        val manager = context.getSystemService(AudioManager::class.java) ?: return null
        return manager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
    }

    private fun tryOpen(
        source: Int,
        sourceName: String,
        sampleRate: Int,
        channelMask: Int?,
        channelIndexMask: Int?,
        device: AudioDeviceInfo?,
    ): OpenedCapture? {
        val bufferMask = channelMask ?: AudioFormat.CHANNEL_IN_STEREO
        val minBuffer = AudioRecord.getMinBufferSize(sampleRate, bufferMask, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return null
        val channelGuess = channelIndexMask?.let { Integer.bitCount(it) } ?: 2
        val candidate = try {
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
            if (channelIndexMask != null) {
                format.setChannelIndexMask(channelIndexMask)
            } else if (channelMask != null) {
                format.setChannelMask(channelMask)
            }
            val record = AudioRecord.Builder()
                .setAudioSource(source)
                .setAudioFormat(format.build())
                .setBufferSizeInBytes(minBuffer * channelGuess.coerceAtLeast(2))
                .build()
            if (device != null && !record.setPreferredDevice(device)) {
                Log.i(TAG, "$sourceName 에서 내장 마이크 지정이 거절되었습니다.")
            }
            record
        } catch (error: Exception) {
            Log.w(TAG, "$sourceName ${sampleRate}Hz 를 열 수 없습니다.", error)
            return null
        }
        if (candidate.state != AudioRecord.STATE_INITIALIZED) {
            candidate.release()
            return null
        }
        var independent: Boolean? = null
        var leftIndex = 0
        var rightIndex = 1
        var matchFraction: Double? = null
        try {
            candidate.startRecording()
            val channels = readChannels(candidate, candidate.channelCount, sampleRate)
            if (channels != null && channels.size >= 2) {
                val pair = selectPair(channels)
                leftIndex = pair.first
                rightIndex = pair.second
                matchFraction = pair.third
                independent = matchFraction?.let { it < 0.98 } ?: null
            }
        } catch (error: Exception) {
            Log.w(TAG, "$sourceName 입력을 읽지 못했습니다.", error)
            candidate.release()
            return null
        } finally {
            try {
                candidate.stop()
            } catch (_: Exception) {
            }
        }
        Log.i(
            TAG,
            "$sourceName ${sampleRate}Hz channels=${candidate.channelCount} pair=$leftIndex,$rightIndex match=$matchFraction",
        )
        return OpenedCapture(
            record = candidate,
            sampleRate = sampleRate,
            channelCount = candidate.channelCount,
            sourceName = sourceName,
            channelsIndependent = independent,
            leftIndex = leftIndex,
            rightIndex = rightIndex.coerceAtMost((candidate.channelCount - 1).coerceAtLeast(0)),
        )
    }

    private fun selectPair(channels: List<FloatArray>): Triple<Int, Int, Double?> {
        var bestLeft = 0
        var bestRight = 1
        var bestMatch = ChannelIndependence.matchingSampleFraction(channels[0], channels[1])
        for (left in channels.indices) {
            for (right in left + 1 until channels.size) {
                val match = ChannelIndependence.matchingSampleFraction(channels[left], channels[right]) ?: continue
                val current = bestMatch
                if (current == null || match < current) {
                    bestMatch = match
                    bestLeft = left
                    bestRight = right
                }
            }
        }
        return Triple(bestLeft, bestRight, bestMatch)
    }

    private fun readChannels(record: AudioRecord, channelCount: Int, sampleRate: Int): List<FloatArray>? {
        if (channelCount <= 0) return null
        val frames = (sampleRate / 5).coerceAtLeast(256)
        val buffer = ShortArray(frames * channelCount)
        val read = record.read(buffer, 0, buffer.size)
        if (read < channelCount * 32) return null
        val usableFrames = read / channelCount
        return List(channelCount) { channel ->
            FloatArray(usableFrames) { frame -> buffer[frame * channelCount + channel] / 32768f }
        }
    }

    private fun profileOf(opened: OpenedCapture?): AudioInputProfile {
        val devices = listInputDevices()
        val capability = DirectionCapabilityDecider.decide(
            openSucceeded = opened != null,
            channelCount = opened?.channelCount ?: 0,
            channelsIndependent = opened?.channelsIndependent,
        )
        val report = buildString {
            appendLine("오디오 입력 장치 ${devices.size}개")
            devices.forEach { device ->
                appendLine(
                    "id=${device.id} type=${device.typeName} channels=${device.channelCounts} rates=${device.sampleRates}",
                )
            }
            if (opened == null) {
                append("AudioRecord를 열지 못했습니다.")
            } else {
                append(
                    "선택 source=${opened.sourceName} rate=${opened.sampleRate} channels=${opened.channelCount} " +
                        "independent=${opened.channelsIndependent} capability=$capability",
                )
            }
        }
        return AudioInputProfile(
            devices = devices,
            selectedSource = opened?.sourceName ?: "NONE",
            sampleRate = opened?.sampleRate ?: 0,
            channelCount = opened?.channelCount ?: 0,
            capability = capability,
            channelsIndependent = opened?.channelsIndependent,
            report = report,
        )
    }

    private fun listInputDevices(): List<AudioDeviceSnapshot> {
        val manager = context.getSystemService(AudioManager::class.java) ?: return emptyList()
        return manager.getDevices(AudioManager.GET_DEVICES_INPUTS).map { device ->
            AudioDeviceSnapshot(
                id = device.id,
                typeName = deviceTypeName(device.type),
                channelCounts = device.channelCounts.toList(),
                sampleRates = device.sampleRates.toList(),
            )
        }
    }

    private fun emptyProfile(message: String) = AudioInputProfile(
        devices = emptyList(),
        selectedSource = "NONE",
        sampleRate = 0,
        channelCount = 0,
        capability = DirectionCapability.UNKNOWN,
        channelsIndependent = null,
        report = message,
    )

    private fun unsupportedNote(capability: DirectionCapability): String = when (capability) {
        DirectionCapability.UNSUPPORTED_SINGLE_CHANNEL ->
            "S25처럼 마이크가 여러 개여도 Android는 앱에 합쳐진 1채널만 줍니다. 분리된 녹음이 없어 GCC-PHAT 방향 추정은 할 수 없습니다. 얼굴 검출과 일반 자막은 계속됩니다."
        DirectionCapability.UNSUPPORTED_DUPLICATE_CHANNELS ->
            "복수 채널이 같은 신호로 들어와 방향 추정을 사용할 수 없습니다. 임의 방향은 만들지 않습니다."
        DirectionCapability.FAILED -> "마이크 입력을 열지 못했습니다."
        else -> "방향 추정을 사용할 수 없습니다."
    }

    private fun releaseRecord(target: AudioRecord?) {
        if (target == null) return
        try {
            if (target.recordingState == AudioRecord.RECORDSTATE_RECORDING) target.stop()
        } catch (_: Exception) {
        }
        try {
            target.release()
        } catch (_: Exception) {
        }
    }

    private fun deviceTypeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "BUILTIN_MIC"
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "BLUETOOTH_SCO"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "WIRED_HEADSET"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB_DEVICE"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB_HEADSET"
        AudioDeviceInfo.TYPE_TELEPHONY -> "TELEPHONY"
        AudioDeviceInfo.TYPE_FM_TUNER -> "FM_TUNER"
        else -> "TYPE_$type"
    }

    private class OpenedCapture(
        val record: AudioRecord,
        val sampleRate: Int,
        val channelCount: Int,
        val sourceName: String,
        val channelsIndependent: Boolean?,
        val leftIndex: Int,
        val rightIndex: Int,
    ) {
        fun release() {
            try {
                record.release()
            } catch (_: Exception) {
            }
        }
    }

    private class ChannelRing(capacity: Int) {
        private val data = FloatArray(capacity.coerceAtLeast(1))
        private var write = 0
        var filled = 0
            private set

        fun append(samples: FloatArray) {
            for (sample in samples) {
                data[write] = sample
                write = (write + 1) % data.size
                if (filled < data.size) filled += 1
            }
        }

        fun snapshot(length: Int): FloatArray? {
            if (filled < length || length > data.size) return null
            val output = FloatArray(length)
            val start = (write - length + data.size) % data.size
            for (index in 0 until length) {
                output[index] = data[(start + index) % data.size]
            }
            return output
        }
    }

    private companion object {
        const val TAG = "ArHearingAudio"
    }
}
