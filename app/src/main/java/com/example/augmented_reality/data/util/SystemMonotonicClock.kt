package com.example.augmented_reality.data.util

import android.os.SystemClock
import com.example.augmented_reality.core.util.MonotonicClock
import javax.inject.Inject

class SystemMonotonicClock @Inject constructor() : MonotonicClock {
    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
}
