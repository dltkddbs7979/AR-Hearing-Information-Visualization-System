package com.example.augmented_reality.presentation.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.augmented_reality.core.matching.SpeakerJudgeMode
import com.example.augmented_reality.domain.model.AppSettings
import com.example.augmented_reality.domain.model.SubtitleMode
import com.example.augmented_reality.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    val settings = settingsRepository.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AppSettings(),
    )

    fun setMode(mode: SubtitleMode) = update { it.copy(subtitleMode = mode) }

    fun setFontSize(size: Float) = update { it.copy(fontSizeSp = size) }

    fun setAlpha(alpha: Float) = update { it.copy(backgroundAlpha = alpha) }

    fun setLanguage(languageTag: String) = update { it.copy(languageTag = languageTag) }

    fun setDirectionEnabled(enabled: Boolean) = update { it.copy(directionEstimationEnabled = enabled) }

    fun setDebug(enabled: Boolean) = update { it.copy(debugMode = enabled) }

    fun setStudyLog(enabled: Boolean) = update { it.copy(studyLogEnabled = enabled) }

    fun setCaptionHoldSeconds(seconds: Float) = update { it.copy(captionHoldMs = (seconds * 1_000f).toLong()) }

    fun setSpeakerJudge(mode: SpeakerJudgeMode) = update { it.copy(speakerJudge = mode) }

    private fun update(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsRepository.update(transform) }
    }
}
