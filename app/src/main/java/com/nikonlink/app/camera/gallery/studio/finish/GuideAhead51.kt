package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap

/**
 * JPEG preparation only. While GuideWindow46 serves an existing window, its decoder stays idle.
 * Borrow that idle decoder for precisely one following whole window. Origins never move, and
 * close joins the sole reader before any fallback can reach the ordinary source.
 */
internal class GuideAhead51(
    private val plan: Plan,
    private val trace: ExportPerf.Trace,
    private val checkpoint: () -> Unit,
    private val permit: (Long) -> Boolean,
    private val async: Boolean,
    private val mayPrefetch: (Long,Long) -> Boolean,
    private val decode: (Int,Int) -> Bitmap?
) : AutoCloseable {
    internal data class Plan(val window: GuideWindow46.Plan,val budget:Long,val spare:Long)
    internal companion object {
        private const val PAD = 2L shl 20
        fun plan(w:Int,h:Int,rows:Int,context:Int,working:Long):Plan? {
            if(w !in 1..65500 || h !in 1..65500 || rows !in 8..128 || context !in 0..64)return null
            val keep=(24L shl 20)+32L*w*rows
            if(working<=keep+PAD)return null
            val cap=minOf((working-keep-PAD)/2,24L shl 20)
            val part=GuideWindow46.plan(w,h,rows,context,keep+cap)?:return null
            if(part.blockRows<=context || part.reserve>cap || part.blockRows+2*context>=h)return null
            return Plan(part,2*part.reserve+PAD,working-32L*w*rows-part.reserve)
        }
    }
    private val cfg=plan.window
    // The previous block already owns the right/bottom context up to the edge. If the
    // image ends in those context rows, GuideWindow46 never asks for another block.
    private val effective=cfg.height-cfg.context
    private val owner=Thread.currentThread()
    private val reader=RawGuideAhead15<Bitmap>(effective,cfg.blockRows,trace,checkpoint,
        { async && mayPrefetch(plan.spare,cfg.reserve+PAD) },
        { it.recycle() }){ start,end ->
        check(end==minOf(effective,start+cfg.blockRows))
        val lo=maxOf(0,start-cfg.context)
        val hi=minOf(cfg.height,start+cfg.blockRows+cfg.context)
        val t=System.nanoTime()
        val picture=decode(lo,hi)?:error("JPEG window unsupported")
        try {
            val cost=System.nanoTime()-t
            trace.count("guide51ReadNs",cost)
            if(Thread.currentThread()!==owner){
                trace.count("guide51WorkerReads",1)
                trace.count("guide51WorkerNs",cost)
            }
            // Do not schedule a second large decoder window if the first one exceeds
            // the capacity or introduces a different color or gain-map convention.
            if(picture.width!=cfg.width || picture.height!=hi-lo ||
                picture.allocationByteCount.toLong()>cfg.reserve ||
                picture.config!=Bitmap.Config.ARGB_8888 || picture.colorSpace?.isSrgb!=true ||
                (android.os.Build.VERSION.SDK_INT>=34 && picture.hasGainmap())) error("unsupported JPEG")
            picture
        }catch(t:Throwable){
            picture.recycle()
            throw t
        }
    }
    private val window=GuideWindow46(cfg,trace,checkpoint,{permit(plan.budget)}){lo,hi->
        val start=if(lo==0)0 else lo+cfg.context
        check(start<effective && hi==minOf(cfg.height,start+cfg.blockRows+cfg.context))
        val begin=System.nanoTime()
        val image=reader.take(start,minOf(effective,start+cfg.blockRows))
        trace.count("guide51RequestNs",System.nanoTime()-begin)
        image
    }
    private var closed=false
    fun read(top:Int,bottom:Int):Bitmap?{
        if(closed)return null
        return window.read(top,bottom)?:run {
            close()
            trace.count("guide51Fallback",1)
            null
        }
    }
    override fun close(){
        if(!closed){
            closed=true
            try{window.close()}finally{reader.close()}
        }
    }
}
