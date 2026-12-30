package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.BuildConfig
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/** A single-pass attempt using the same quantisation repair as the guided Aes prefix.
 * Only the prepared Aes stage changes. No disk spool or photographic LUT fusion.
 * The camera, source, borrowed field and epoch are checked by Public158 on both sides.
 */
internal class RawDirect229 private constructor(
    private val base:BaseColorRuntime.Prepared, private val pixels:Long
):AutoCloseable {
    companion object {
        internal fun enabled(cache:File):Boolean=try {
            val marker=File(cache,"raw-direct229")
            Files.isRegularFile(marker.toPath(),LinkOption.NOFOLLOW_LINKS) && marker.length()==0L
        }catch(_:SecurityException){false}
        internal fun accepts(recipe:FinishRecipe,base:BaseColorRuntime.Prepared):Boolean {
            val c=recipe.color
            return RawAes147.ARM==2 && BuildConfig.BUILD_TYPE=="preview" &&
                RawSpool145.privateField225(recipe,ExportPerf.current()!=null,base.exportRoute) &&
                recipe.export.format==StillFormat129.JPEG && !BasicTone.needsGuide(c.adjust.basic) &&
                (c.source==ColorSource.NONE || c.source==ColorSource.CUBE && c.cubeSha256.matches(Regex("[a-fA-F0-9]{64}"))) &&
                base.prediction!=null && base.cube==null && base.permitsRawTail215 &&
                base.preview25==null && base.posed25==null && base.prefix45==null &&
                base.skin44==null && base.guide147==null
        }
        internal fun room(w:Int,h:Int,rows:Int,spare:Long):Boolean {
            if(w<=0 || h<=0 || rows<=0 || spare<0 || w.toLong()*h>100_000_000L)return false
            val cells=w.toLong()*minOf(rows,h)
            // Existing raster + mixer already reserved. Require the entire regular
            // guard budget plus two band-sized copies before any lease or upload.
            return RawAes147.denial(cells,spare-8L*cells,QueuedMonitorPressure.PASSIVE,true)==null
        }
        fun open(recipe:FinishRecipe,w:Int,h:Int,rows:Int,spare:Long):RawDirect229? {
            val base=BaseColorRuntime.current(recipe.color)?:return null
            if(base.public158?.take229(recipe.color,base,w,h)!=true || !accepts(recipe,base))return null
            val heap=RenderMemory.remainingHeap()
            val free=minOf(spare,heap)
            val pressure=ExportPressure.packetPressure76()
            if(!room(w,h,rows,free) || pressure.backlog!=0L || !RawSpool145.idle187(pressure,heap)){
                log("declined spare=$free pressure="+pressure.status)
                return null
            }
            return RawDirect229(base,w.toLong()*h).also { base.guide147=it.guard }
        }
        private fun log(body:String){
            try{android.util.Log.i("NLinkNikonRaw","DIRECT229 "+body)}catch(_:RuntimeException){}
        }
    }
    private val guard=RawAes147(2).also{ it.strict229=true }
    private var closed=false
    private var complete=false
    fun finish(){
        base.checkpoint()
        if(closed || base.guide147!==guard || guard.gpu+guard.guards+guard.cpu!=pixels ||
            (guard.bands>0 && guard.cpu!=0L))throw AesRetryWholeImage()
        complete=true
    }
    override fun close(){
        if(closed)return
        closed=true
        if(base.guide147===guard)base.guide147=null
        guard.close()
        log("checked="+(if(complete)1 else 0)+" pixels=$pixels gpu="+guard.gpu+
            " repaired="+guard.guards+" cpu="+guard.cpu+" bands="+guard.bands+" reason="+guard.why)
    }
}
