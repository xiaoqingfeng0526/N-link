package com.nikonlink.app.camera.gallery.studio.finish

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Debug
import android.os.SystemClock
import androidx.annotation.Keep
import java.io.File
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine

/** Fixed Lumen RAW ebe7a8a model interface / local compressed candidate catalog. No network. */
@Keep
internal object LocalSemanticSelection {
    private val worker=Executors.newSingleThreadExecutor { r -> Thread(r,"NLink-local-semantics").apply{isDaemon=true} }
    enum class Mode(val model:MaskModel,val size:Int) {
        PERSON(MaskModel.PERSON,384), SKY(MaskModel.SKY,320),
        OBJECT_ENCODER(MaskModel.OBJECT_ENCODER,512), OBJECT_DECODER(MaskModel.OBJECT_DECODER,256);
        val id get()=model.id
        val bytes get()=model.bytes
        val hash get()=model.hash
        val label get()=model.label
    }
    data class Timing(val loadMs:Long,val prepareMs:Long,val netMs:Long,val refineMs:Long,val bytesDelta:Long)
    data class Result(val raster:LocalRaster?,val timing:Timing,val confidence:Float,val fraction:Float)
    private external fun input(pixels:IntArray,w:Int,h:Int,size:Int,normalize:Boolean):FloatArray
    private external fun guided(pixels:IntArray,w:Int,h:Int,prob:FloatArray,size:Int):ByteArray
    private fun clock()=SystemClock.elapsedRealtime()
    fun installed(c:Context,mode:Mode)=MaskModels.suggestedReady(c,mode.model)
    internal fun verifiedFile(context:Context,mode:Mode):File =
        checkNotNull(MaskModels.verifiedSelectedFile(context,mode.model))
    suspend fun import(c:Context,uri:Uri,mode:Mode)=MaskModels.import(c,mode.model,uri)
    suspend fun detectOwned(context:Context,mode:Mode,image:Bitmap,legacy:Boolean=false,onRun:(()->Unit)?=null):Result =
        suspendCancellableCoroutine { continuation ->
            val lock=Any()
            var active:OrtSession.RunOptions?=null
            continuation.invokeOnCancellation { synchronized(lock){active?.let { runCatching{it.setTerminate(true)} }} }
            worker.execute {
                try {
                    if(!continuation.isActive)return@execute
                    check(SpatialNative.available){"此设备不可用本机识别"}
                    check(mode==Mode.PERSON||mode==Mode.SKY)
                    val mem=Debug.getNativeHeapAllocatedSize()
                    val start=clock()
                    val epoch12=MaskModels.lease12(mode.model)
                    val p=verifiedFile(context,mode)
                    val scale=minOf(1f,768f/maxOf(image.width,image.height))
                    val w=(image.width*scale).roundToInt().coerceAtLeast(1)
                    val h=(image.height*scale).roundToInt().coerceAtLeast(1)
                    val decoded=if(w==image.width&&h==image.height)image else Bitmap.createScaledBitmap(image,w,h,true)
                    val pixels=try{IntArray(w*h).also{decoded.getPixels(it,0,w,0,0,w,h)}}finally{if(decoded!==image)decoded.recycle()}
                    if(!continuation.isActive)return@execute
                    val ort=OrtEnvironment.getEnvironment()
                    var prepare=clock()-start
                    var load=0L;var net=0L
                    var calls=0
                    val prob=FloatArray(mode.size*mode.size)
                    OrtSession.SessionOptions().use { opts ->
                        opts.setIntraOpNumThreads(2)
                        opts.setInterOpNumThreads(1)
                        opts.setCPUArenaAllocator(false)
                        opts.setMemoryPatternOptimization(false)
                        val loadStart=clock()
                        ort.createSession(p.absolutePath,opts).use { sess ->
                            load=clock()-loadStart
                            val output=if(mode==Mode.PERSON)"person" else "1959"
                            check(sess.inputNames.size==1&&output in sess.outputNames)
                            val n=mode.size.toLong()
                            fun evaluate(pixels:IntArray,tw:Int,th:Int,probability:FloatArray) {
                                if(!continuation.isActive)throw kotlinx.coroutines.CancellationException()
                                val prep=clock()
                                val floats=input(pixels,tw,th,mode.size,mode==Mode.SKY)
                                prepare+=clock()-prep
                                OnnxTensor.createTensor(ort,FloatBuffer.wrap(floats),longArrayOf(1,3,n,n)).use { tensor ->
                                    OrtSession.RunOptions().use { o ->
                                        synchronized(lock){
                                            if(!continuation.isActive)throw kotlinx.coroutines.CancellationException()
                                            active=o
                                        }
                                        val tick=clock()
                                        try {
                                            if(calls==0)onRun?.invoke()
                                            sess.run(mapOf(sess.inputNames.first() to tensor),setOf(output),o).use { result ->
                                                val table=(result[0] as OnnxTensor).floatBuffer
                                                check(table.remaining()==probability.size){"本机模型输出尺寸不符"}
                                                table.get(probability)
                                            }
                                            check(probability.all{it.isFinite()&&it in -.01f..1.01f})
                                            net+=clock()-tick;calls++
                                        }finally{synchronized(lock){active=null}}
                                    }
                                }
                            }
                            evaluate(pixels,w,h,prob)
                            if(!legacy&&mode==Mode.PERSON&&(w.toFloat()/h>=1.27f||h.toFloat()/w>=1.40f)&&minOf(w,h)>=128){
                                val horizontal=w>=h
                                val full=if(horizontal)w else h
                                val crop=(full*.625f).roundToInt()
                                val tw=if(horizontal)crop else w;val th=if(horizontal)h else crop
                                val t=FloatArray(prob.size)
                                val b=IntArray(tw*th)
                                for(left in intArrayOf(0,full-crop)) {
                                    val ox=if(horizontal)left else 0;val oy=if(horizontal)0 else left
                                    for(y in 0 until th)System.arraycopy(pixels,(oy+y)*w+ox,b,y*tw,tw)
                                    evaluate(b,tw,th,t)
                                    // Tile inference refines a proposal; feather internal edges and
                                    // suppress weak isolated tile estimates. Keep the full frame intact.
                                    addProposal(prob,t,mode.size,full,crop,left,horizontal)
                                }
                            }
                        }
                    }
                    if(!continuation.isActive)return@execute
                    check(prob.all{it.isFinite()&&it in -0.01f..1.01f}){"本机模型返回非法概率"}
                    val peak=prob.maxOrNull()?:0f
                    val fraction=prob.count{it>=.57f}.toFloat()/prob.size
                    val refineStart=clock()
                    // Entire sky/person can be a valid result; zero or a blank uniform input are not.
                    val mask=if(peak<.57f||fraction<.0015f||pixels.minOrNull()==pixels.maxOrNull())null
                        else {
                            val alpha=guided(pixels,w,h,prob,mode.size)
                            if(!legacy&&mode==Mode.SKY)protectThinSilhouettes(pixels,w,h,alpha) {
                                if(!continuation.isActive)throw kotlinx.coroutines.CancellationException()
                            }
                            LocalRaster.of(w,h,alpha)
                        }
                    if(!continuation.isActive)return@execute
                    epoch12.check()
                    android.util.Log.i("NLinkSemantic","${mode.id} legacy=$legacy passes=$calls peak=$peak fraction=$fraction")
                    continuation.resume(Result(mask,Timing(load,prepare,net,clock()-refineStart,
                        Debug.getNativeHeapAllocatedSize()-mem),peak,fraction))
                }catch(t:Throwable){
                    if(continuation.isActive)continuation.resumeWithException(t)
                }finally{image.recycle()}
            }
        }
    private fun addProposal(full:FloatArray,tile:FloatArray,n:Int,whole:Int,crop:Int,offset:Int,horizontal:Boolean) {
        if(tile.count{it>.85f}<n*n/500)return
        for(y in 0 until n)for(x in 0 until n) {
            val f=(if(horizontal)x else y)+.5f
            val v=(f*whole/n-offset)*n/crop-.5f
            if(v !in 0f..(n-1f))continue
            val a=v.toInt();val b=(a+1).coerceAtMost(n-1)
            val va=tile[if(horizontal)y*n+a else a*n+x]
            val vb=tile[if(horizontal)y*n+b else b*n+x]
            val score=va+(vb-va)*(v-a)
            if(score<.58f)continue
            var taper=1f
            if(offset>0)taper=minOf(taper,(v/(n*.14f)).coerceIn(0f,1f))
            if(offset+crop<whole)taper=minOf(taper,((n-1f-v)/(n*.14f)).coerceIn(0f,1f))
            val i=y*n+x
            // Preserve continuous probability at the overlap. Prefer existing network
            // confidence, not a raw max of unqualified border predictions.
            val trust=((score-.58f)/.27f).coerceIn(0f,1f)*taper
            full[i]=maxOf(full[i],full[i]+(score-full[i])*trust)
        }
    }

    /** Protect dark, thin foreground structures (branches/masts) crossing confident sky.
     * Opposite-side support rejects a dark cloud edge, large buildings, and unknown regions.
     * No global sky-color threshold; each candidate uses immediate bilateral support. */
    private fun protectThinSilhouettes(pixels:IntArray,w:Int,h:Int,a:ByteArray,checkpoint:()->Unit) {
        val luma=IntArray(pixels.size){i->val v=pixels[i]
            ((54*(v ushr 16 and 255)+183*(v ushr 8 and 255)+19*(v and 255)) ushr 8)}
        val prior=a.copyOf()
        val radii=intArrayOf(2,4,7)
        val slopes=intArrayOf(1,w,w+1,w-1)
        for(y in 7 until h-7){
            checkpoint()
            for(x in 7 until w-7){
                val i=y*w+x
                val alpha=prior[i].toInt() and 255
                if(alpha<96||luma[i]>162)continue
                var support=0;var best=0
                for(slope in slopes) {
                    var opposed=0
                    for(r in radii) {
                        val a1=i+r*slope;val a2=i-r*slope
                        if((prior[a1].toInt() and 255)<210||(prior[a2].toInt() and 255)<210)continue
                        val l1=luma[a1];val l2=luma[a2];val surround=minOf(l1,l2)
                        if(kotlin.math.abs(l1-l2)>30||surround-luma[i]<38||luma[i]*10>=surround*6)continue
                        opposed=maxOf(opposed,surround-luma[i])
                    }
                    if(opposed>0){support++;best=maxOf(best,opposed)}
                }
                if(support>=2)a[i]=minOf(alpha,(alpha*(1f-((best-34)/74f).coerceIn(0f,.90f))).roundToInt()).toByte()
            }
        }
    }

}

