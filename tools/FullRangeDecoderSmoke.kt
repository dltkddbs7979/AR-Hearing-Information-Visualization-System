import com.example.augmented_reality.data.camera.FullRangeDecoder
import kotlin.math.abs
fun main() {
    val r=Array(2304){FloatArray(16)}; val s=Array(2304){floatArrayOf(-100f)}
    fun activate(i:Int,x:Float,y:Float,w:Float,h:Float,score:Float=10f){r[i][0]=x;r[i][1]=y;r[i][2]=w;r[i][3]=h;s[i][0]=score}
    fun reset(){s.forEach{it[0]=-100f}}
    check(FullRangeDecoder.decode(r,s,192,192).isEmpty())
    val i=24*48+24
    activate(i,0f,0f,40f,20f)
    val a=FullRangeDecoder.decode(r,s,192,192).single()
    check(abs(a.centerX-98f)<.01f && abs(a.centerY-98f)<.01f && abs(a.width-40f)<.01f && abs(a.height-20f)<.01f)
    activate(i+1,-4f,0f,40f,20f,9f);check(FullRangeDecoder.decode(r,s,192,192).size==1)
    activate(i-15,0f,0f,20f,20f);check(FullRangeDecoder.decode(r,s,192,192).size==2)
    reset();activate(i,0f,0f,20f,20f)
    val b=FullRangeDecoder.decode(r,s,1920,1080).single();check(abs(b.centerX-980f)<.01f && abs(b.centerY-560f)<.01f)
    val c=FullRangeDecoder.decode(r,s,1080,1920).single();check(abs(c.centerX-560f)<.01f && abs(c.centerY-980f)<.01f)
    reset();activate(0,0f,0f,20f,20f);check(FullRangeDecoder.decode(r,s,1920,1080).isEmpty())
    reset();activate(i,0f,0f,-20f,20f);check(FullRangeDecoder.decode(r,s,192,192).isEmpty())
    println("Full-range decoder: 8 synthetic checks passed")
}
