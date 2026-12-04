package com.example.augmented_reality.core.vision

import com.example.augmented_reality.domain.model.*
import kotlin.math.abs
import kotlin.math.sqrt
import java.util.ArrayDeque

/** Lightweight audiovisual timing matcher. Not a lip-reading or phoneme model. */
class VisualSpeakerMatcher {
    private data class LipSample(val t: Long, val value: Float)
    private data class Previous(val t: Long, val feature: LipFeatures)
    private val previous = mutableMapOf<Long, Previous>()
    private val motion = mutableMapOf<Long, ArrayDeque<LipSample>>()
    private val cues = ArrayDeque<SpeechCue>()
    var lastScores: Map<Long, Float> = emptyMap(); private set
    var rmsUsed = false; private set
    fun clear() { previous.clear(); motion.clear(); cues.clear(); lastScores = emptyMap(); rmsUsed = false }
    fun onCue(cue: SpeechCue) {
        cues.addLast(cue)
        while (cues.isNotEmpty() && cue.timestamp-cues.first().timestamp > 30_000) cues.removeFirst()
    }
    fun onFaces(faces: List<FaceTrack>, now: Long) {
        val active = faces.filter { it.isTracking && it.lipFeatures != null }
        previous.keys.retainAll(active.map { it.trackId }.toSet())
        for (f in active) {
            val lip = f.lipFeatures ?: continue
            val old = previous.put(f.trackId, Previous(f.timestamp, lip)) ?: continue
            val dt = f.timestamp-old.t
            if (dt !in 25L..400L) continue
            val delta = (abs(lip.opening-old.feature.opening)*0.50f + abs(lip.shape-old.feature.shape)*0.20f + abs(lip.leftGap-old.feature.leftGap)*0.15f + abs(lip.rightGap-old.feature.rightGap)*0.15f) * (100f/dt)
            motion.getOrPut(f.trackId) { ArrayDeque() }.addLast(LipSample(f.timestamp, delta.coerceIn(0f,0.4f)))
        }
        motion.values.forEach { q -> while(q.isNotEmpty() && now-q.first().t > 30_000) q.removeFirst() }
        motion.entries.removeAll { it.value.isEmpty() }
    }
    fun match(speech: SpeechSegment, faces: List<FaceTrack>, enabled: Boolean, coordinateValid: Boolean, now: Long): SpeakerMatch {
        fun result(status: MatchingStatus, id: Long? = null, score: Float = 0f) = SpeakerMatch(speech.speechId,id,score,now,status)
        lastScores = emptyMap(); rmsUsed = false
        if (!enabled) return result(MatchingStatus.GLOBAL_MODE)
        if (!coordinateValid) return result(MatchingStatus.COORDINATE_INVALID)
        val visible = faces.filter { it.isTracking && it.lipFeatures != null && it.screenCenterX != null }
        if (visible.isEmpty()) return result(MatchingStatus.NO_FACE)
        val events = cues.filter { it.speechId == speech.speechId }
        val end = (events.lastOrNull { it.kind == SpeechCueKind.END }?.timestamp ?: speech.endTimestamp).coerceAtMost(now)
        val start = maxOf(speech.startTimestamp-180, end-6000)
        if (end-start < 320) return result(MatchingStatus.LOW_CONFIDENCE)
        val rms = events.filter { it.kind == SpeechCueKind.RMS && it.timestamp in start..end }
        val scores = mutableMapOf<Long,Float>()
        for (face in visible) {
            val samples = motion[face.trackId]?.filter { it.t in start..end }.orEmpty()
            if (samples.size < 3 || samples.last().t-samples.first().t < 220) continue
            val mean = samples.map { it.value }.average().toFloat()
            // Scale a sustained motion signal to a heuristic score, not a calibrated probability.
            val strength = (mean / 0.050f).coerceIn(0f,1f)
            val activity = samples.count { it.value > 0.014f }.toFloat()/samples.size
            val coverage = ((samples.last().t-samples.first().t).toFloat()/(end-start)).coerceIn(0f,1f)
            val visual = (0.68f*strength + 0.32f*activity) * (0.6f+0.4f*coverage)
            var correlation: Float? = null
            // Try small offsets for recognizer callback lag; require variable signals.
            for (lag in listOf(-200L,-100L,0L,100L,200L)) {
                val pairs = rms.mapNotNull { a -> samples.minByOrNull { abs(it.t-(a.timestamp+lag)) }?.takeIf { abs(it.t-(a.timestamp+lag)) <= 80 }?.let { a.rms to it.value } }
                if (pairs.size < 6) continue
                val c = pearson(pairs) ?: continue
                correlation = maxOf(correlation ?: -1f,c)
            }
            if (correlation != null) rmsUsed = true
            scores[face.trackId] = if (correlation == null) visual*0.84f else visual*(0.75f+0.25f*correlation.coerceIn(0f,1f))
        }
        lastScores = scores.toMap()
        val ranked = scores.entries.sortedByDescending { it.value }
        val best = ranked.firstOrNull() ?: return result(MatchingStatus.LOW_CONFIDENCE)
        if (best.value < 0.34f) return result(MatchingStatus.LOW_CONFIDENCE, score=best.value)
        if (ranked.size > 1 && best.value-ranked[1].value < 0.12f) return result(MatchingStatus.AMBIGUOUS, score=best.value)
        return result(MatchingStatus.MATCHED,best.key,best.value)
    }
    private fun pearson(pairs: List<Pair<Float,Float>>): Float? {
        val x = pairs.map { it.first }.average(); val y = pairs.map { it.second }.average()
        var xx = 0.0; var yy = 0.0; var xy = 0.0
        for ((a,b) in pairs) { val dx=a-x; val dy=b-y; xx+=dx*dx; yy+=dy*dy; xy+=dx*dy }
        if (xx/pairs.size < 0.05 || yy/pairs.size < 0.000005) return null
        return (xy/sqrt(xx*yy)).toFloat().coerceIn(-1f,1f)
    }
}
