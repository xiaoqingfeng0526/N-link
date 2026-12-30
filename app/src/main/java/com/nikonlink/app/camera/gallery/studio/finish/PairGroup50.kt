package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap

/** Diagnostic scheduling only. The existing ring/cached bands still own all image bytes.
 * A group ends before any following Basic shader. No extra fence, retry or deadline extension.
 * Feed must copy synchronously, as in the original path. The caller retires q on any failure. */
internal object PairGroup50 {
    fun run(
        h:Int, rows:Int, ring:Int, halo:Int, depth:Int, trace:ExportPerf.Trace,
        q:PairRead48, checkpoint:()->Unit, permitted:()->Boolean,
        window:(Int,Int,Int,(Bitmap,Int)->Unit)->Unit,
        guarded:((()->Boolean)->Boolean),
        feed:(Bitmap,Int)->Boolean
    ):Boolean {
        require(depth in 1..2 && h in 1..65536 && rows in 1..h && halo in 0..65536)
        // A first rendered row y requires y - halo ... . Before rendering it,
        // at most y + depth*rows + halo + (rows-1) source rows were fed.
        if(ring !in minOf(h,(depth+1)*rows+2*halo)..h)return false
        // Borrow only existing cached bitmaps. Never allocate pixel or result planes here.
        val refs=ArrayList<Bitmap>()
        var scheduled=0
        var fed=0
        fun ready():Boolean {
            checkpoint()
            if(permitted())return true
            trace.count("pair50GuardReject",1)
            return false
        }
        trace.count("pair50Activated",1)
        while(q.accepted<h) {
            val y=q.accepted
            val end=minOf(h,y+rows*depth)
            check(refs.isEmpty() && scheduled==fed)
            // Hold acceptance fixed: window() cannot retire a band it has just lent.
            var top=y
            while(top<end) {
                if(!ready())return false
                val n=minOf(rows,end-top)
                window(top,n,y){image,offset->
                    check(offset==scheduled && scheduled<h && image.height==minOf(rows,h-scheduled))
                    scheduled+=image.height
                    refs.add(image)
                }
                top+=n
            }
            check(q.accepted==y)
            trace.maximum("pair50PreparedRefPeak",refs.size.toLong())
            for(image in refs){
                if(!ready())return false
                check(!image.isRecycled)
                if(!feed(image,fed))return false
                fed+=image.height
                trace.count("pair50InputRows",image.height.toLong())
            }
            refs.clear()
            // Refuse to overwrite a single original row still used by the first result.
            check(fed==scheduled && fed>=minOf(h,end+halo) && fed-ring<=maxOf(0,y-halo))
            var next=y
            if(!guarded {
                while(next<end){
                    if(!ready())return@guarded false
                    val n=minOf(rows,end-next)
                    if(!q.submit(next,n))return@guarded false
                    trace.count("pair50PostRuns",1)
                    next+=n
                }
                depth==2 || q.drain()
            })return false
            check(q.accepted==end)
            trace.count("pair50Groups",1)
        }
        check(fed==h)
        return true
    }
}
