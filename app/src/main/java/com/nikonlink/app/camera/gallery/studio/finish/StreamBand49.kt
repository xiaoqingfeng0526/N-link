package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap

/**
 * Narrow diagnostic stage of JpegStreaming. Source stays in its existing bounded rolling
 * cache through the last accepted row. No unverified row may leave this stage.
 * A codec/scanline/callback exception escapes; only an explicit GPU refusal resumes on CPU.
 */
internal object StreamBand49 {
    fun <B:Any> attempt(
        fileContext:Long,w:Int,h:Int,rows:Int,pad:Int,detail:DevelopDetail,
        prepared:ExportColorGpu.Prepared,depth:Int,trace:ExportPerf.Trace,
        cache:MutableMap<Int,B>,take:(Int,Int)->B,bitmap:(B)->Bitmap,drop:(B)->Unit,
        checkpoint:()->Unit,allow:()->Boolean,pace:()->Unit,
        stage:((Int,Int,Boolean)->Unit),guarded:((()->Boolean)->Boolean),
        sink:(IntArray,Int,Int)->Unit
    ):Int {
        check(cache.isEmpty())
        val ring=minOf(h,3*rows+2*pad)
        var delivered=0
        val report=PairColor48.run(fileContext,w,h,rows,ring,detail,prepared,depth,trace,
            checkpoint,allow,{y,n,accepted,feed->
                check(accepted==delivered)
                val floor=(maxOf(0,accepted-pad)/rows)*rows
                val bottom=minOf(h,y+n+pad)
                val needed=ExactJpegRows11.needed(maxOf(y-pad,0),bottom,h,rows)
                var delayed:(()->Unit)?=null
                ExportPerf.measure(trace,"consumeSourceWindowWall"){
                    for(k in cache.keys.toList())if(k<floor)drop(cache.remove(k)!!)
                    for(k in needed){
                        val old=cache[k]
                        if(old!=null)continue
                        checkpoint()
                        val end=minOf(h,k+rows)
                        val fresh=take(k,end)
                        cache[k]=fresh
                        trace.count("pair49FedSourcePixels",w.toLong()*(end-k))
                        if(k==needed.last&&bottom<h&&trace.value("jpegPrefeed21")==1L)
                            delayed={feed(bitmap(fresh),k)}
                        else feed(bitmap(fresh),k)
                    }
                    trace.maximum("pair49PeakCachedBands",cache.size.toLong())
                }
                pace()
                if(y+n<h) {
                    val ny=y+n
                    val lo=maxOf(0,ny-pad)
                    val hi=minOf(h,ny+minOf(rows,h-ny)+pad)
                    ExactJpegRows11.needed(lo,hi,h,rows).singleOrNull{it !in cache}?.let {
                        stage(it,minOf(rows,h-it),depth==2 && y>accepted)
                    }
                }
                delayed?.invoke()
            },guarded,{band,pixels->
                check(delivered==band.y)
                sink(pixels,band.y,band.rows)
                delivered+=band.rows
            })
        if(report==null){
            check(delivered==0&&cache.isEmpty())
            trace.count("pair49Declined",1)
            return 0
        }
        check(report.accepted==delivered)
        trace.count("pair49Submitted",report.submitted.toLong())
        trace.count("pair49Readbacks",report.reads.toLong())
        trace.count("pair49AcceptedRows",report.accepted.toLong())
        if(report.recovered)trace.count("pair49ResumeCPU",1)
        return delivered
    }
}
