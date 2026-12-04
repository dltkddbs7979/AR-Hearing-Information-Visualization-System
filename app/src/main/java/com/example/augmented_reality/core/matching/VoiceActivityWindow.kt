package com.example.augmented_reality.core.matching

import com.example.augmented_reality.domain.model.VoiceInterval

data class VoiceWindowSnapshot(
    val intervals: List<VoiceInterval>,
    val observed: Boolean,
)

class VoiceActivityWindow(
    private val horizonMs: Long = 4_000L,
) {
    private val closed = ArrayDeque<VoiceInterval>()
    private var openStart: Long? = null
    private var observed = false

    fun clear() {
        closed.clear()
        openStart = null
        observed = false
    }

    fun onVoice(active: Boolean, timestamp: Long) {
        observed = true
        trim(timestamp)
        if (active) {
            if (openStart == null) openStart = timestamp
        } else if (openStart != null) {
            val start = openStart!!
            if (timestamp > start) closed.addLast(VoiceInterval(start, timestamp))
            openStart = null
        }
    }

    fun snapshot(now: Long): VoiceWindowSnapshot {
        trim(now)
        val open = openStart?.let { start ->
            if (now > start) VoiceInterval(start, now) else null
        }
        return VoiceWindowSnapshot(closed.toList() + listOfNotNull(open), observed)
    }

    private fun trim(now: Long) {
        val cutoff = now - horizonMs
        while (closed.isNotEmpty() && closed.first().endMs < cutoff) {
            closed.removeFirst()
        }
    }
}
