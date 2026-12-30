package com.nikonlink.app.camera.gallery.studio.finish

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.annotation.Keep
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine

/** Exact fixed-version Lumen RAW (MIT) point prompt setup on local EfficientViT-SAM L0. */
@Keep
internal object LocalObjectSelection {
    data class Prompt(val point:LocalPoint,val add:Boolean)
    data class Timing(val encodeMs:Long,val decoderLoadMs:Long,val decodeMs:Long,val refineMs:Long,val reused:Boolean)
    data class Result(val raster:LocalRaster?,val timing:Timing)
    private data class Feature(val key:Any,val value:FloatArray)
    private val worker=Executors.newSingleThreadScheduledExecutor { job -> Thread(job,"NLink-object").apply{isDaemon=true} }
    private val epoch=java.util.concurrent.atomic.AtomicLong()
    fun invalidate() {epoch.incrementAndGet();worker.execute {reset()}}
    private var cache:Feature?=null // Single active photo. An immutable 4 MiB embedding, never stored on disk.
    private var openDecoder:OrtSession?=null
    private var expireDecoder:ScheduledFuture<*>?=null
    private fun closeDecoder(){
        expireDecoder?.cancel(false);expireDecoder=null
        val before=openDecoder;openDecoder=null
        before?.let{runCatching{it.close()}}
    }
    private fun reset(){cache=null;closeDecoder()}
    private fun touchDecoder(){
        expireDecoder?.cancel(false)
        expireDecoder=worker.schedule({closeDecoder()},5,TimeUnit.SECONDS)
    }
    private external fun encodeInput(pixels:IntArray,w:Int,h:Int):FloatArray
    private external fun probabilities(logits:FloatArray,mw:Int,mh:Int):FloatArray
    private external fun refine(pixels:IntArray,w:Int,h:Int,p:FloatArray,mw:Int,mh:Int):ByteArray
    private fun now()=SystemClock.elapsedRealtime()

    suspend fun detectOwned(context:Context,key:Any,image:Bitmap,prompts:List<Prompt>):Result =
        suspendCancellableCoroutine { continuation ->
            val revision=epoch.get()
            val lock=Any();var active:OrtSession.RunOptions?=null
            continuation.invokeOnCancellation { synchronized(lock){active?.let { runCatching{it.setTerminate(true)} }} }
            worker.execute {
                try {
                    if(!continuation.isActive)return@execute
                    require(prompts.size in 1..16&&prompts.any{it.add}){"先添加一个物体正点"}
                    check(SpatialNative.available){"此设备不可用本机识别"}
                    val models12=MaskModels.lease12(MaskModel.OBJECT_ENCODER,MaskModel.OBJECT_DECODER)
                    val enc=LocalSemanticSelection.verifiedFile(context,LocalSemanticSelection.Mode.OBJECT_ENCODER)
                    val dec=LocalSemanticSelection.verifiedFile(context,LocalSemanticSelection.Mode.OBJECT_DECODER)
                    val ort=OrtEnvironment.getEnvironment()
                    fun session(file:String):OrtSession=OrtSession.SessionOptions().use { o ->
                        o.setIntraOpNumThreads(2);o.setInterOpNumThreads(1)
                        o.setCPUArenaAllocator(false);o.setMemoryPatternOptimization(false)
                        ort.createSession(file,o)
                    }
                    fun net(session:OrtSession, input:Map<String,OnnxTensor>,output:String,size:Int):FloatArray=
                        OrtSession.RunOptions().use { o ->
                            synchronized(lock) {
                                if(!continuation.isActive)throw java.util.concurrent.CancellationException()
                                active=o
                            }
                            try {
                                session.run(input,setOf(output),o).use { r ->
                                    val b=(r[0] as OnnxTensor).floatBuffer
                                    check(b.remaining()==size){"物体模型输出尺寸不符"}
                                    FloatArray(size).also { b.get(it);check(it.all(Float::isFinite)) }
                                }
                            }finally{synchronized(lock){active=null}}
                        }
                    val scale=minOf(1f,768f/maxOf(image.width,image.height))
                    val w=(image.width*scale).roundToInt().coerceAtLeast(1)
                    val h=(image.height*scale).roundToInt().coerceAtLeast(1)
                    val b=if(w==image.width&&h==image.height)image else Bitmap.createScaledBitmap(image,w,h,true)
                    val pixels=try {IntArray(w*h).also{b.getPixels(it,0,w,0,0,w,h)}}finally{if(b!==image)b.recycle()}
                    val feature=cache?.takeIf{it.key==key}; val start=now()
                    if(feature==null)reset()
                    val embedded=feature?.value?:session(enc.absolutePath).use { sess ->
                        OnnxTensor.createTensor(ort,FloatBuffer.wrap(encodeInput(pixels,w,h)),longArrayOf(1,3,512,512)).use {
                            net(sess,mapOf("input_image" to it),"image_embeddings",256*64*64)
                        }
                    }
                    val encodeMs=if(feature==null)now()-start else 0L
                    if(!continuation.isActive)return@execute
                    if(epoch.get()!=revision)throw java.util.concurrent.CancellationException("Photo context changed")
                    cache=Feature(key,embedded)
                    val factor=1024.0/max(w,h)
                    val mw=Math.rint(w*factor).toInt().coerceAtLeast(1)
                    val mh=Math.rint(h*factor).toInt().coerceAtLeast(1)
                    val tick=now()
                    val existing=openDecoder
                    val sess=existing?:session(dec.absolutePath).also {openDecoder=it}
                    val load=if(existing==null)now()-tick else 0L
                    val runStart=now()
                    val probs=try {
                        OnnxTensor.createTensor(ort,FloatBuffer.wrap(embedded),longArrayOf(1,256,64,64)).use { fe ->
                            fun predict(p:List<Prompt>):FloatArray {
                                val n=p.size.toLong()
                                val coord=FloatArray(p.size*2){i -> p[i/2].point.let { if(i%2==0)(it.x*w*factor).toFloat() else (it.y*h*factor).toFloat() }}
                                val flags=FloatArray(p.size){i->if(p[i].add)1f else 0f}
                                return OnnxTensor.createTensor(ort,FloatBuffer.wrap(coord),longArrayOf(1,n,2)).use { a ->
                                    OnnxTensor.createTensor(ort,FloatBuffer.wrap(flags),longArrayOf(1,n)).use { b ->
                                        probabilities(net(sess,mapOf("image_embeddings" to fe,"point_coords" to a,"point_labels" to b),
                                            "masks",256*256),mw,mh)
                                    }
                                }
                            }
                            val out=predict(prompts)
                            val adds=prompts.filter{it.add}
                            for(sub in prompts.filterNot{it.add}){
                                val own=predict(listOf(sub.copy(add=true)))
                                if(adds.any {
                                    val y=(it.point.y*mh).toInt().coerceIn(0,mh-1)
                                    val x=(it.point.x*mw).toInt().coerceIn(0,mw-1)
                                    own[y*mw+x]>.5f
                                })continue
                                for(i in out.indices)out[i]=minOf(out[i],1-own[i])
                            }
                            out
                        }
                    } catch(e:Throwable) {
                        closeDecoder()
                        throw e
                    } finally {if(openDecoder!=null)touchDecoder()}
                    val decode=now()-runStart
                    if(!continuation.isActive)return@execute
                    if(epoch.get()!=revision)throw java.util.concurrent.CancellationException("Photo context changed")
                    val rt=now()
                    val raster=if(probs.none{it>.5f})null else LocalRaster.of(w,h,refine(pixels,w,h,probs,mw,mh))
                    models12.check()
                    if(epoch.get()!=revision)throw java.util.concurrent.CancellationException("Photo context changed")
                    if(continuation.isActive)continuation.resume(Result(raster,Timing(encodeMs,load,decode,now()-rt,feature!=null)))
                }catch(e:Throwable){if(continuation.isActive)continuation.resumeWithException(e)}
                finally{image.recycle()}
            }
        }
}

