package com.example.augmented_reality.domain.repository

import com.example.augmented_reality.domain.model.AppSettings
import com.example.augmented_reality.domain.model.AudioDirection
import com.example.augmented_reality.domain.model.AudioInputProfile
import com.example.augmented_reality.domain.model.DirectionCapability
import com.example.augmented_reality.domain.model.FaceTrack
import com.example.augmented_reality.domain.model.FrameStats
import com.example.augmented_reality.domain.model.RecognitionStatus
import com.example.augmented_reality.domain.model.SpeechSegment
import com.example.augmented_reality.domain.model.TimedMouthSample
import com.example.augmented_reality.domain.model.VoiceActivity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

interface FaceRepository {
    val tracks: StateFlow<List<FaceTrack>>
    val frameStats: StateFlow<FrameStats>
    fun reset()
    fun recentMouth(sinceMs: Long): List<TimedMouthSample>
}

interface SpeechRecognitionRepository {
    val segment: StateFlow<SpeechSegment?>
    val status: StateFlow<RecognitionStatus>
    val voice: StateFlow<VoiceActivity>
    fun start(languageTag: String)
    fun startUtterance(languageTag: String)
    fun stop()
    fun updateLanguage(languageTag: String)
    fun retry()
    fun cutUtterance()
    fun setPcmListener(listener: ((ByteArray, Long) -> Unit)?) {}
}

interface AudioDirectionRepository {
    val direction: StateFlow<AudioDirection>
    val capability: StateFlow<DirectionCapability>
    val profile: StateFlow<AudioInputProfile?>
    val note: StateFlow<String>
    fun start(enabled: Boolean)
    fun setEnabled(enabled: Boolean)
    fun stop()
    suspend fun probe(): AudioInputProfile
}

interface SettingsRepository {
    val settings: Flow<AppSettings>
    suspend fun update(transform: (AppSettings) -> AppSettings)
}
