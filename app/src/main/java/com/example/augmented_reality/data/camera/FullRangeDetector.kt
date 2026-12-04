package com.example.augmented_reality.data.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.Log
import com.example.augmented_reality.domain.model.BoundingBox
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min

// Bypass the Tasks FaceDetector graph, which assumes 896 short-range anchors.
// This class is confined to the existing camera analyzer thread.
internal class FullRangeDetector(context: Context) : AutoCloseable {
    private val size=FullRangeDecoder.SIZE
    private val count=FullRangeDecoder.COUNT
    private val model= context.assets.open("blaze_face_full_range_sparse.tflite").use { stream ->
        val bytes=stream.readBytes()
        ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply { put(bytes); rewind() }
    }
    private val interpreter=Interpreter(model, Interpreter.Options().setNumThreads(2))
    private val input=ByteBuffer.allocateDirect(size*size*3*4).order(ByteOrder.nativeOrder())
    private val raw=Array(1) { Array(count) { FloatArray(16) } }
    private val logits=Array(1) { Array(count) { FloatArray(1) } }
    private val output=HashMap<Int,Any>()
    private val pixels=IntArray(size*size)
    private val image=Bitmap.createBitmap(size,size,Bitmap.Config.ARGB_8888)
    private val canvas=Canvas(image)
    private val paint=Paint(Paint.FILTER_BITMAP_FLAG)
    private var first=true
    init {
        try {
            interpreter.allocateTensors()
            val inputTensor=interpreter.getInputTensor(0)
            check(inputTensor.shape().contentEquals(intArrayOf(1,size,size,3)) && inputTensor.dataType()==DataType.FLOAT32) { "Unexpected full-range input tensor" }
            check(interpreter.outputTensorCount==2) { "Expected two full-range outputs" }
            for(i in 0 until interpreter.outputTensorCount) {
                val t=interpreter.getOutputTensor(i)
                check(t.dataType()==DataType.FLOAT32)
                when {
                    t.shape().contentEquals(intArrayOf(1,count,16)) -> output[i]=raw
                    t.shape().contentEquals(intArrayOf(1,count,1)) -> output[i]=logits
                    else -> error("Unexpected full-range output: ${t.shape().contentToString()}")
                }
            }
            check(output.values.any { it===raw } && output.values.any { it===logits })
            Log.i("KoreanLipSyncAR", "Full-range direct tensors ready: 192x192, 2304 anchors")
        } catch(e: Exception) { interpreter.close(); image.recycle(); throw e }
    }
    fun detect(bitmap: Bitmap): List<BoundingBox> {
        val scale=min(size.toFloat()/bitmap.width,size.toFloat()/bitmap.height)
        val w=bitmap.width*scale; val h=bitmap.height*scale
        val x=(size-w)/2; val y=(size-h)/2
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(bitmap,null,RectF(x,y,x+w,y+h),paint)
        image.getPixels(pixels,0,size,0,0,size,size)
        input.clear()
        for(pixel in pixels) {
            input.putFloat(((pixel shr 16 and 255)-127.5f)/127.5f)
            input.putFloat(((pixel shr 8 and 255)-127.5f)/127.5f)
            input.putFloat(((pixel and 255)-127.5f)/127.5f)
        }
        input.rewind()
        interpreter.runForMultipleInputsOutputs(arrayOf<Any>(input),output)
        val boxes=FullRangeDecoder.decode(raw[0],logits[0],bitmap.width,bitmap.height)
        if(first) { Log.i("KoreanLipSyncAR", "Full-range direct inference OK; faces=${boxes.size}"); first=false }
        return boxes
    }
    override fun close() { interpreter.close(); image.recycle() }
}
