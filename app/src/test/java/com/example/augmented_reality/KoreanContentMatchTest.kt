package com.example.augmented_reality

import com.example.augmented_reality.core.vision.KoreanContentMatch
import com.example.augmented_reality.core.vision.ClipWindow
import org.junit.Assert.*
import org.junit.Test

class KoreanContentMatchTest {
    private val labels=listOf("안녕하세요", "반갑습니다", "감사합니다")
    @Test fun unsupportedIsNeverVerified() {
        assertNull(KoreanContentMatch.labelIndex("내일 수업 몇 시야?",labels))
        assertEquals(0,KoreanContentMatch.labelIndex("안녕 하세요!",labels))
    }
    @Test fun requiresActualModelEvidenceForEveryCandidate() {
        val a=KoreanContentMatch.prediction(1,floatArrayOf(6f,0f,0f),labels,0)!!
        val b=KoreanContentMatch.prediction(2,floatArrayOf(0f,6f,0f),labels,0)!!
        assertEquals(1L,KoreanContentMatch.choose(listOf(a,b),setOf(1L,2L))?.id)
        assertNull(KoreanContentMatch.choose(listOf(a),setOf(1L,2L)))
        assertNull(KoreanContentMatch.choose(listOf(a,a.copy(id=2)),setOf(1L,2L)))
    }
    @Test fun missingVideoRejected() {
        val times=(0..30).map { 1000L+it*40L }
        assertEquals(30,ClipWindow.indices(times,1000,2200)?.size)
        assertNull(ClipWindow.indices(times.take(5),1000,2200))
    }
}
