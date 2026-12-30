package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.app.BuildConfig

/**
 * One first-pass Aes session. No ownership of the source, the spool or the final LUT.
 * This is not the general exportRoute: a refused band may not roll back a ticket.
 */
internal class RawAes147 internal constructor(private val arm:Int) : AutoCloseable {
    companion object {
        const val ARM=2 // 0 off, 1 CPU control, 2 guarded Aes GLES
        fun begin(base:BaseColorRuntime.Prepared?,spooled:Boolean,ordinary:Boolean):RawAes147? {
            if(ARM !in 1..2 || !RawSpool145.ordinary255 || !spooled || !ordinary ||
                ExportPerf.current()!=null || base==null || base.prediction==null || base.cube!=null ||
                base.exportRoute.gpu || base.exportRoute.ready || base.skin44!=null || base.prefix45!=null ||
                base.preview25!=null || base.guide147!=null) return null
            return RawAes147(ARM)
        }
        fun denial(pixels:Long,heap:Long,pressure:QueuedMonitorPressure,canonical:Boolean):String?=when {
            !canonical || pixels !in 1L..1_500_000L -> "Geometry"
            heap < (32L shl 20)+24L*maxOf(pixels,35L) -> "Heap"
            pressure==QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED -> "Pressure"
            pressure==QueuedMonitorPressure.LATE -> "Late"
            else -> null
        }
    }
    internal var forward195:RawGuide195?=null
    // Per export. Only an admitted, idle, plain guided RAW JPEG defaults to channel repair.
    internal var mode246=0
        private set
    private var marked246=0L
    private var channels246=0L
    private var checked246=0L
    private var wrong246=0L
    internal var fixNs246=0L
    internal var full248=0L
        private set
    internal var yielded248=false
        private set
    internal var auto248=false
        private set
    internal fun configure246(dir:java.io.File?,idleJpeg248:Boolean=false){
        if(dir==null || arm!=2 || strict229 || !RawSpool145.ordinary255)return
        if(BuildConfig.BUILD_TYPE!="preview"){
            if(idleJpeg248){auto248=true;mode246=2}
            return
        }
        mode246=try{
            fun marker(name:String):Boolean {
                val p=java.io.File(dir,name).toPath()
                if(java.nio.file.Files.notExists(p,java.nio.file.LinkOption.NOFOLLOW_LINKS))return false
                if(!java.nio.file.Files.isRegularFile(p,java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    throw SecurityException("Unusable channel marker")
                return true
            }
            val audit=marker("raw-channel246-audit")
            val select=marker("raw-channel246")
            when{
                marker("raw-channel246-control") || (audit && select)->0
                audit->1
                select->2
                idleJpeg248->{auto248=true;2}
                else->0
            }
        }catch(_:SecurityException){0}
    }
    // Do not recompile or discard a completed prefix when monitoring starts. Decode
    // the same flags, but restore every guarded pixel from its original RGB until close.
    internal fun pressure248(pressure:QueuedMonitorPressure){
        if(mode246!=0 && pressure!=QueuedMonitorPressure.PASSIVE)yielded248=true
    }
    internal fun repair246(repair:AesRender.QuantizedBoundaryRepair,original:java.nio.IntBuffer,
                           pixels:IntArray,start:Int,rows:Int,width:Int,y:Int,probe:Boolean,checkpoint:()->Unit):Long {
        check(mode246 in 1..2)
        var used=0L;var lanes=0L;var wrong=0L
        val shadow=mode246==1 || probe
        val full=yielded248
        for(i in 0 until rows){
            if(i%8==0)checkpoint()
            val line=i*width
            val at=start+line
            for(col in 0 until width){
                val v=pixels[at+col]
                if(v ushr 24==255)continue
                check(v==0 || v ushr 24 in 9..15)
                val src=original[line+col]
                if(full){
                    pixels[at+col]=repair.pixelAt(src,col,y+i)
                    used++
                    continue
                }
                val proposal=repair.channels246(src,col,y+i,v)
                if(shadow){
                    val exact=repair.pixelAt(src,col,y+i)
                    if(proposal!=exact)wrong++
                    pixels[at+col]=exact
                }else pixels[at+col]=proposal
                used++
                lanes+=if(v==0 || src ushr 24!=255)3 else Integer.bitCount((v ushr 24) and 7)
            }
        }
        if(probe)check(wrong==0L)else if(full)full248+=used else{
            marked246+=used;channels246+=lanes;wrong246+=wrong
            if(shadow)checked246+=used
        }
        return used
    }
    internal var strict229=false
    private var gl:AesBandGpu.TicketSession?=null
    private var disabled=false
    internal var why="None"; private set
    internal var bands=0L; private set
    internal var gpu=0L; private set
    internal var guards=0L; private set
    internal var cpu=0L; private set
    internal var aesNs=0L
    private var ready=0L
    private var peak=0L
    internal fun readyChunk(ns:Long){ready++;peak=maxOf(peak,ns)}
    private var spent=0L
    private var count=0L
    private var sample=-1
    private var repaired=-1L
    internal fun probe(max:Int){sample=max}
    internal fun completed(n:Long){repaired=n}
    private fun retire(){
        disabled=true
        val old=gl
        gl=null
        old?.close()
    }
    fun stop(reason:String){
        if(disabled || arm!=2)return
        why=reason
        retire()
    }
    // Null means the caller still owns untouched input and must use its existing CPU transform.
    internal fun <T:Any> band(pixels:Long,reject:()->String?,draw:()->T?):T?{
        count++
        if(arm==2 && !disabled){
            val no=reject()
            if(no==null){
                val t=System.nanoTime()
                repaired=-1L
                val out=try{draw()}finally{spent+=System.nanoTime()-t}
                if(out!=null){
                    check(sample==0 && repaired in 0L..pixels)
                    bands++
                    gpu+=pixels-repaired
                    guards+=repaired
                    return out
                }
                stop(if(sample>0)"Parity" else "Declined")
            }else stop(no)
        }
        // Direct JPEG has no CRC-sealed prefix to prove a mixed-backend result.
        // The normal owner must discard its partial file before the single CPU retry.
        if(strict229 && bands>0L)throw AesRetryWholeImage()
        cpu+=pixels
        return null
    }
    fun apply(src:Bitmap,params:AesCoefficients,look:AesLook,x:Int,y:Int,w:Int,h:Int,
              checkpoint:()->Unit):Bitmap? {
        val n=src.width.toLong()*src.height
        return band(n,{
            checkpoint()
            val pressure=ExportPressure.readyAesDecision().pressure
            pressure248(pressure)
            denial(n,RenderMemory.remainingHeap(),pressure,
                x==0 && y>=0 && w==src.width && y.toLong()+src.height<=h &&
                src.config==Bitmap.Config.ARGB_8888 && src.colorSpace?.isSrgb==true &&
                (android.os.Build.VERSION.SDK_INT<34 || !src.hasGainmap()))
        }){
            val engine=gl?:AesBandGpu.TicketSession(params,
                AesColorRoute(gpu=true,ready=true,quantMilliCode=12,join=false).also{it.guard147=this},
                false).also{gl=it}
            engine.render(src,look,x,y,w,h,checkpoint,false)
        }
    }
    override fun close(){
        retire()
        if(BuildConfig.BUILD_TYPE=="preview")try{
            android.util.Log.i("NLinkNikonRaw","AES147 arm=$arm bands=$count returned=$bands gpu=$gpu"+
                " guard=$guards cpu=$cpu probe=$sample reason=$why drawNs=$spent aesNs=$aesNs ready=$ready peakNs=$peak"+
                " mode246=$mode246 marked246=$marked246 channels246=$channels246 checked246=$checked246 wrong246=$wrong246 fixNs246=$fixNs246"+
                " auto248=$auto248 yielded248=$yielded248 full248=$full248")
        }catch(_:RuntimeException){/* advisory */}
    }
}
