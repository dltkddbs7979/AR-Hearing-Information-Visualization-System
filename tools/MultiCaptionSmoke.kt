import com.example.augmented_reality.core.matching.*
import com.example.augmented_reality.domain.model.*
fun main(){
    val g=ViewGeometry(640,480,0,640f,480f,false)
    fun face(id:Long,x:Float)=FaceTrack(id,BoundingBox(x,100f,x+40,150f),x+20,125f,1000,1f,true,screenBox=BoundingBox(x,100f,x+40,150f),screenCenterX=x+20,screenCenterY=125f)
    val faces=listOf(face(1,80f),face(2,300f)); val p=SubtitlePresenter()
    val a=SpeechSegment(10,"첫 사람",1000,1500,1f,false)
    val b=SpeechSegment(11,"두 번째 사람",1600,2100,1f,false)
    fun match(s:SpeechSegment,id:Long?)=SpeakerMatch(s.speechId,id,.8f,s.endTimestamp,if(id==null) MatchingStatus.LOW_CONFIDENCE else MatchingStatus.MATCHED)
    p.onSpeech(a,match(a,1),faces,g,1500);p.onSpeech(b,match(b,2),faces,g,2100)
    check(p.snapshot(2100).map{it.trackId}.toSet()==setOf(1L,2L)); println("PASS separate partials retained")
    p.onSpeech(b.copy(recognizedText="두 번째 사람 수정"),match(b,2),faces,g,2200)
    check(p.snapshot(2200).size==2); println("PASS same ID updates only its own text")
    val c=b.copy(speechId=12,recognizedText="미확인")
    p.onSpeech(c,match(c,null),faces,g,2300)
    check(p.snapshot(2300).count{it.isGlobal}==1); println("PASS unknown separated from speakers")
    p.onSpeech(c,match(c,2),faces,g,2400)
    check(p.snapshot(2400).first{it.speechId==12L}.screenX==320f); println("PASS matched subtitle jumps directly to face")
    p.onFaces(listOf(faces[0]),2500)
    check(p.snapshot(2500).first{it.speechId==11L}.isGlobal);println("PASS lost face falls back separately")
    check(p.snapshot(8500).isEmpty());println("PASS captions expire without tracking extending lifetime")
    val specs=(1L..4L).map{BubbleSpec(it,160f,40f,120f,50f,false)}
    val out=SubtitleLayout.place(specs,320f,480f,8f,100f)
    check(out.all{it.visible && it.top+it.height<=380f}); println("PASS four captions fit above panel")
    for(i in out.indices) for(j in i+1 until out.size){val x=out[i];val y=out[j];check(x.left+x.width<=y.left||y.left+y.width<=x.left||x.top+x.height<=y.top||y.top+y.height<=x.top)};println("PASS no caption overlap")
    check(!SubtitleLayout.place(listOf(BubbleSpec(5,30f,30f,300f,500f,false)),320f,480f,8f,100f).single().visible);println("PASS overflow not drawn on other captions")
}
