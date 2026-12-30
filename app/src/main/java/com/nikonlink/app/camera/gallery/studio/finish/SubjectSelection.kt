package com.nikonlink.app.camera.gallery.studio.finish

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.suspendCancellableCoroutine

/** Approved single model: saliency/subject (not person ID, background, sky, or generative removal). */
internal object SubjectSelection {
    const val modelSha="309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8"
    private val worker=Executors.newSingleThreadExecutor { task -> Thread(task,"NLink-local-subject").apply{isDaemon=true} }
    private val native by lazy {System.loadLibrary("nlinkspatial");true}
    private external fun inputTensor(argb:IntArray,w:Int,h:Int):FloatArray
    private external fun guidedMask(argb:IntArray,w:Int,h:Int,prediction:FloatArray):ByteArray

    /** The caller transfers ownership of an independent input bitmap. Failure/cancel consumes it too. */
    suspend fun detectOwned(context:Context,image:Bitmap,onRun:(()->Unit)?=null):LocalRaster? {
        return suspendCancellableCoroutine { continuation ->
            val lock=Any()
            var active:OrtSession.RunOptions?=null
            continuation.invokeOnCancellation {
                synchronized(lock) { active?.let { runCatching { it.setTerminate(true) } } }
            }
            worker.execute {
                val before=Debug.getNativeHeapAllocatedSize()
                val start=SystemClock.elapsedRealtime()
                try {
                    if(!continuation.isActive)return@execute
                    check(native)
                    val scale=min(1f,768f/maxOf(image.width,image.height))
                    val w=(image.width*scale).roundToInt().coerceAtLeast(1)
                    val h=(image.height*scale).roundToInt().coerceAtLeast(1)
                    val ref=if(w==image.width&&h==image.height)image else Bitmap.createScaledBitmap(image,w,h,true)
                    val pixels=try {IntArray(w*h).also{ref.getPixels(it,0,w,0,0,w,h)}} finally {if(ref!==image)ref.recycle()}
                    if(!continuation.isActive)return@execute
                    val tensor=inputTensor(pixels,w,h)
                    val epoch12=MaskModels.lease12(MaskModel.SUBJECT)
                    val model=MaskModels.verifiedSelectedFile(context,MaskModel.SUBJECT)
                    val env=OrtEnvironment.getEnvironment()
                    val prediction=FloatArray(320*320)
                    OrtSession.SessionOptions().use { options ->
                        options.setIntraOpNumThreads(2)
                        options.setInterOpNumThreads(1)
                        options.setCPUArenaAllocator(false)
                        options.setMemoryPatternOptimization(false)
                        (if(model!=null)env.createSession(model.absolutePath,options) else
                            env.createSession(MaskModels.packagedSubject(context),options)).use { session ->
                            val names=session.inputNames
                            require(names.size==1&&session.outputNames.isNotEmpty()){"主体模型输入输出无效"}
                            // The approved asset's graph output order matches Lumen automatic(): first mask output.
                            val output=session.outputNames.first()
                            OnnxTensor.createTensor(env,FloatBuffer.wrap(tensor),longArrayOf(1,3,320,320)).use { rgb ->
                                OrtSession.RunOptions().use { run ->
                                    synchronized(lock) {
                                        if(!continuation.isActive)return@execute
                                        active=run
                                    }
                                    try {
                                        onRun?.invoke()
                                        session.run(mapOf(names.first() to rgb),setOf(output),run).use { values ->
                                            val f=(values[0] as? OnnxTensor)?.floatBuffer ?: error("主体模型未返回概率")
                                            check(f.remaining()==prediction.size){"主体概率形状不符"}
                                            f.get(prediction)
                                        }
                                    } finally { synchronized(lock){active=null} }
                                }
                            }
                        }
                    }
                    if(!continuation.isActive)return@execute
                    require(prediction.all{it.isFinite()}){"识别模型返回无效结果"}
                    val max=prediction.maxOrNull()?:0f
                    val fraction=prediction.count{it>=.57f}.toFloat()/prediction.size
                    // Explicit no-subject guard: do not create or persist a mask on a uniform/low confidence frame.
                    val empty=(pixels.minOrNull()==pixels.maxOrNull())||max<.57f||fraction<.0015f||fraction>.995f
                    val output=if(empty)null else LocalRaster.of(w,h,guidedMask(pixels,w,h,prediction))
                    if(!continuation.isActive)return@execute
                    epoch12.check()
                    Log.i("NLinkSubject","cpu=ORT size="+w+"x"+h+" peak="+max+" covered="+fraction+
                        " empty="+empty+" ms="+(SystemClock.elapsedRealtime()-start)+
                        " nativeHeapDelta="+(Debug.getNativeHeapAllocatedSize()-before))
                    continuation.resume(output)
                } catch(e:Throwable) {
                    if(continuation.isActive)continuation.resumeWithException(e)
                } finally {
                    image.recycle()
                }
            }
        }
    }
}