package com.nikonlink.app.camera.gallery.studio.finish

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.AtomicFile
import com.nikonlink.app.camera.gallery.export.CubeLut
import java.io.File
import java.io.InputStream
import java.nio.FloatBuffer
import java.util.concurrent.CancellationException

/** FiveK Expert C only. Read the pinned local graph. Inference never opens a network connection. */
internal object LutFormer {
    const val SHA="5661192963f19c47e90e14832d44a5a0ccf2f274756f19b2c9680edbefe6c466"
    internal const val ASSET="lutformer/lutformer_five.onnx"
    private const val SIZE=2689633
    private const val SIDE=256
    private const val AREA=SIDE*SIDE
    private val lock=Any()
    internal val analyses=java.util.concurrent.atomic.AtomicLong()
    private var loaded:OrtSession?=null

    private val warmer=AesOpen127()
    internal fun openReceipt127()=warmer.receipt()
    internal fun request127(context:Context,admit:()->Boolean,schedule:(()->Unit)->Unit) {
        warmer.submit({loaded!=null},admit,schedule){ verify(context) }
    }
    internal fun cached(source:String,upstream:Any):CubeLut?=memo.cached139(Key(source,upstream))

    private data class Key(val source:String,val upstream:Any,val model:String=SHA)
    private val memo=AesPredictionMemo12<Key,CubeLut>()
    private fun path(context:Context)=File(context.noBackupFilesDir,"lutformer-fivek-$SHA.onnx")
    private fun unavailable():Nothing=throw BaseColorUnavailable(BaseColorUnavailable.Reason.MODEL,
        "缺少或无法运行 LUTFormer 通用版，请导入匹配的 lutformer_five.onnx 后重试。")

    internal fun verified(input:InputStream):ByteArray {
        val b=ByteArray(SIZE)
        var n=0
        while(n<SIZE) {
            val count=input.read(b,n,SIZE-n)
            if(count<=0)unavailable()
            n+=count
        }
        if(input.read()!=-1||FinishJson.sha256(b)!=SHA)unavailable()
        return b
    }
    private fun open(bytes:ByteArray):OrtSession=OrtSession.SessionOptions().use { opts->
        opts.setIntraOpNumThreads(2)
        opts.setInterOpNumThreads(1)
        OrtEnvironment.getEnvironment().createSession(bytes,opts)
    }

    fun importVerified(context:Context,input:InputStream) {
        val bytes=verified(input)
        // Do not replace a working installation on a bad file or an incompatible runtime.
        open(bytes).close()
        synchronized(lock) {
            val target=AtomicFile(path(context))
            val stream=target.startWrite()
            try { stream.write(bytes);target.finishWrite(stream) }
            catch(t:Throwable){target.failWrite(stream);throw t}

        }
    }
    // Older sideloads are a recovery source only. A corrupt old file must not shadow the APK.
    internal fun modelBytes(context:Context):ByteArray {
        try {
            if(DirectModels283.enabled) return DirectModels283.fiveK(context)
            return context.assets.open(ASSET).use(::verified)
        } catch(_:java.io.IOException) {
            // An incomplete installation can still use an explicitly restored, identical graph.
        } catch(_:BaseColorUnavailable) {
            // Never open unverified bytes with ORT.
        }
        val file=path(context)
        if(file.length()!=SIZE.toLong())unavailable()
        return try { file.inputStream().use(::verified) }
        catch(_:java.io.IOException){unavailable()}
    }
    private fun engine(context:Context):OrtSession=synchronized(lock) {
        loaded?.let{return@synchronized it}
        try {
            open(modelBytes(context)).also{loaded=it}
        }catch(e:CancellationException){throw e}
        catch(e:Exception){unavailable()}
        catch(e:LinkageError){unavailable()}
    }
    fun verify(context:Context){engine(context)}
    fun installed(context:Context)=try{verify(context);true}catch(_:BaseColorUnavailable){false}

    // Same source/geometry/portrait identity as the existing analysis view. Strength is render-only.
    fun prepare(context:Context,source:String,upstream:Any,check:()->Unit,bitmap:()->Bitmap):CubeLut {
        verify(context)
        return memo.obtain(Key(source,upstream),Runnable{check()},java.util.function.Supplier {
            val frame=bitmap()
            val input=try {
                val rgb=IntArray(frame.width*frame.height)
                frame.getPixels(rgb,0,frame.width,0,0,frame.width,frame.height)
                resize(rgb,frame.width,frame.height)
            }finally{frame.recycle()}
            check()
            val cube=ExportPerf.wallAndOwnerCpu(ExportPerf.current(),"lutFormerPredict") {
                synchronized(lock){ infer(engine(context),input) }
            }
            check()
            ExportPerf.current()?.count("lutFormerAnalysis",1)
            analyses.incrementAndGet()
            cube
        },Runnable{ExportPerf.current()?.count("lutFormerCacheHit",1)})
    }

    internal fun infer(session:OrtSession,input:FloatArray):CubeLut {
        val env=OrtEnvironment.getEnvironment()
        OnnxTensor.createTensor(env,FloatBuffer.wrap(input),longArrayOf(1,3,256,256)).use { tensor->
            session.run(mapOf("image" to tensor)).use { result->
                val cube=result.get("cube").orElseThrow() as OnnxTensor
                require(cube.info.shape.contentEquals(longArrayOf(1,3,17,17,17)))
                val planar=FloatArray(3*17*17*17)
                cube.floatBuffer.get(planar)
                return CubeLut.fromPlanarRgb(17,planar)
            }
        }
    }

    /** PyTorch bilinear resize with half-pixel centres, border replication and no JPEG re-encoding. */
    internal fun resize(argb:IntArray,w:Int,h:Int):FloatArray {
        require(w>0&&h>0&&w.toLong()*h==argb.size.toLong())
        val out=FloatArray(3*AREA)
        for(y in 0 until SIDE) {
            val v=((y+.5f)*h/SIDE-.5f).coerceIn(0f,h-1f)
            val row=v.toInt()*w
            val next=minOf(row+w,(h-1)*w)
            val fy=v-v.toInt()
            for(x in 0 until SIDE) {
                val u=((x+.5f)*w/SIDE-.5f).coerceIn(0f,w-1f)
                val left=u.toInt()
                val right=minOf(left+1,w-1)
                val fx=u-left
                for(c in 0..2) {
                    val shift=16-8*c
                    val p=(argb[row+left] ushr shift) and 255
                    val q=(argb[row+right] ushr shift) and 255
                    val r=(argb[next+left] ushr shift) and 255
                    val s=(argb[next+right] ushr shift) and 255
                    val top=p+(q-p)*fx
                    val bottom=r+(s-r)*fx
                    out[c*AREA+y*SIDE+x]=(top+(bottom-top)*fy)/255f
                }
            }
        }
        return out
    }
}
