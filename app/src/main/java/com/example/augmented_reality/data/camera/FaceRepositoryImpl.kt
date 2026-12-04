package com.example.augmented_reality.data.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.example.augmented_reality.core.util.MonotonicClock
import com.example.augmented_reality.core.vision.FaceTracker
import com.example.augmented_reality.domain.model.*
import com.example.augmented_reality.domain.repository.FaceRepository
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark
import kotlin.math.floor
import kotlin.math.ceil
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.hypot

@Singleton
class FaceRepositoryImpl @Inject constructor(
    private val clock: MonotonicClock,
    private val verifier: KoreanLipVerifier,
    @ApplicationContext private val context: Context,
) : FaceRepository {
    private val tracker = FaceTracker(maxTracks = 5)
    private val _tracks = MutableStateFlow<List<FaceTrack>>(emptyList())
    private val _frameStats = MutableStateFlow(FrameStats())
    override val tracks: StateFlow<List<FaceTrack>> = _tracks
    override val frameStats: StateFlow<FrameStats> = _frameStats
    @Volatile private var mirrored = false
    @Volatile private var acceptingFrames = true
    private var worker: ExecutorService? = null
    // Each analyzer owns its model. Close it on its own worker, after queued frames.
    private var analyzer: FaceAnalyzer? = null
    private var windowStart = 0L
    private var frames = 0
    private var fps = 0f
    @Synchronized fun executor(): ExecutorService = worker ?: Executors.newSingleThreadExecutor().also { worker = it }
    @Synchronized fun createAnalyzer(): ImageAnalysis.Analyzer {
        val old = analyzer
        if (old != null) executor().execute { old.close() }
        return FaceAnalyzer().also { analyzer = it }
    }
    fun setMirrored(value: Boolean) { mirrored = value }
    @Synchronized override fun reset() {
        acceptingFrames = true
        tracker.reset(); verifier.clear(); _tracks.value = emptyList(); _frameStats.value = FrameStats()
        windowStart = 0; frames = 0; fps = 0f
    }
    @Synchronized fun shutdown() {
        acceptingFrames = false
        tracker.reset(); verifier.clear(); _tracks.value = emptyList()
        val old = analyzer; analyzer = null
        worker?.let { ex -> ex.execute { old?.close() }; ex.shutdown() }
        worker = null
    }
    @Synchronized private fun publish(source: FaceAnalyzer, detections: List<Detection>, width: Int, height: Int, rotation: Int, timestamp: Long, process: Long, bitmap: Bitmap? = null) {
        if (!acceptingFrames || analyzer !== source) return
        if (windowStart == 0L) windowStart = timestamp
        frames++
        if (timestamp - windowStart >= 1000) { fps = frames * 1000f / (timestamp-windowStart); frames = 0; windowStart = timestamp }
        val uprightWidth = if (rotation == 90 || rotation == 270) height else width
        val uprightHeight = if (rotation == 90 || rotation == 270) width else height
        val tracks = tracker.update(detections, timestamp, uprightWidth, uprightHeight)
        _frameStats.value = FrameStats(fps, process, width, height, rotation, mirrored, timestamp, tracks.count { it.isTracking }, source.detectorMode())
        _tracks.value = tracks
        if (bitmap != null) verifier.capture(tracks, bitmap, timestamp)
    }
    private inner class FaceAnalyzer : ImageAnalysis.Analyzer {
        private var model: FaceLandmarker? = null
        private var failed = false
        private var lastFrame = 0L
        private var longDetector: FullRangeDetector? = null
        private var cropModel: FaceLandmarker? = null
        private var detectorUnavailable = false
        private var lastDetection = 0L
        private var boxes = emptyList<BoundingBox>()
        private var boxWidth = 0
        private var boxHeight = 0
        fun detectorMode() = if(longDetector != null && !detectorUnavailable) "Full-range direct + ROI" else "Landmarker fallback"
        fun close() { model?.close(); model = null; cropModel?.close(); cropModel=null; longDetector?.close(); longDetector=null }
        private fun landmarker(): FaceLandmarker = model ?: FaceLandmarker.createFromOptions(context,
            FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
                .setRunningMode(RunningMode.VIDEO)
                .setNumFaces(5)
                .setMinFaceDetectionConfidence(0.5f)
                .setMinFacePresenceConfidence(0.5f)
                .build()).also { model = it }
        private fun roiLandmarker(): FaceLandmarker = cropModel ?: FaceLandmarker.createFromOptions(context,
            FaceLandmarker.FaceLandmarkerOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetPath("face_landmarker.task").build())
                .setRunningMode(RunningMode.IMAGE)
                .setNumFaces(1)
                .setMinFaceDetectionConfidence(0.45f)
                .setMinFacePresenceConfidence(0.45f)
                .build()).also { cropModel = it }
        private fun detector(): FullRangeDetector? {
            if (detectorUnavailable) return null
            return longDetector ?: try {
                FullRangeDetector(context).also { longDetector=it }
            } catch(e: Exception) {
                detectorUnavailable=true; Log.w("KoreanLipSyncAR", "Full-range direct unavailable; using original Face Landmarker",e); null
            }
        }
        private fun landmarks(lm: List<NormalizedLandmark>, x: Float, y: Float, w: Float, h: Float, imageW: Float, imageH: Float): Detection? {
            if (lm.size < 478) return null
            fun px(i: Int)=x+lm[i].x()*w
            fun py(i: Int)=y+lm[i].y()*h
            fun distance(a:Int,b:Int): Float = hypot(px(a)-px(b),py(a)-py(b))
            val box=BoundingBox(x+lm.minOf { it.x() }*w,y+lm.minOf { it.y() }*h,x+lm.maxOf { it.x() }*w,y+lm.maxOf { it.y() }*h)
            if (box.width<20 || box.height<20) return null
            val mouthWidth=distance(61,291).coerceAtLeast(1f)
            val faceWidth=distance(234,454).coerceAtLeast(1f)
            // Use original pixel counts (not resized crop dimensions) for quality gates.
            val feature=if(mouthWidth>=8f) LipFeatures(distance(13,14)/mouthWidth,mouthWidth/faceWidth,distance(82,87)/mouthWidth,distance(312,317)/mouthWidth) else null
            val cx=(px(61)+px(291))/2; val cy=(py(13)+py(14))/2; val half=mouthWidth*.9f
            val mouth=if(feature!=null && mouthWidth>=24f && cx-half>=0 && cy-half>=0 && cx+half<=imageW && cy+half<=imageH) BoundingBox(cx-half,cy-half,cx+half,cy+half) else null
            return Detection(box,null,.85f,feature,mouth)
        }
        private fun fullFrame(bitmap: Bitmap,now: Long): List<Detection> {
            val mp=BitmapImageBuilder(bitmap).build()
            val result=try { landmarker().detectForVideo(mp,now) } finally { mp.close() }
            return result.faceLandmarks().mapNotNull { landmarks(it,0f,0f,bitmap.width.toFloat(),bitmap.height.toFloat(),bitmap.width.toFloat(),bitmap.height.toFloat()) }
        }
        private fun longRange(bitmap: Bitmap,now: Long): List<Detection> {
            val fd=detector() ?: return fullFrame(bitmap,now)
            val w=bitmap.width; val h=bitmap.height
            if (w!=boxWidth || h!=boxHeight || now-lastDetection>=180L || lastDetection==0L) {
                fun detectRegion(left:Int,top:Int,width:Int,height:Int):List<BoundingBox> {
                    val region=Bitmap.createBitmap(bitmap,left,top,width,height)
                    return try {
                        fd.detect(region).map { b -> BoundingBox(b.left+left,b.top+top,b.right+left,b.bottom+top) }
                    } finally { if(region !== bitmap) region.recycle() }
                }
                val found=detectRegion(0,0,w,h).toMutableList()
                // Overlapping tiles improve small-face sampling in the detector's 192px input.
                if (found.size<5 && maxOf(w,h)>=1000) {
                    if (w>=h) {
                        val tw=(w*.65f).toInt()
                        found.addAll(detectRegion(0,0,tw,h)); found.addAll(detectRegion(w-tw,0,tw,h))
                    } else {
                        val th=(h*.65f).toInt()
                        found.addAll(detectRegion(0,0,w,th)); found.addAll(detectRegion(0,h-th,w,th))
                    }
                }
                boxes=found.filter { it.width>=20 && it.height>=20 }.sortedByDescending { it.area }
                    .fold(mutableListOf<BoundingBox>()) { acc,b -> if(acc.none { it.iou(b)>.30f }) acc.add(b); acc }.take(5)
                lastDetection=now; boxWidth=w; boxHeight=h
            }
            if (boxes.isEmpty()) return fullFrame(bitmap,now)
            return boxes.mapNotNull { box ->
                val margin=maxOf(box.width,box.height)*.35f
                val l=floor(box.left-margin).toInt().coerceIn(0,w-1)
                val t=floor(box.top-margin).toInt().coerceIn(0,h-1)
                val right=ceil(box.right+margin).toInt().coerceIn(l+1,w)
                val bottom=ceil(box.bottom+margin).toInt().coerceIn(t+1,h)
                val crop=Bitmap.createBitmap(bitmap,l,t,right-l,bottom-t)
                // Scaling helps model input geometry, not actual optical detail.
                val target = maxOf(crop.width,crop.height).coerceIn(256,384)
                val scaled=if(maxOf(crop.width,crop.height)!=target) Bitmap.createScaledBitmap(crop,(crop.width*target.toFloat()/maxOf(crop.width,crop.height)).toInt().coerceAtLeast(1),(crop.height*target.toFloat()/maxOf(crop.width,crop.height)).toInt().coerceAtLeast(1),true) else crop
                val detected=try {
                    val mp=BitmapImageBuilder(scaled).build()
                    val res=try { roiLandmarker().detect(mp) } finally { mp.close() }
                    res.faceLandmarks().firstOrNull()?.let { landmarks(it,l.toFloat(),t.toFloat(),(right-l).toFloat(),(bottom-t).toFloat(),w.toFloat(),h.toFloat()) }
                } finally {
                    if (scaled !== crop && scaled !== bitmap) scaled.recycle()
                    if (crop !== bitmap) crop.recycle()
                }
                // Do not assign an adjacent face's mouth to this detection.
                detected?.takeIf { it.box.iou(box)>.15f } ?: Detection(box,null,.55f)
            }.fold(mutableListOf<Detection>()) { acc,d ->
                if(acc.none { it.box.iou(d.box)>.50f }) acc.add(d)
                acc
            }
        }
        override fun analyze(image: ImageProxy) {
            val now = clock.elapsedRealtimeMs()
            var raw: Bitmap? = null
            var upright: Bitmap? = null
            try {
                if (!acceptingFrames || failed || now-lastFrame < 33L) return
                lastFrame = now
                val rotation = image.imageInfo.rotationDegrees
                val source = image.toBitmap(); raw = source
                val bitmap = if (rotation == 0) source else Bitmap.createBitmap(source, 0, 0, source.width, source.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
                upright = bitmap
                val detections = try { longRange(bitmap,now) } catch (e: Exception) {
                    Log.w("KoreanLipSyncAR", "Full-range direct ROI analysis failed; fallback", e)
                    detectorUnavailable=true
                    longDetector?.close(); longDetector=null
                    fullFrame(bitmap,now)
                }
                publish(this, detections, image.width, image.height, rotation, now, clock.elapsedRealtimeMs()-now, bitmap)
            } catch (e: Exception) {
                Log.e("KoreanLipSyncAR", "MediaPipe analysis failed; captions continue globally", e)
                failed = model == null && longDetector == null
                publish(this, emptyList(), image.width, image.height, image.imageInfo.rotationDegrees, now, clock.elapsedRealtimeMs()-now)
            } finally {
                if (upright !== raw) upright?.recycle()
                raw?.recycle(); image.close()
            }
        }
    }
}
