package com.example.augmented_reality.data.camera

import com.example.augmented_reality.domain.model.BoundingBox
import kotlin.math.exp
import kotlin.math.min

// Full-range sparse: 192x192, stride 4, 48x48 anchors, fixed unit anchor size.
internal object FullRangeDecoder {
    const val SIZE = 192
    const val COUNT = 2304
    private data class Candidate(val box: BoundingBox, val score: Float)
    fun decode(raw: Array<FloatArray>, logits: Array<FloatArray>, width: Int, height: Int, threshold: Float = .45f): List<BoundingBox> {
        require(raw.size == COUNT && logits.size == COUNT && width > 0 && height > 0)
        val scale = min(SIZE.toFloat()/width, SIZE.toFloat()/height)
        val padX = (SIZE - width*scale)/2f
        val padY = (SIZE - height*scale)/2f
        val candidates = ArrayList<Candidate>()
        for(i in 0 until COUNT) {
            val logit=logits[i][0]
            if(!logit.isFinite()) continue
            val score=(1.0/(1.0+exp(-logit.toDouble().coerceIn(-100.0,100.0)))).toFloat()
            if(score < threshold) continue
            val r=raw[i]
            if(r.size<4 || (0..3).any { !r[it].isFinite() } || r[2]<=0f || r[3]<=0f) continue
            val cx=(i%48+.5f)*4f+r[0]
            val cy=(i/48+.5f)*4f+r[1]
            val l=((cx-r[2]/2-padX)/scale).coerceIn(0f,width.toFloat())
            val t=((cy-r[3]/2-padY)/scale).coerceIn(0f,height.toFloat())
            val rr=((cx+r[2]/2-padX)/scale).coerceIn(0f,width.toFloat())
            val b=((cy+r[3]/2-padY)/scale).coerceIn(0f,height.toFloat())
            if(rr-l>=20f && b-t>=20f) candidates.add(Candidate(BoundingBox(l,t,rr,b),score))
        }
        // Score-ordered NMS; keep original pixel coordinates for subsequent ROI cropping.
        val result=ArrayList<BoundingBox>()
        for(c in candidates.sortedByDescending { it.score }) {
            if(result.none { it.iou(c.box)>.30f }) result.add(c.box)
            if(result.size>=10) break
        }
        return result
    }
}
