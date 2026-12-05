package com.example.augmented_reality.core.matching

import com.example.augmented_reality.domain.model.MatchingStatus
import com.example.augmented_reality.domain.model.SpeakerMatch
import kotlin.math.abs

data class KnownPerson(
    val id: Long,
    val name: String,
    val trackId: Long,
    val aspect: Float,
    val mouthRatio: Float,
    val pitchHz: Float,
    val mfcc: List<Float> = emptyList(),
    val embeddings: Map<String, List<Float>> = emptyMap(),
)

data class LiveFace(
    val trackId: Long,
    val aspect: Float,
    val mouthRatio: Float,
    val mouthMotion: Float,
    val sustained: Boolean,
)

data class SpeakerDecision(
    val personId: Long? = null,
    val trackId: Long? = null,
    val overlap: Boolean = false,
    val changed: Boolean = false,
    val previousTrackId: Long? = null,
    val score: Float = 0f,
    val namesByTrack: Map<Long, String> = emptyMap(),
    val faceDistance: Float = -1f,
    val liveAspect: Float = 0f,
    val liveMouth: Float = 0f,
    val livePitchHz: Float = 0f,
)

class KnownSpeakerGate(
    private val holdMs: Long = 200L,
) {
    private var lockedPerson: Long? = null
    private var lockedTrack: Long? = null
    private var pendingPerson: Long? = null
    private var pendingSince = 0L

    fun reset() {
        lockedPerson = null
        lockedTrack = null
        pendingPerson = null
        pendingSince = 0L
    }

    fun update(
        people: List<KnownPerson>,
        faces: List<LiveFace>,
        pitchHz: Float?,
        now: Long,
        voicePersonId: Long? = null,
        voiceRejected: Boolean = false,
    ): SpeakerDecision {
        if (faces.isEmpty() || people.isEmpty()) return SpeakerDecision()
        if (voiceRejected) return SpeakerDecision()
        if (people.size == 1) return matchSolo(people.first(), faces, pitchHz, voicePersonId)
        val assignment = assign(people, faces)
        val names = assignment.mapNotNull { (personId, face) ->
            val name = people.firstOrNull { it.id == personId }?.name ?: return@mapNotNull null
            face.trackId to name
        }.toMap()
        val scored = people.mapNotNull { person ->
            val face = assignment[person.id] ?: return@mapNotNull null
            val mouth = mouthScore(face)
            val voice = voiceScore(person.pitchHz, pitchHz)
            val score = if (voice != null) 0.58f * voice + 0.42f * mouth else mouth
            Scored(person, face, score, mouth, voice)
        }
        val talking = scored
            .filter { it.face.mouthMotion >= 0.05f }
            .sortedByDescending { it.face.mouthMotion }
        val loudest = talking.firstOrNull()
        val quieter = talking.getOrNull(1)
        val bothTalking = loudest != null && quieter != null &&
            loudest.face.sustained && quieter.face.sustained &&
            quieter.face.mouthMotion >= 0.12f &&
            quieter.face.mouthMotion >= loudest.face.mouthMotion * 0.92f
        val pitchPick = clearPitchPick(talking)
        val voicedFace = voicePersonId?.let { assignment[it] }
        if (bothTalking && pitchPick == null && voicedFace == null) {
            pendingPerson = null
            return SpeakerDecision(
                overlap = true,
                previousTrackId = lockedTrack,
                score = loudest.score,
                namesByTrack = names,
            )
        }
        val winner = when {
            bothTalking && voicedFace != null -> scored.firstOrNull { it.person.id == voicePersonId }
            bothTalking && pitchPick != null -> pitchPick
            else -> loudest
        }
        if (winner == null) {
            val lockedFace = lockedPerson?.let { assignment[it] }
            if (lockedFace != null && lockedFace.mouthMotion >= 0.05f) {
                return current(0.4f, names)
            }
            lockedPerson = null
            lockedTrack = null
            pendingPerson = null
            return SpeakerDecision(namesByTrack = names)
        }
        val lockedFaceMotion = lockedPerson?.let { assignment[it] }?.mouthMotion ?: 0f
        val lockedIsQuiet = lockedPerson != winner.person.id && lockedFaceMotion < 0.05f
        if (lockedPerson == null || lockedPerson == winner.person.id) {
            lockedPerson = winner.person.id
            lockedTrack = winner.face.trackId
            pendingPerson = null
            return current(winner.score.coerceAtLeast(0.55f), names)
        }
        if (!lockedIsQuiet && pendingPerson != winner.person.id) {
            pendingPerson = winner.person.id
            pendingSince = now
            return current(winner.score, names)
        }
        if (!lockedIsQuiet && now - pendingSince < holdMs) return current(winner.score, names)
        val previousTrack = lockedTrack
        lockedPerson = winner.person.id
        lockedTrack = winner.face.trackId
        pendingPerson = null
        return SpeakerDecision(
            personId = lockedPerson,
            trackId = lockedTrack,
            changed = previousTrack != null,
            previousTrackId = previousTrack,
            score = winner.score.coerceAtLeast(0.55f),
            namesByTrack = names,
        )
    }

    private fun matchSolo(
        person: KnownPerson,
        faces: List<LiveFace>,
        pitchHz: Float?,
        voicePersonId: Long?,
    ): SpeakerDecision {
        val closest = faces.minBy { signatureDistance(person, it) }
        val distance = signatureDistance(person, closest)
        val pitch = voiceScore(person.pitchHz, pitchHz)
        val faceOk = distance <= SOLO_FACE_DISTANCE
        val voiceOk = voicePersonId == person.id || (pitch != null && pitch >= 0.62f)
        val faceScore = (1f - distance / 2.4f).coerceIn(0f, 1f)
        val score = when {
            voiceOk && faceOk -> (0.55f * (pitch ?: 0.8f) + 0.45f * faceScore).coerceAtLeast(0.72f)
            voiceOk -> (pitch ?: 0.7f).coerceAtLeast(0.62f)
            faceOk -> faceScore.coerceAtLeast(0.62f)
            else -> faceScore
        }
        val accepted = faceOk || voiceOk
        if (accepted) {
            lockedPerson = person.id
            lockedTrack = closest.trackId
        } else {
            lockedPerson = null
            lockedTrack = null
        }
        return SpeakerDecision(
            personId = if (accepted) person.id else null,
            trackId = if (accepted) closest.trackId else null,
            score = score,
            namesByTrack = if (accepted) mapOf(closest.trackId to person.name) else emptyMap(),
            faceDistance = distance,
            liveAspect = closest.aspect,
            liveMouth = closest.mouthRatio,
            livePitchHz = pitchHz ?: 0f,
        )
    }

    private fun current(score: Float, names: Map<Long, String>) = SpeakerDecision(
        personId = lockedPerson,
        trackId = lockedTrack,
        score = score,
        namesByTrack = names,
    )

    private fun clearPitchPick(talking: List<Scored>): Scored? {
        if (talking.size < 2) return null
        if (talking.any { it.voice == null }) return null
        val ordered = talking.sortedByDescending { it.voice }
        val best = ordered[0]
        val second = ordered[1]
        val bestVoice = best.voice ?: return null
        val secondVoice = second.voice ?: return null
        if (bestVoice < 0.62f || bestVoice - secondVoice < 0.28f) return null
        return best
    }

    private fun mouthsOverlap(talking: List<Scored>): Boolean {
        if (talking.size < 2) return false
        val loudest = talking.maxOf { it.face.mouthMotion }
        val quietest = talking.minOf { it.face.mouthMotion }
        return quietest >= loudest * 0.72f
    }

    private data class Scored(
        val person: KnownPerson,
        val face: LiveFace,
        val score: Float,
        val mouth: Float,
        val voice: Float?,
    )

    private companion object {
        const val SOLO_FACE_DISTANCE = 1.8f
    }
}

fun enrolledMatch(
    speechId: Long,
    decision: SpeakerDecision,
    handoffTrackId: Long?,
    now: Long,
): SpeakerMatch {
    val track = handoffTrackId ?: if (decision.overlap) null else decision.trackId
    val status = when {
        track != null -> MatchingStatus.MATCHED
        decision.overlap -> MatchingStatus.AMBIGUOUS
        else -> MatchingStatus.LOW_CONFIDENCE
    }
    return SpeakerMatch(
        speechId = speechId,
        trackId = track,
        matchingConfidence = decision.score,
        matchingTimestamp = now,
        matchingStatus = status,
    )
}

internal fun assign(people: List<KnownPerson>, faces: List<LiveFace>): Map<Long, LiveFace> {
    val fixed = HashMap<Long, LiveFace>()
    val usedFaces = HashSet<Long>()
    val remainingPeople = ArrayList<KnownPerson>()
    for (person in people) {
        val hit = faces.firstOrNull { it.trackId == person.trackId && person.trackId >= 0 && it.trackId !in usedFaces }
        if (hit != null) {
            fixed[person.id] = hit
            usedFaces += hit.trackId
        } else {
            remainingPeople += person
        }
    }
    val remainingFaces = faces.filter { it.trackId !in usedFaces }
    if (remainingPeople.isEmpty() || remainingFaces.isEmpty()) return fixed
    var bestScore = Float.POSITIVE_INFINITY
    var best = emptyList<Pair<KnownPerson, LiveFace>>()
    fun search(index: Int, used: BooleanArray, chosen: List<Pair<KnownPerson, LiveFace>>, cost: Float) {
        if (index == remainingPeople.size) {
            if (cost < bestScore) {
                bestScore = cost
                best = chosen
            }
            return
        }
        for (faceIndex in remainingFaces.indices) {
            if (used[faceIndex]) continue
            val distance = signatureDistance(remainingPeople[index], remainingFaces[faceIndex])
            if (distance > 2.4f) continue
            used[faceIndex] = true
            search(
                index + 1,
                used,
                chosen + (remainingPeople[index] to remainingFaces[faceIndex]),
                cost + distance,
            )
            used[faceIndex] = false
        }
    }
    search(0, BooleanArray(remainingFaces.size), emptyList(), 0f)
    best.forEach { (person, face) -> fixed[person.id] = face }
    return fixed
}

internal fun signatureDistance(person: KnownPerson, face: LiveFace): Float {
    val aspect = abs(person.aspect - face.aspect) / 0.12f
    val mouth = abs(person.mouthRatio - face.mouthRatio) / 0.08f
    return aspect + mouth
}

private fun mouthScore(face: LiveFace): Float {
    val scaled = (face.mouthMotion / 0.16f).coerceIn(0f, 1f)
    return if (face.sustained && face.mouthMotion >= 0.08f) scaled.coerceAtLeast(0.55f) else scaled * 0.25f
}

private fun voiceScore(profileHz: Float, liveHz: Float?): Float? {
    if (liveHz == null || profileHz < 70f || liveHz < 70f) return null
    val relative = abs(liveHz - profileHz) / profileHz
    return (1f - (relative - 0.06f) / 0.22f).coerceIn(0f, 1f)
}
