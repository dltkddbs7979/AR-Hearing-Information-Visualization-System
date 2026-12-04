package com.example.augmented_reality.data.camera

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.example.augmented_reality.core.vision.ClipWindow
import com.example.augmented_reality.core.vision.KoreanContentMatch
import com.example.augmented_reality.domain.model.FaceTrack
import dagger.hilt.android.qualifiers.ApplicationContext
import java.nio.FloatBuffer
import java.util.ArrayDeque
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Optional 117-class Korean model. Separate from STT, no audio recording, no network. */
@Singleton
class KoreanLipVerifier @Inject constructor(@ApplicationContext private val context: Context) {
    companion object { private const val SIZE = 112; private const val FRAMES = 30; private const val AREA = SIZE*SIZE }
    private data class Frame(val time: Long, val rgb: ByteArray)
    data class Clip(val id: Long, val rgb: List<ByteArray>)
    data class Request(val text: String, val ids: Set<Long>, val clips: List<Clip>)
    data class Outcome(val match: KoreanContentMatch.Prediction?, val note: String, val elapsedMs: Long = 0)
    private val history = mutableMapOf<Long, ArrayDeque<Frame>>()
    private val lastCapture = mutableMapOf<Long, Long>()
    private val lock = Any()
    private val installed = runCatching { context.assets.list("")?.let { "korean117.onnx" in it && "korean117.labels.txt" in it } == true }.getOrDefault(false)
    @Volatile var enabled = true
    private val _status = MutableStateFlow(if(installed) "117문장 모델 준비됨 · 실험" else "한국어 모델 미설치 · 일반 자막")
    val status: StateFlow<String> = _status
    // Only accessed on the single inference worker (ViewModel owns scheduling).
    private var session: OrtSession? = null
    private var labels: List<String> = emptyList()
    private val env by lazy { OrtEnvironment.getEnvironment() }
    fun clear() = synchronized(lock) { history.clear(); lastCapture.clear() }
    fun capture(tracks: List<FaceTrack>, bitmap: Bitmap, now: Long) {
        if (!installed || !enabled) return
        val live = tracks.filter { it.isTracking && it.mouthBox != null }.take(5)
        val crops = mutableListOf<Pair<Long, Frame>>()
        for (track in live) {
            val b = track.mouthBox ?: continue
            if (now - (synchronized(lock) { lastCapture[track.trackId] } ?: 0L) < 32) continue
            val src = Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt())
            if (src.width() < 30 || src.height() < 30 || src.left < 0 || src.top < 0 || src.right > bitmap.width || src.bottom > bitmap.height) continue
            val out = Bitmap.createBitmap(SIZE,SIZE,Bitmap.Config.ARGB_8888)
            val rgb = try {
                Canvas(out).drawBitmap(bitmap,src,RectF(0f,0f,SIZE.toFloat(),SIZE.toFloat()),Paint(Paint.FILTER_BITMAP_FLAG))
                val pixels = IntArray(AREA); out.getPixels(pixels,0,SIZE,0,0,SIZE,SIZE)
                ByteArray(AREA*3).also { bytes ->
                    pixels.forEachIndexed { i, v -> bytes[i*3]=(v shr 16).toByte(); bytes[i*3+1]=(v shr 8).toByte(); bytes[i*3+2]=v.toByte() }
                }
            } finally { out.recycle() }
            crops.add(track.trackId to Frame(now,rgb))
        }
        synchronized(lock) {
            for ((id, frame) in crops) {
                lastCapture[id]=now
                val q=history.getOrPut(id){ArrayDeque()}; q.addLast(frame)
                while(q.size > 160) q.removeFirst()
            }
            history.values.forEach { q -> while(q.isNotEmpty() && now-q.first().time>5000) q.removeFirst() }
            history.entries.removeAll { it.value.isEmpty() }
            lastCapture.keys.retainAll(history.keys)
        }
    }
    /** Snapshot frame references quickly. Must be called only for the intended speech interval. */
    fun request(text: String, ids: Set<Long>, start: Long, end: Long): Request? {
        if (!installed || !enabled || ids.isEmpty() || ids.size > 2) return null
        return synchronized(lock) {
            val clips = ids.mapNotNull { id ->
                val q=history[id]?.toList() ?: return@mapNotNull null
                val indices=ClipWindow.indices(q.map{it.time},start,end,FRAMES) ?: return@mapNotNull null
                Clip(id,indices.map{q[it].rgb})
            }
            Request(text,ids,clips).takeIf { clips.size == ids.size }
        }
    }
    @Synchronized fun verify(request: Request): Outcome {
        val t0=android.os.SystemClock.elapsedRealtime()
        if (!installed || !enabled) return Outcome(null,"한국어 모델 미사용")
        return try {
            val model=session ?: run {
                labels=context.assets.open("korean117.labels.txt").bufferedReader().use { it.readLines().filter(String::isNotBlank) }
                require(labels.size==117 && labels.all { s -> s.any { it in '\uac00'..'\ud7a3' } }) { "라벨 형식 오류" }
                OrtSession.SessionOptions().use { opts ->
                    opts.setIntraOpNumThreads(2); opts.setInterOpNumThreads(1)
                    env.createSession(context.assets.open("korean117.onnx").use { it.readBytes() },opts)
                }.also { session=it }
            }
            val target=KoreanContentMatch.labelIndex(request.text, labels)
                ?: return Outcome(null,"지원하지 않는 문장 · 117문장 한정")
            val predictions=request.clips.mapNotNull { clip ->
                val arr=FloatArray(FRAMES*3*AREA)
                clip.rgb.forEachIndexed { t, bytes ->
                    for (i in 0 until AREA) for (c in 0..2) arr[(t*3+c)*AREA+i]=(bytes[i*3+c].toInt() and 255)/255f
                }
                OnnxTensor.createTensor(env,FloatBuffer.wrap(arr),longArrayOf(1,FRAMES.toLong(),3,SIZE.toLong(),SIZE.toLong())).use { input ->
                    model.run(mapOf(model.inputNames.single() to input)).use { output ->
                        val logits=(output[0].value as? Array<*>)?.firstOrNull() as? FloatArray ?: error("모델 출력 형식 오류")
                        KoreanContentMatch.prediction(clip.id,logits,labels,target)
                    }
                }
            }
            val selected=KoreanContentMatch.choose(predictions,request.ids)
            val ms=android.os.SystemClock.elapsedRealtime()-t0
            Outcome(selected, if(selected==null) "한국어 문장 일치 불충분 · 실험" else "117문장 모델 일치 #${selected.id} · 실험",ms)
        } catch (e: Exception) {
            _status.value="한국어 모델 실행 오류 · 일반 자막"
            Outcome(null,"한국어 모델 오류: ${e.javaClass.simpleName}",android.os.SystemClock.elapsedRealtime()-t0)
        } catch (e: LinkageError) {
            _status.value="한국어 모델 런타임 오류 · 일반 자막"
            Outcome(null,"ONNX 런타임 오류")
        }
    }
}
