package com.nikonlink.app.camera.gallery.studio.finish

import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.junit.Test

class JpegSpool75Test {
    @Test fun budgetIncludesPackedBandAndHeadroom(){
        val extra=JpegSpool75.extra(5504L*112)
        check(extra==4L*5504*112+(2L shl 20))
        check(JpegSpool75.extra(0)==0L && JpegSpool75.extra(Long.MAX_VALUE)==0L)
        val floor=12345L+extra+(24L shl 20)
        check(!JpegSpool75.fits(12345L,extra,floor-1))
        check(JpegSpool75.fits(12345L,extra,floor))
        check(!JpegSpool75.fits(Long.MAX_VALUE,extra,Long.MAX_VALUE))
    }
    private fun run(mode:String): ExportPerf.Trace {
        val tmp=Files.createTempDirectory("spool75-")
        val t=ExportPerf.Trace("F")
        val w=93;val h=41;val rows=8
        val owner=Thread.currentThread()
        fun band(y:Int)=IntArray(w*minOf(rows,h-y)){i->-16777216 or ((i+y*w)*97573)}
        var calls=0
        try {
            checkNotNull(LookSpool.open(tmp,w,h,rows,4L*w*h){
                if(Thread.currentThread()!==owner&&mode=="cancel")throw CancellationException("stop75")
            }).use{spool->
                for(y in 0 until h step rows)spool.append(y,minOf(rows,h-y),band(y))
                spool.finish()
                JpegSpool75(w,h,rows,t){mode!="pressure"|| (++calls%2==0)}.use{ahead->
                    val keys=if(mode=="seek")listOf(0,16,8,24,32,40) else (0 until h step rows).toList()
                    for(y in keys){
                        val n=minOf(rows,h-y)
                        check(ahead.read(spool,y,n).contentEquals(band(y)))
                        ahead.next(spool,y,n)
                        if(mode=="drop")break
                    }
                }
                if(mode=="all"||mode=="pressure")check(spool.readBytes==4L*w*h)
            }
        }finally{
            Files.delete(tmp) // rejects any leaked spool
        }
        return t
    }
    @Test fun fullAndPartialFinalBands(){
        val t=run("all")
        check(t.value("spool75Taken")==5L&&t.value("spool75Serial")==1L)
    }
    @Test fun backpressureKeepsEveryPixel(){
        val t=run("pressure")
        check(t.value("spool75Taken")==2L&&t.value("spool75Denied")==3L)
    }
    @Test fun seekDropsStaleBandAndRevertsToSerial(){
        val t=run("seek")
        check(t.value("spool75Discard")==1L&&t.value("spool75Taken")==0L)
    }
    @Test fun cancellationPropagatesAndReleasesFile(){
        val e=runCatching{run("cancel")}.exceptionOrNull()
        check(e is CancellationException&&e.message=="stop75")
    }
    @Test fun closeJoinsPendingRead(){
        val t=run("drop")
        check(t.value("spool75Issued")==1L&&t.value("spool75Discard")==1L)
    }

    @Test fun mixedRequestsNeverSupplyRawOpacity(){
        val root=Files.createTempDirectory("spool76-")
        val pool=java.util.concurrent.Executors.newSingleThreadExecutor()
        try{
            checkNotNull(LookSpool.open(root,2,2,1,16L){}).use { spool->
                val x=intArrayOf(-1,0x7f445566)
                val out=IntArray(2)
                spool.append(0,1,x);spool.append(1,1,intArrayOf(-1,-1));spool.finish()
                spool.queueJpeg76(pool,0,1,out){}
                check(spool.takeJpeg76(0,1,out)&&out.contentEquals(x))
                spool.queueJpeg76(pool,1,1,out){}
                check(spool.take18(1,1,out)==null)
                spool.queue18(pool,1,1,out){_,_->}
                check(!spool.takeJpeg76(1,1,out))
                spool.queue18(pool,0,1,out){_,_->}
                check(spool.take18(0,1,out)==false)
                spool.queue18(pool,1,1,out){_,_->}
                check(spool.take18(1,1,out)==true)
            }
        }finally{pool.shutdownNow();Files.delete(root)}
    }
}
