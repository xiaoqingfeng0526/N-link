package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import androidx.annotation.Keep
import java.util.concurrent.atomic.AtomicLong

/** Diagnostic only. Owns its own graphs on the existing export thread, replacing normal resident
 * and color sessions. Source windows stay in JpegStreaming until the encoder accepts those rows. */
@Keep
internal object PairColor48 {
    private val generations=AtomicLong()
    private external fun nativeCaps(context:Long):Long
    private external fun nativeOpen(context:Long,id:Long,w:Int,h:Int,rows:Int,ring:Int,
        clarity:Float,sharp:Float,post:FloatArray,pitch:Int,depth:Int):Int
    private external fun nativeOpenVec63(context:Long,id:Long,w:Int,h:Int,rows:Int,ring:Int,
        clarity:Float,sharp:Float,post:FloatArray,pitch:Int,depth:Int):Int
    private external fun nativeOpenSharp65(context:Long,id:Long,w:Int,h:Int,rows:Int,ring:Int,
        clarity:Float,sharp:Float,post:FloatArray,pitch:Int,depth:Int,vec:Boolean):Int
    private external fun nativeOpenColumn79(context:Long,id:Long,w:Int,h:Int,rows:Int,ring:Int,
        clarity:Float,sharp:Float,post:FloatArray,pitch:Int,depth:Int,vec:Boolean):Int
    private external fun nativeOpenThin75(context:Long,id:Long,w:Int,h:Int,rows:Int,ring:Int,
        clarity:Float,sharp:Float,post:FloatArray,pitch:Int,depth:Int,vec:Boolean):Int
    private external fun nativeFeed(id:Long,y:Int,bitmap:Bitmap):Int
    private external fun nativeSubmit(id:Long,y:Int,rows:Int,offset:Int):Boolean
    private external fun nativeKick73(id:Long):Boolean
    private external fun nativeRead(id:Long,first:IntArray,second:IntArray?):Boolean
    private external fun nativeRetire(id:Long):Boolean
    data class Report(val submitted:Int,val reads:Int,val accepted:Int,val recovered:Boolean)

    // Relative to one GPU output + one managed result already reserved. One prior aligned
    // band (primary+reference) may survive eviction until its matching encoder write.
    fun workingExtra(w:Int,rows:Int)=12L*w*rows+(1L shl 20)
    fun gpuExtra(w:Int,rows:Int)=4L*w*rows+8192L

    fun run(context:Long,w:Int,h:Int,rows:Int,ring:Int,detail:DevelopDetail,
            prepared:ExportColorGpu.Prepared,depth:Int,perf:ExportPerf.Trace,
            checkpoint:()->Unit,permitted:()->Boolean,
            window:(Int,Int,Int,(Bitmap,Int)->Unit)->Unit,
            guarded:((()->Boolean)->Boolean),
            sink:(PairRead48.Band,IntArray)->Unit):Report? {
        val post=prepared.post ?:return null
        if(context==0L || depth !in 1..2 || w !in 1..65536 || h !in 1..65536 || rows !in 1..h ||
            ring !in rows..h || prepared.reference || prepared.optical || prepared.base!=null ||
            detail.texture!=0f || detail.denoise!=0f || detail.colorNoise!=0f || detail.dehaze!=0f ||
            !detail.clarity.isFinite() || detail.clarity==0f || !detail.sharpness.isFinite() ||
            post.size !in 1915..4_000_000 || post[2]!=w.toFloat() || post[3]!=h.toFloat())return null
        val masks=post[1].toInt()
        if(masks !in 0..(post.size-1915)/24 || post[1]!=masks.toFloat() || post[16]!=0f ||
            (0 until masks).any{post[1915+24*it]==3f})return null
        checkpoint()
        if(!permitted())return null
        val caps=try{nativeCaps(context)}catch(_:UnsatisfiedLinkError){return null}
        val plan=PairRead48.admit(w,rows,(caps ushr 32).toInt(),caps and 0xffffffffL,8L*w*rows+8192)?:return null
        val id=generations.incrementAndGet()
        if(id<=0L)return null
        val halo=ExportPerf.measure(perf,"pair49OpenNs"){
            val vec=depth==2 && perf.value("pair50Prepare")==1L && perf.value("pair63Blocked")==1L
            if(depth==2 && perf.value("pair50Prepare")==1L && perf.value("pair65Sharp")==1L && detail.sharpness>0f) {
                val request75 = perf.value("pair75Thin")==1L
                val ready75 = if(request75) {
                    val try79 = !vec && perf.value("pair79Column")==1L
                    val halo79 = if(try79) {
                        val v=try { nativeOpenColumn79(context,id,w,h,rows,ring,detail.clarity,detail.sharpness,post,plan.pitch,depth,false) }
                            catch(_:UnsatisfiedLinkError) { 0 }
                        android.util.Log.i("NLinkRaw12Default","COLUMN79 epoch=$id w=$w h=$h rows=$rows halo=$v")
                        v
                    } else 0
                    val result=if(halo79>0)halo79 else try { nativeOpenThin75(context,id,w,h,rows,ring,detail.clarity,detail.sharpness,post,plan.pitch,depth,vec) }
                        catch(_:UnsatisfiedLinkError) { 0 }
                    android.util.Log.i("NLinkRaw12Default","THIN75 epoch=$id w=$w h=$h rows=$rows vec=$vec halo=$result")
                    result
                } else 0
                if(ready75>0)ready75 else try { nativeOpenSharp65(context,id,w,h,rows,ring,detail.clarity,detail.sharpness,post,plan.pitch,depth,vec) }
                catch(_:UnsatisfiedLinkError) { 0 }
            } else if(vec) {
                try { nativeOpenVec63(context,id,w,h,rows,ring,detail.clarity,detail.sharpness,post,plan.pitch,depth) }
                catch(_:UnsatisfiedLinkError) { 0 }
            } else nativeOpen(context,id,w,h,rows,ring,detail.clarity,detail.sharpness,post,plan.pitch,depth)
        }
        if(halo<=0)return null
        var retired=false
        try {
            perf.count("pair53Epoch",id)
            var bands=0
            var reads=0
            var fed=0
            var failed=false
            // Submit a completed group before PairRead48 allocates the output arrays.
            // Never issue Basic work between this flush and the existing guarded read.
            val early73 = depth==2 && perf.value("pair73Early")==1L
            val driver=object:PairRead48.Driver{
                override fun submit(epoch:Long,band:PairRead48.Band):Boolean {
                    val ok=ExportPerf.measure(perf,"pair49DispatchNs"){
                        nativeSubmit(epoch,band.y,band.rows,band.offset)
                    }
                    if(!ok)return false
                    bands++
                    if(early73 && (band.offset!=0 || band.y+band.rows==h)) {
                        if(!ExportPerf.measure(perf,"pair73KickNs"){ nativeKick73(epoch) })return false
                    }
                    if(perf.value("pair49FailAfterSubmit")==bands.toLong())return false
                    return true
                }
                override fun read(epoch:Long,first:IntArray,second:IntArray?):Boolean {
                    val ok=ExportPerf.measure(perf,"pair49ReadNs"){nativeRead(epoch,first,second)}
                    if(!ok)return false
                    reads++
                    perf.count("pair49CopiedBytes",4L*(first.size+(second?.size?:0)))
                    if(perf.value("pair49FailAfterRead")==reads.toLong())return false
                    return true
                }
                override fun retire(epoch:Long) { check(nativeRetire(epoch));retired=true }
            }
            val q=PairRead48(id,plan,h,driver,checkpoint,sink)
            q.use {
                if(perf.value("pair50Prepare")==1L){
                    val done=PairGroup50.run(h,rows,ring,halo,depth,perf,q,checkpoint,permitted,window,guarded){bmp,top->
                        check(bmp.width==w)
                        ExportPerf.measure(perf,"pair49FeedNs"){nativeFeed(id,top,bmp)}==bmp.height
                    }
                    if(done)q.finish()
                    check(q.accepted==h||!done&&q.accepted%rows==0)
                    return Report(bands,reads,q.accepted,!done)
                }
                var y=0
                while(y<h) {
                    checkpoint()
                    if(!permitted()){failed=true;break}
                    val n=minOf(rows,h-y)
                    window(y,n,q.accepted){bmp,top->
                        if(!failed) {
                            check(top==fed&&bmp.width==w&&bmp.height==minOf(rows,h-top))
                            if(ExportPerf.measure(perf,"pair49FeedNs"){nativeFeed(id,top,bmp)}==bmp.height)
                                fed+=bmp.height else failed=true
                        }
                    }
                    checkpoint()
                    if(failed||!permitted()||!guarded { q.submit(y,n)&&(depth==2||q.drain()) }) {
                        failed=true
                        break
                    }
                    y+=n
                }
                if(!failed)q.finish()
                check(q.accepted==h||failed&&q.accepted%rows==0)
                return Report(bands,reads,q.accepted,failed)
            }
        }finally{
            if(!retired)check(nativeRetire(id))
        }
    }
}
