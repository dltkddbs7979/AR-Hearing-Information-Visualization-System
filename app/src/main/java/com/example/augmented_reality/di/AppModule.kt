package com.example.augmented_reality.di

import com.example.augmented_reality.core.audio.GccPhatEstimator
import com.example.augmented_reality.core.audio.MicGeometryConfig
import com.example.augmented_reality.core.util.MonotonicClock
import com.example.augmented_reality.data.audio.AudioDirectionRepositoryImpl
import com.example.augmented_reality.data.camera.FaceRepositoryImpl
import com.example.augmented_reality.data.recognition.SpeechRecognitionRepositoryImpl
import com.example.augmented_reality.data.repository.SettingsRepositoryImpl
import com.example.augmented_reality.data.util.SystemMonotonicClock
import com.example.augmented_reality.domain.model.ActiveSpeakerConfig
import com.example.augmented_reality.domain.model.MatchingWeights
import com.example.augmented_reality.domain.repository.AudioDirectionRepository
import com.example.augmented_reality.domain.repository.FaceRepository
import com.example.augmented_reality.domain.repository.SettingsRepository
import com.example.augmented_reality.domain.repository.SpeechRecognitionRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    fun provideClock(clock: SystemMonotonicClock): MonotonicClock = clock

    @Provides
    @Singleton
    fun provideWeights(): MatchingWeights = MatchingWeights()

    @Provides
    @Singleton
    fun provideActiveSpeakerConfig(): ActiveSpeakerConfig = ActiveSpeakerConfig()

    @Provides
    @Singleton
    fun provideMicGeometry(): MicGeometryConfig = MicGeometryConfig()

    @Provides
    @Singleton
    fun provideGccPhat(): GccPhatEstimator = GccPhatEstimator()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds
    @Singleton
    abstract fun bindFaces(impl: FaceRepositoryImpl): FaceRepository

    @Binds
    @Singleton
    abstract fun bindSpeech(impl: SpeechRecognitionRepositoryImpl): SpeechRecognitionRepository

    @Binds
    @Singleton
    abstract fun bindAudio(impl: AudioDirectionRepositoryImpl): AudioDirectionRepository

    @Binds
    @Singleton
    abstract fun bindSettings(impl: SettingsRepositoryImpl): SettingsRepository
}
