package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.util.Log
import com.nikonlink.app.camera.gallery.export.CubeLut
import java.util.concurrent.CancellationException

/** One owner per export. Never stores a frame in the prediction cache. */
internal class FormerGpu279(private val lut:CubeLut, private val strength:Float):AutoCloseable {
    private var device:RawCompute194?=null
    private var lease:ExportPressure.RenderLease?=null
    private var stopped:String?=null
    private var published=0L
    private var repairs=0L
    private var fallback=0L
    private var chunks=0
    // Two bounded staging buffers per export, reused across strips and released with the lease.
    private var staging:Pair<IntArray,IntArray>?=null
    private val stats=RawGpu194.Stats()

    private fun stop(reason:String) {
        stopped=reason
        val old=device
        device=null
        staging=null
        try { old?.close() } finally { lease?.close();lease=null }
    }
    private fun backend():RawCompute194? {
        if(stopped!=null)return null
        val pressure=ExportPressure.queuedMonitorPressure()
        if(pressure==QueuedMonitorPressure.LATE||pressure==QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED) {
            if(device!=null)stop("pressure")
            return null
        }
        device?.let {
            if(lease?.stillFits()==true)return it
            stop("memory")
            return null
        }
        if(lut.size!=17 || !lut.raw12FusionEligible() || RenderMemory.remainingHeap() < (16L shl 20)){
            stopped="budget-or-table"
            return null
        }
        lease=ExportPressure.reserveGraph(ExportPressure.RenderBudget(4L shl 20,8L shl 20),
            ExportPerf.current(),"Former279")?:return null
        return RawCompute194().also { device=it;it.openFormer(CELLS,lut.gpuEntries(),strength) }
    }
    // Never catch a cancellation or a source-identity failure as a recoverable GPU error.
    fun blend(src:Bitmap,checkpoint:()->Unit):Bitmap {
        val count=src.width*src.height
        var callbackError:Throwable?=null
        val poll:()->Unit={
            try { checkpoint();if(Thread.currentThread().isInterrupted)throw InterruptedException() }
            catch(t:Throwable){callbackError=t;throw t}
        }
        poll()
        try {
            val driver=backend()
            if(driver!=null) {
                val rows=CELLS/src.width
                require(rows>0)
                val (input,out)=staging?:(IntArray(CELLS) to IntArray(CELLS)).also{staging=it}
                var fix=0L
                val dst=Bitmap.createBitmap(src.width,src.height,Bitmap.Config.ARGB_8888)
                try {
                    var y=0
                    while(y<src.height) {
                        val h=minOf(rows,src.height-y)
                        val n=src.width*h
                        src.getPixels(input,0,src.width,0,y,src.width,h)
                        driver.former(input,out,0,n,stats,poll)
                        val m=validate(lut,strength,input,out,0,n,chunks,poll)
                        if(m<0) {
                            // Never publish previously sampled strips after a parity failure.
                            if(published>0L)throw AesRetryWholeImage()
                            error("sample mismatch")
                        }
                        dst.setPixels(out,0,src.width,0,y,src.width,h)
                        fix+=m
                        y+=h
                        chunks++
                    }
                    poll()
                }catch(t:Throwable){dst.recycle();throw t}
                published+=count-fix
                repairs+=fix
                return dst
            }
        } catch(e:RuntimeException) {
            callbackError?.let{throw it}
            if(e is CancellationException || e is RawGpu194.Lost195 || e is AesRetryWholeImage)throw e
            stop(e.javaClass.simpleName)
        }
        poll()
        fallback+=count
        return lut.blend(src,strength)
    }
    override fun close(){
        val reason=stopped?:"none"
        stop("closed")
        ExportPerf.current()?.let{it.count("formerGpuPixels",published);it.count("formerRepairPixels",repairs);it.count("formerCpuPixels",fallback)}
        Log.i("NLinkFormer279","gpu=$published repair=$repairs cpu=$fallback chunks=$chunks reason=$reason uploadNs="+
            stats.upload+" issueNs="+stats.issue+" waitNs="+stats.wait+" readNs="+stats.read)
    }
    companion object {
        private const val CELLS=524288
        /** Zero is the repair marker. Non-opaque pixels also take the reference path.
         * Inspect every marker and audit the first/last samples plus a rotating lattice. */
        internal fun validate(lut:CubeLut,strength:Float,input:IntArray,out:IntArray,start:Int,count:Int,
                              sequence:Int,poll:()->Unit):Int {
            var repairs=0
            val end=start+count
            for(i in start until end) {
                if((i and 65535)==0)poll()
                if(out[i]==0){
                    out[i]=lut.packedExact(input[i],strength)
                    repairs++
                } else if(out[i] ushr 24!=255 || input[i] ushr 24!=255)return -1
                else if(i==start || i==end-1 || ((i+sequence*73) and 511)==0) {
                    if(out[i]!=lut.packedExact(input[i],strength))return -1
                }
            }
            return repairs
        }
        const val SHADER="""#version 310 es
precision highp float;
precision highp int;
layout(local_size_x=128)in;
layout(std430,binding=0)readonly buffer Pixels{uint src[];};
layout(std430,binding=1)writeonly buffer Codes{uint dst[];};
layout(std430,binding=2)readonly buffer Grid{float grid[];};
layout(std430,binding=3)readonly buffer Table{float lut[];};
uniform int bandSize;
uniform float strength;
vec3 fetch3(ivec3 p){
    int k=3*(p.x+17*(p.y+17*p.z));
    return vec3(lut[k],lut[k+1],lut[k+2]);
}
void main(){
    int i=int(gl_GlobalInvocationID.x);
    if(i>=bandSize)return;
    uint word=src[i];
    if((word>>24u)!=255u){dst[i]=0u;return;}
    uvec3 rgb=uvec3(word>>16u,word>>8u,word)&uvec3(255u);
    vec3 p=vec3(grid[rgb.x],grid[rgb.y],grid[rgb.z]);
    ivec3 a=ivec3(p), b=min(a+ivec3(1),ivec3(16));
    vec3 t=p-vec3(a), s=vec3(1.0)-t;
    vec3 v=fetch3(a)*(s.x*s.y*s.z)+fetch3(ivec3(b.x,a.yz))*(t.x*s.y*s.z)
        +fetch3(ivec3(a.x,b.y,a.z))*(s.x*t.y*s.z)+fetch3(ivec3(b.xy,a.z))*(t.x*t.y*s.z)
        +fetch3(ivec3(a.xy,b.z))*(s.x*s.y*t.z)+fetch3(ivec3(b.x,a.y,b.z))*(t.x*s.y*t.z)
        +fetch3(ivec3(a.x,b.yz))*(s.x*t.y*t.z)+fetch3(b)*(t.x*t.y*t.z);
    v=clamp(v,0.0,1.0)*255.0;
    if(strength!=1.0)v=vec3(rgb)+strength*(v-vec3(rgb));
    // Recompute ambiguous rounding on the CPU, before handing off the band.
    if(any(isnan(v))||any(isinf(v))||any(lessThanEqual(abs(fract(v)-0.5),vec3(0.002)))){
        dst[i]=0u;return;
    }
    uvec3 result=uvec3(v+0.5);
    dst[i]=0xff000000u|(result.x<<16u)|(result.y<<8u)|result.z;
}
"""
    }
}
