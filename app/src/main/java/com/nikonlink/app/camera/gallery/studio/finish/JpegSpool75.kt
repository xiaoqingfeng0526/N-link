package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/** Ticket-local sealed JPEG spool only. A single direct buffer remains owned by
 * LookSpool; take18/drain18 finish its worker before any owner operation on it. */
internal class JpegSpool75(
    private val width:Int, private val height:Int, private val rows:Int,
    private val trace:ExportPerf.Trace, private val permitted:()->Boolean
):AutoCloseable {
    companion object {
        fun extra(cells:Long):Long=if(cells in 1L..6_000_000L) 4L*cells+(2L shl 20) else 0L
        fun fits(working:Long,cost:Long,heap:Long)=working>=0L && heap>=working &&
            cost in 1L..(32L shl 20) && heap-working>=cost+(24L shl 20)
    }
    private val owner=Thread.currentThread()
    private val pool=Executors.newSingleThreadExecutor { task->
        Thread(task,"jpeg-spool75").apply{isDaemon=true}
    }
    private class Pending(val source:LookSpool,val top:Int,val n:Int,val pixels:IntArray)
    private var pending:Pending?=null
    private var closed=false
    private var enabled=true
    private var next=0
    init{require(width>0&&rows>0&&height>0&&extra(width.toLong()*rows)!=0L)}
    private fun owner(){ check(owner===Thread.currentThread()&&!closed) }
    private fun discard(){
        pending?.let {
            pending=null
            it.source.drain18()
            trace.count("spool75Discard",1L)
        }
    }
    fun read(source:LookSpool,top:Int,n:Int):IntArray{
        owner()
        val p=pending
        if(p!=null&&p.source===source&&p.top==top&&p.n==n){
            pending=null
            val ready=ExportPerf.measure(trace,"spool75Wait"){
                source.takeJpeg76(top,n,p.pixels)
            }
            if(ready){
                trace.count("spool75Taken",1)
                return p.pixels
            }
        }
        if(p!=null||next!=top){
            discard()
            enabled=false // non-monotone fallback retains the original reader
            trace.count("spool75Mismatch",1)
        }
        return IntArray(Math.multiplyExact(width,n)).also{
            source.read(top,n,it)
            trace.count("spool75Serial",1)
        }
    }
    fun next(source:LookSpool,top:Int,n:Int){
        owner()
        check(pending==null)
        next=top+n
        if(!enabled||n!=rows||next>=height)return
        if(!permitted()){trace.count("spool75Denied",1);return}
        val count=minOf(rows,height-next)
        val item=Pending(source,next,count,IntArray(Math.multiplyExact(width,count)))
        try{
            source.queueJpeg76(pool,next,count,item.pixels){read->
                trace.time("spool75Worker",read)
                trace.count("jpegNoAlpha76Pixels",item.pixels.size.toLong())
            }
        }catch(_:RejectedExecutionException){
            enabled=false
            trace.count("spool75Rejected",1L)
            return
        }
        pending=item
        trace.count("spool75Issued",1)
    }
    override fun close(){
        if(closed)return
        owner()
        var interrupted=false
        try{discard()}finally{
            closed=true
            pool.shutdown()
            while(!pool.isTerminated)try{pool.awaitTermination(50,TimeUnit.MILLISECONDS)}
            catch(_:InterruptedException){interrupted=true}
            if(interrupted)owner.interrupt()
        }
    }
    fun summary()= listOf("Issued","Taken","Serial","Denied","Mismatch","Discard","Rejected","Reserved")
        .joinToString(" "){"spool75"+it+"="+trace.value("spool75"+it)}
}
