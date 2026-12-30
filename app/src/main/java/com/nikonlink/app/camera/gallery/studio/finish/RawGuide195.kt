package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.util.Log
import com.nikonlink.app.BuildConfig
import com.nikonlink.app.camera.gallery.export.CubeLut
import java.io.File

/** Optional owner-local handoff at the completed, quantized Aes boundary. No speculation.
 * A real GPU failure returns the old Bitmap result from BaseColor; never re-run the Aes pass.
 * No reference to a prior band is retained; CRC / ordered statistics stay on the original owner. */
internal class RawGuide195 private constructor(val arm:Int,val lut:CubeLut?) {
    companion object {
        // Arm 3 has no diagnostic timings. Explicit arm 1 retains Bitmap control.
        internal const val AUTO197=true
        internal fun selection(cache:File?):Int {
            if(cache==null || !RawSpool145.ordinary255)return 0
            if(BuildConfig.BUILD_TYPE!="preview")return if(AUTO197)3 else 0
            return try{
                val control=File(cache,"raw-guide195-control").isFile
                val live=File(cache,"raw-guide195").isFile
                when{live && control->0;control->1;live->2;AUTO197->3;else->0}
            }catch(_:SecurityException){0}
        }
        internal fun forColor(arm:Int,color:ColorLayer):RawGuide195? {
            if(arm==3){
                val look=color.aes?:return null
                if(!AUTO197 || !RawSpool145.ordinary255 || look.style==null ||
                    look.strength !in 0f..1f || look.localStrength !in 0f..1f)return null
            }
            if(arm !in 1..3 || !color.adjust.isNeutral || color.aes?.active!=true ||
                color.skinGuard?.active==true || color.staticBase?.active==true)return null
            val cube=when(color.source){
                ColorSource.CUBE->ColorPipeline.readCube(color)
                ColorSource.NONE->null
                else->return null
            }
            return RawGuide195(arm,cube)
        }
    }
    // This handoff does not reserve more RAM than the previous Bitmap path.
    // The existing Aes admission, lease and per-dispatch checks are still mandatory.
    internal fun allow197(p:JpegPacket76.Pressure,heap:Long)=p.backlog==0L && RawSpool145.idle187(p,heap)
    internal fun forward197()=arm==2 || (arm==3 &&
        allow197(ExportPressure.packetPressure76(),RenderMemory.remainingHeap()))
    private val owner=Thread.currentThread()
    private var src:Bitmap?=null
    private var staged:IntArray?=null
    private var copied=0L;private var packed=0L;private var declines=0
    private var hits=0L;private var misses=0L
    var readNs=0L;var lookNs=0L;var rowsNs=0L
    private var cubeNs=0L
    // Called only after the last correction in the existing private, nonpersistent GPU owner.
    fun take(source:Bitmap,data:IntArray):Boolean {
        if(owner!==Thread.currentThread() || source!==src || staged!=null ||
            source.width.toLong()*source.height!=data.size.toLong() ||
            !LookSpool.opaque18(data,data.size))return false
        staged=data
        return true
    }

    fun transform(b:Bitmap,top:Int,w:Int,h:Int,base:BaseColorRuntime.Prepared,color:ColorLayer,
                  gl:RawAes147,publish:(IntArray)->Unit):Bitmap {
        check((arm==2 || arm==3) && owner===Thread.currentThread() && gl.forward195==null &&
              src==null && staged==null && base.guide147===gl)
        val prior=gl.bands
        src=b
        gl.forward195=this
        val out:Bitmap
        val words:IntArray?
        try{
            out=base.apply(color,b,0,top,w,h)
            words=staged
        }finally{gl.forward195=null;src=null;staged=null}
        if(words==null){
            // If the GL handoff refused the strip, BaseColor returned a completed real Bitmap.
            declines++
            if(lut==null)return out
            try{return lut.apply(out)}finally{if(out!==b && !out.isRecycled)out.recycle()}
        }
        // A callback followed by a failed GL completion cannot pass the source placeholder on.
        if(out!==b || gl.bands!=prior+1L){
            if(out!==b && !out.isRecycled)out.recycle()
            throw AesRetryWholeImage()
        }
        val start=if(arm==2)System.nanoTime()else 0L
        if(lut!=null){
            // Reserve the memo from a fraction of the two old CubeLut.blend array allowances.
            val memo=if(words.size*4L>=PhotoCubeMemo.RESERVED_BYTES)PhotoCubeMemo(lut) else null
            var i=0
            for(y in 0 until b.height){
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                if(y%16==0)base.checkpoint()
                val end=i+w
                while(i<end){
                    val p=words[i]
                    words[i]=memo?.packedExact(p)?:lut.packedExact(p)
                    i++
                }
            }
            if(arm==2){
                hits+=memo?.hits?:0L
                misses+=memo?.misses?:words.size.toLong()
            }
        }
        if(arm==2)cubeNs+=System.nanoTime()-start
        packed+=words.size
        // Caller shares the same corrected words with rows44 and the CRC spool, in that order.
        publish(words)
        return b
    }
    fun report(gl:RawAes147){
        copied=gl.cpu+gl.guards+gl.gpu-packed
        try {
            Log.i("NLinkNikonRaw","RAW195 arm="+arm+" packed="+packed+" bitmap="+copied+
                " declined="+declines+(if(arm==3)"" else
                " hits="+hits+" misses="+misses+" readNs="+readNs+
                " lookNs="+lookNs+" aesNs="+gl.aesNs+" cubeNs="+cubeNs+" rowsNs="+rowsNs))
        }catch(_:RuntimeException){/* Observations never affect the export. */}
    }
}
