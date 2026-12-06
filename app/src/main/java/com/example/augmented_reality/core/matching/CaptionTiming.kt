package com.example.augmented_reality.core.matching

/**
 * Galaxy S25에서 맞출 초기값이다. 측정으로 확정한 최적값이 아니다.
 * 실시간 gRPC 명세에는 화자 분할 필드가 없으므로, 얼굴 수와 무음 간격만 여기서 둔다.
 */
data class CaptionTiming(
    val maxFaces: Int = 2,
    val lipWindowMs: Long = 350L,
    val switchHoldMs: Long = 200L,
    val preRollMs: Long = 300L,
    val speechEndMs: Long = 200L,
    val ownerSliceMs: Long = 400L,
    val lipArchiveMs: Long = 10_000L,
    val captionHoldMs: Long = 5_000L,
    val faceLostHoldMs: Long = 1_000L,
    val minMotion: Float = 0.04f,
    val minQuality: Float = 0.2f,
    val minMappingConfidence: Float = 0.7f,
    val minMappingEvidence: Int = 2,
    val mismatchBeforeReverify: Int = 3,
    val enrollmentSpeakMs: Long = 35_000L,
)
