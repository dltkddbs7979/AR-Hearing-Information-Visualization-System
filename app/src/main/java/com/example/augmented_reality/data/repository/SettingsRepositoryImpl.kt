package com.example.augmented_reality.data.repository

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.augmented_reality.core.matching.SpeakerJudgeMode
import com.example.augmented_reality.domain.model.AppSettings
import com.example.augmented_reality.domain.model.SubtitleMode
import com.example.augmented_reality.domain.repository.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "ar_hearing_settings")

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : SettingsRepository {
    override val settings: Flow<AppSettings> = context.settingsDataStore.data
        .map { prefs -> prefs.toSettings() }
        .catch { emit(AppSettings()) }

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.settingsDataStore.edit { prefs ->
            val updated = transform(prefs.toSettings())
            prefs[KEY_MODE] = updated.subtitleMode.name
            prefs[KEY_FONT] = updated.fontSizeSp.coerceIn(16f, 32f)
            prefs[KEY_ALPHA] = updated.backgroundAlpha.coerceIn(0.4f, 0.95f)
            prefs[KEY_LANGUAGE] = updated.languageTag
            prefs[KEY_DIRECTION] = updated.directionEstimationEnabled
            prefs[KEY_DEBUG] = updated.debugMode
            prefs[KEY_STUDY] = updated.studyLogEnabled
            prefs[KEY_HOLD] = updated.captionHoldMs.coerceIn(2_000L, 12_000L)
            prefs[KEY_JUDGE] = updated.speakerJudge.name
        }
    }

    private fun androidx.datastore.preferences.core.Preferences.toSettings(): AppSettings {
        val mode = when (this[KEY_MODE]) {
            SubtitleMode.GLOBAL.name -> SubtitleMode.GLOBAL
            else -> SubtitleMode.SPEAKER_ANCHORED
        }
        return AppSettings(
            subtitleMode = mode,
            fontSizeSp = this[KEY_FONT] ?: 20f,
            backgroundAlpha = this[KEY_ALPHA] ?: 0.78f,
            languageTag = this[KEY_LANGUAGE] ?: "ko-KR",
            directionEstimationEnabled = this[KEY_DIRECTION] ?: false,
            debugMode = this[KEY_DEBUG] ?: false,
            studyLogEnabled = this[KEY_STUDY] ?: false,
            captionHoldMs = this[KEY_HOLD] ?: 6_000L,
            speakerJudge = when (this[KEY_JUDGE]) {
                SpeakerJudgeMode.LIP.name -> SpeakerJudgeMode.LIP
                SpeakerJudgeMode.VOICE.name -> SpeakerJudgeMode.VOICE
                else -> SpeakerJudgeMode.FUSION
            },
        )
    }

    private companion object {
        val KEY_MODE = stringPreferencesKey("subtitle_mode")
        val KEY_FONT = floatPreferencesKey("font_size")
        val KEY_ALPHA = floatPreferencesKey("background_alpha")
        val KEY_LANGUAGE = stringPreferencesKey("language")
        val KEY_DIRECTION = booleanPreferencesKey("direction_enabled")
        val KEY_DEBUG = booleanPreferencesKey("debug_mode")
        val KEY_STUDY = booleanPreferencesKey("study_log")
        val KEY_HOLD = longPreferencesKey("caption_hold_ms")
        val KEY_JUDGE = stringPreferencesKey("speaker_judge")
    }
}
