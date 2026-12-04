package com.example.augmented_reality.presentation.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.augmented_reality.domain.model.AudioInputProfile
import com.example.augmented_reality.domain.model.DirectionCapability
import com.example.augmented_reality.domain.repository.AudioDirectionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val audio: AudioDirectionRepository,
) : ViewModel() {
    private val _profile = MutableStateFlow<AudioInputProfile?>(null)
    private val _probing = MutableStateFlow(false)
    val profile: StateFlow<AudioInputProfile?> = _profile
    val probing: StateFlow<Boolean> = _probing

    fun probe() {
        if (_probing.value) return
        viewModelScope.launch {
            _probing.value = true
            _profile.value = audio.probe()
            _probing.value = false
        }
    }

    fun capabilityLabel(capability: DirectionCapability?): String = when (capability) {
        DirectionCapability.SUPPORTED_MULTI_CHANNEL -> "GCC-PHAT용 다채널 입력 가능. 마이크 간격은 가정값입니다."
        DirectionCapability.UNSUPPORTED_SINGLE_CHANNEL ->
            "GCC-PHAT용 분리 채널은 없습니다. 화자 자막은 입 움직임으로 동작합니다."
        DirectionCapability.UNSUPPORTED_DUPLICATE_CHANNELS ->
            "채널이 분리되지 않아 GCC-PHAT는 꺼집니다. 화자 자막은 입 움직임으로 동작합니다."
        DirectionCapability.FAILED -> "마이크를 열지 못했습니다."
        DirectionCapability.UNKNOWN, null -> "아직 확인하지 않았습니다."
    }
}
