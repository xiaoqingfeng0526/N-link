package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.BuildConfig
import java.io.Closeable
import java.util.concurrent.CancellationException

/** Optional second pass only. Caller already proved opaque, checksummed, source-oriented packed pixels.
 * Marker 0: exact Basic+HSL on owner/lanes. Alpha 1: exact HSL on the validated Basic bytes.
 * Alpha 255: final HSL. The source is untouched until readback, validation and the cancellation gate. */
internal class RawGpu194(
    private val plan:Plan,private val guide:BasicTone.Guide,private val adjust:BasicAdjust,
    private val color:LumenColor,private val make:()->Driver={RawCompute194()}
):Closeable {
    /** A failed bind-back leaves the owner in an unknown EGL state. Never return its marks. */
    class Lost195(cause:Throwable?=null):IllegalStateException("RAW194 EGL context unavailable",cause)
    interface Driver:Closeable {
        fun open(plan:Plan,guide:BasicTone.Guide,adjust:BasicAdjust,recipe:LumenColor.GpuRecipe)
        fun compute(input:IntArray,top:Int,n:Int,marks:IntArray,stats:Stats,check:()->Unit)
    }
    class Stats {
        var upload=0L;var issue=0L;var wait=0L;var read=0L
    }
    class Plan(val arm:Int,val cells:Int,val heap:Long,val gpu:Long)
    companion object {
        internal fun current195(block:()->Unit,restore:()->Boolean){
            var primary:Throwable?=null
            try{block()}catch(t:Throwable){primary=t;throw t}
            finally{
                val loss=try{if(restore())null else Lost195()}catch(t:Throwable){Lost195(t)}
                if(loss!=null){
                    val first=primary
                    if(first is CancellationException || first is InterruptedException || first is Error){
                        first.addSuppressed(loss)
                    }else{
                        if(first!=null)loss.addSuppressed(first)
                        throw loss
                    }
                }
            }
        }
        // Only the original-spool caller may request automatic mode. Legacy probes
        // still need their explicit arm, and a CPU retry must never reactivate GL.
        fun spoolArm215(output:java.io.File,prepared:BaseColorRuntime.Prepared?):Int {
            if(!RawSpool145.ordinary255 || prepared?.permitsRawTail215!=true)return 0
            val dir=output.parentFile?:return 0
            if(BuildConfig.BUILD_TYPE!="preview")return 2
            return try {
                if(java.io.File(dir,"raw-tail215-cpu").isFile)return 0
                val audit=java.io.File(dir,"raw-tail194-audit").isFile
                val live=java.io.File(dir,"raw-tail194-live").isFile
                if(audit || live)arm(output) else 2
            }catch(_:SecurityException){0}
        }
        // Include both image edges, the ends of every band, and a moving interior
        // lattice. A constant-stride audit alone can miss entire columns. The
        // shader's per-pixel guard is still mandatory for every other pixel.
        // Compute the next audit column only when an audit position has been reached.
        // The GPU marker is still checked for every pixel, including unsampled columns.
        internal inline fun scan219(
            marks:IntArray,w:Int,top:Int,n:Int,full:Boolean,
            checkpoint:(Int)->Unit,
            checkMark:(offset:Int,x:Int,absoluteY:Int,value:Int)->Unit
        ):Long {
            var basic=0
            var hsl=0
            var offset=0
            for(row in 0 until n){
                if(row and 7==0)checkpoint(row)
                val absoluteY=top+row
                val stride=when{
                    full || absoluteY==0 -> 1
                    row==0 || row==n-1 -> 64
                    else -> 512
                }
                // First interior position strictly after x=0. Row edges are always sampled.
                val first=1+((-1-absoluteY*73-top*17-(top ushr 5)*31) and (stride-1))
                var next=0
                for(x in 0 until w){
                    val v=marks[offset]
                    if(v ushr 24!=255){
                        if(v==0)basic++ else if(v ushr 24==1)hsl++ else return -1L
                    }
                    if(x==next){
                        if(v!=0)checkMark(offset,x,absoluteY,v)
                        next=minOf(w-1,if(x==0)first else x+stride)
                    }
                    offset++
                }
            }
            return (basic.toLong() shl 32) or hsl.toLong()
        }
        internal fun sample215(x:Int,row:Int,w:Int,top:Int,n:Int):Boolean =
            x==0 || x==w-1 || (row==0 && top==0) ||
            ((x + (row+top)*73 + top*17 + (top ushr 5)*31) and (if(row==0 || row==n-1)63 else 511))==0

        // Local disposable Preview trials only. 0 stock, 1 compare every pixel, 2 sparse validation.
        fun arm(file:java.io.File):Int {
            if(BuildConfig.BUILD_TYPE!="preview" || !file.name.startsWith("finish-raw-graph-"))return 0
            val dir=file.parentFile?:return 0
            return try{
                val audit=java.io.File(dir,"raw-tail194-audit").isFile
                val live=java.io.File(dir,"raw-tail194-live").isFile
                when{audit==live->0;audit->1;else->2}
            }catch(_:SecurityException){0}
        }
        internal fun plan(w:Int,rows:Int,edit:DevelopColor,free:Long,arm:Int):Plan? {
            if(arm !in 1..2 || !RawSpool145.ordinary255 || w<1 || rows<1 || edit.neutral ||
                edit.monochrome || !edit.curves.neutral || !edit.grading.neutral)return null
            val count=w.toLong()*rows
            if(count !in 1..2_000_000L)return null
            // One host output array, one direct upload buffer, <=512² packed guide floats + tables.
            val heap=8L*count+(3L shl 20)
            return if(free>=heap)Plan(arm,count.toInt(),heap,8L*count+(10L shl 20)) else null
        }
    }

    private val owner=Thread.currentThread()
    private var lease:ExportPressure.RenderLease?=null
    private var driver:Driver?=null
    private var result:IntArray?=null
    private var closeReason="ok"
    private var stopped=false
    private val stats=Stats()
    private var openNs=0L;private var auditNs=0L;private var setupAttempts=0
    private var bands=0;private var pixels=0L;private var basic=0L;private var hsl=0L
    private var verified=0L;private var wrong=0L;private var cpuBands=0
    private var invalid=0L
    private fun budget()=RawTail192.idle() && lease?.stillFits()==true
    private fun stop(reason:String):IntArray?{
        closeReason=reason
        // Sparse verification did not prove every earlier band. Once a real parity
        // or marker failure is seen, discarding just the current band is unsafe.
        if(plan.arm==2 && bands>0 && (reason=="parity" || reason=="marker")){
            throw AesRetryWholeImage()
        }
        close()
        return null
    }
    // Both callbacks are from the owning thread. A callback exception must never become a silent CPU success.
    fun band(top:Int,n:Int,input:IntArray,checkpoint:()->Unit,
             exact:(source:Int,x:Int,y:Int,basicOnly:Boolean)->Int):IntArray? {
        check(Thread.currentThread()===owner)
        if(stopped){cpuBands++;return null}
        val w=guide.sourceWidth
        require(top>=0 && n in 1..guide.sourceHeight-top && w.toLong()*n==input.size.toLong())
        if(input.size>plan.cells)return stop("capacity")
        var callback:Throwable?=null
        fun ping(){
            try{
                checkpoint()
                if(owner.isInterrupted)throw InterruptedException()
            }catch(t:Throwable){callback=t;throw t}
            if(!budget())throw Retire194()
        }
        val marks=try{
            if(driver==null){
                val started=System.nanoTime()
                setupAttempts++
                lease=ExportPressure.reserveGraph(ExportPressure.RenderBudget(plan.heap,plan.gpu),null,"RawTail194")
                    ?:return stop("lease")
                ping()
                val rgb=color.gpuRecipe()
                if(rgb.flags!=1)return stop("color")
                val gl=make()
                driver=gl
                gl.open(plan,guide,adjust,rgb)
                result=IntArray(plan.cells)
                openNs+=System.nanoTime()-started
            }
            ping()
            val out=requireNotNull(result)
            requireNotNull(driver).compute(input,top,n,out,stats,::ping)
            ping()
            out
        }catch(t:Throwable){
            callback?.let{first->
                if(first!==t && t is Lost195) first.addSuppressed(Lost195(t.cause))
                throw first
            }
            if(t is Error && t.suppressed.any{it is Lost195})throw t
            when(t){
                is CancellationException,is InterruptedException,is Lost195->throw t
                is Retire194 ->return stop("pressure")
                is RuntimeException,is LinkageError,is OutOfMemoryError->return stop(t.javaClass.simpleName)
                else->throw t
            }
        }
        val started=System.nanoTime()
        val counts=scan219(marks,w,top,n,plan.arm==1,{
            checkpoint()
            if(owner.isInterrupted)throw InterruptedException()
        }){offset,x,y,v->
            verified++
            val cpu=exact(input[offset],x,y,v ushr 24==1)
            if((v or -16777216)!=cpu)wrong++
        }
        if(counts<0L){invalid++;return stop("marker")}
        val r=counts ushr 32
        val l=counts and 0xffffffffL
        auditNs+=System.nanoTime()-started
        if(wrong!=0L)return stop("parity")
        if(!budget())return stop("pressure")
        bands++;pixels+=input.size;basic+=r;hsl+=l
        return marks
    }
    override fun close(){
        check(Thread.currentThread()===owner)
        if(stopped)return
        stopped=true
        try{driver?.close()}finally{driver=null;result=null;lease?.close();lease=null}
    }
    private class Retire194:RuntimeException()
    fun report()=" RAW194 mode="+plan.arm+" open="+setupAttempts+" openNs="+openNs+" glBands="+bands+
        " glPixels="+pixels+" fullCpu="+basic+" hslCpu="+hsl+" direct="+(pixels-basic-hsl)+
        " verified="+verified+" wrong="+wrong+" invalid="+invalid+" auditNs="+auditNs+
        " cpuAfter="+cpuBands+" state="+closeReason+" uploadNs="+stats.upload+" issueNs="+stats.issue+
        " waitNs="+stats.wait+" readNs="+stats.read
}
