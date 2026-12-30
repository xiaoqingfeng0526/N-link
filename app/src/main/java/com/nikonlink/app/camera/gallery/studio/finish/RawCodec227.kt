package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.BuildConfig
import java.io.File

/** Test-only switch on the verified, immutable packed RAW JPEG path.
 * Exactly one row block can be either queued OR being written. PNG, bitmap,
 * orientation and ordinary codec routes keep their existing policy.
 */
internal class RawCodec227(
    private val worker:QueuedBands101,private val allow:()->Boolean,
    private val checkpoint:()->Unit
):ExportBandSink {
    private var submitted=0
    private var async=true
    fun beforeBand(){
        if(async&&!allow())serial()
    }
    fun serial(){
        if(!async)return
        async=false
        worker.awaitRows227(submitted)
    }
    override fun write(pixels:IntArray,rows:Int) {
        // No second handoff until nativeWrite returned for the prior array.
        worker.awaitRows227(submitted)
        beforeBand()
        worker.write(pixels,rows)
        submitted+=rows
        if(!async)worker.awaitRows227(submitted)
    }
    override fun finish(){
        checkpoint()
        worker.finish()
        checkpoint()
    }
    override fun close()=worker.close()
    companion object {
        private const val MIB=1024L*1024
        // Retain 3 buffers budgeted upstream; require 2 more and stack margin
        // even though the codec has only one outstanding array.
        fun room(spare:Long,band:Long):Long {
            if(band !in 1..(100_000_000L*4) || spare<0)return 0
            val block=maxOf(band,MIB)
            return (spare-3*block-2*MIB).takeIf{it>=2*block}?:0
        }
        private fun allow(spare:Long,band:Long):Boolean {
            val free=minOf(room(spare,band),RenderMemory.remainingHeap())
            if(free<2*maxOf(band,MIB) || !RawTail192.idle())return false
            val gate=ExportPressure.gate(free,band,1)
            return gate.paceMs==0L && gate.waitingSlots==1
        }
        fun enabled(file:File,spare:Long,band:Long):Boolean {
            if(BuildConfig.BUILD_TYPE!="preview" || BuildConfig.NLINK_HTP14)return false
            val root=file.parentFile?:return false
            return try{File(root,"raw-encode227").isFile && allow(spare,band)}
            catch(_:SecurityException){false}
        }
        fun open(file:File,width:Int,height:Int,q:Int,span:RawSpan192?,spare:Long,band:Long,
                 checkpoint:()->Unit):RawCodec227 {
            val srgb=ScanlineSrgb11.active()
            val permit={allow(spare,band)}
            val worker=QueuedBands101(height,1,null,checkpoint,{1},"nlink-jpeg227"){
                ScanlineJpeg.open(file,width,height,q,srgb).job192(span)
            }
            return try{RawCodec227(worker,permit,checkpoint)}catch(t:Throwable){worker.close();throw t}
        }
    }
}
