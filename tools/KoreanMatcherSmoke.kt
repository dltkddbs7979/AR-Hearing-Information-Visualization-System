import com.example.augmented_reality.core.vision.KoreanContentMatch as M
import com.example.augmented_reality.core.vision.ClipWindow
import com.example.augmented_reality.core.matching.SubtitlePresenter
import com.example.augmented_reality.domain.model.*
fun main() {
    val labels=listOf("안녕하세요.","반갑습니다", "좋은 아침")
    check(M.labelIndex("안녕 하세요!",labels)==0); println("PASS Korean normalization")
    check(M.labelIndex("오늘은 비가 와요",labels)==null); println("PASS unsupported sentence is not verified")
    check(M.labelIndex("hello",labels)==null); println("PASS non-Korean rejected")
    check(M.labelIndex("안녕하세요",labels+"안녕 하세요")==null); println("PASS ambiguous label mapping")
    val a=M.prediction(1,floatArrayOf(5f,0f,0f),labels,0)!!
    val b=M.prediction(2,floatArrayOf(0f,5f,0f),labels,0)!!
    check(M.choose(listOf(a,b),setOf(1L,2L))?.id==1L); println("PASS select matching model output")
    check(M.choose(listOf(a),setOf(1L,2L))==null); println("PASS missing candidate rejected")
    check(M.choose(listOf(a,a.copy(id=2)),setOf(1L,2L))==null); println("PASS tied candidates rejected")
    check(M.choose(listOf(b),setOf(2L))==null); println("PASS nonmatching model output rejected")
    check(M.prediction(3,floatArrayOf(Float.NaN,0f,0f),labels,0)==null); println("PASS nonfinite output rejected")
    val ts=(0..30).map{1000L+40L*it}
    check(ClipWindow.indices(ts,1000,2200)?.size==30); println("PASS timestamp-based resampling")
    check(ClipWindow.indices(ts.take(5),1000,2200)==null); println("PASS short clip rejected")
    check(ClipWindow.indices(ts.filter{it<1400||it>1800},1000,2200)==null); println("PASS gap rejected")
    val presenter=SubtitlePresenter()
    val segment=SpeechSegment(1,"안녕",1000,1500,0f,false)
    val g=ViewGeometry(100,100,0,100f,100f,false)
    val unknown=SpeakerMatch(1,null,0f,1500,MatchingStatus.LOW_CONFIDENCE)
    presenter.onSpeech(segment,unknown,emptyList(),g,1500)
    check(presenter.snapshot(1500).single().let { it.text=="안녕" && it.isGlobal && !it.contentVerified }); println("PASS immediate global partial")
    val face=FaceTrack(8,BoundingBox(0f,0f,40f,40f),20f,20f,1500,1f,true,screenBox=BoundingBox(0f,0f,40f,40f),screenCenterX=20f,screenCenterY=20f)
    val final=segment.copy(recognizedText="안녕하세요",isFinal=true,endTimestamp=1700)
    presenter.onSpeech(final,SpeakerMatch(1,8,.9f,1700,MatchingStatus.MATCHED,true),listOf(face),g,1700)
    check(presenter.snapshot(1700).single().let { it.text=="안녕하세요" && !it.isGlobal && it.contentVerified }); println("PASS final updates same caption and attribution")
    presenter.onFaces(emptyList(),1800)
    check(presenter.snapshot(1800).single().let { it.isGlobal && !it.contentVerified && it.text=="안녕하세요" }); println("PASS disappearing face falls back without losing STT")
    check(presenter.snapshot(7800).isEmpty()); println("PASS final expires")
}
