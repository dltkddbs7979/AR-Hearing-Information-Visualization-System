import com.example.augmented_reality.core.vision.VisualSpeakerMatcher
import com.example.augmented_reality.domain.model.*
fun face(id:Long,t:Long,opening:Float):FaceTrack = FaceTrack(id,BoundingBox(0f,0f,100f,100f),50f,50f,t,0.9f,true,screenCenterX=50f,screenCenterY=50f,lipFeatures=LipFeatures(opening,0.3f,opening,opening))
fun main() {
    val matcher=VisualSpeakerMatcher()
    val segment=SpeechSegment(1,"테스트 문장",1000,2200,0.9f,true)
    fun feed(both:Boolean=false, silent:Boolean=false):List<FaceTrack> {
        var faces=emptyList<FaceTrack>()
        for(i in 0..12) {
            val t=1000L+i*100
            val opening=if(silent) 0.04f else if(i%3==0) 0.04f else 0.23f
            faces=listOf(face(1,t,opening),face(2,t,if(both)opening else 0.04f))
            matcher.onFaces(faces,t)
            matcher.onCue(SpeechCue(1,t,SpeechCueKind.RMS,if(i%3==2) 1f else 8f))
        }
        matcher.onCue(SpeechCue(1,2200,SpeechCueKind.END))
        return faces
    }
    val f=feed(); check(matcher.match(segment,f,true,true,2300).trackId==1L); println("PASS moving face vs still face")
    check(matcher.match(segment,f,false,true,2300).matchingStatus==MatchingStatus.GLOBAL_MODE); println("PASS global mode")
    check(matcher.match(segment,emptyList(),true,true,2300).matchingStatus==MatchingStatus.NO_FACE); println("PASS no faces")
    check(matcher.match(segment,f,true,false,2300).matchingStatus==MatchingStatus.COORDINATE_INVALID); println("PASS invalid coordinates")
    matcher.clear(); check(matcher.match(segment,feed(both=true),true,true,2300).matchingStatus==MatchingStatus.AMBIGUOUS); println("PASS ambiguous faces")
    matcher.clear(); check(matcher.match(segment,feed(silent=true),true,true,2300).matchingStatus==MatchingStatus.LOW_CONFIDENCE); println("PASS stationary mouths")
    matcher.clear(); check(matcher.match(segment,f,true,true,2300).trackId==null); println("PASS no motion history")
}
