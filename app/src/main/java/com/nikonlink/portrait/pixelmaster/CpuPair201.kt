package com.nikonlink.portrait.pixelmaster

import com.nikonlink.app.camera.gallery.studio.finish.ExportPressure
import com.nikonlink.app.camera.gallery.studio.finish.JpegPacket76
import com.nikonlink.app.camera.gallery.studio.finish.QueuedMonitorPressure
import com.nikonlink.app.camera.gallery.studio.finish.RenderMemory
import java.io.Closeable
import java.util.concurrent.CountDownLatch

/** One CPU body step. Only the owner reads request.cancel and commits the field.
 * Loss of the overlap permit parks at the next checkpoint until the owner joins.
 * An ORT call already running is drained, never duplicated or detached. */
internal class CpuPair201<T:AutoCloseable> private constructor(
    private val lease:Closeable,private val admitted:()->Boolean,compute:(()->Boolean)->T
):Closeable {
    private val owner=Thread.currentThread()
    private val join=CountDownLatch(1)
    @Volatile private var aborted=false
    private var result:T?=null
    private var failure:Throwable?=null
    private var next=0L
    var parked=false
        private set
    var elapsedNs=0L
        private set
    var joinNs=0L
        private set
    private fun stop():Boolean {
        if(aborted || owner.isInterrupted || Thread.currentThread().isInterrupted)return true
        if(join.count!=0L){
            val now=System.nanoTime()
            if(next==0L || now-next>=0){
                next=now+24_000_000L
                if(!safe(admitted)){
                    parked=true
                    join.await()
                }
            }
        }
        return aborted || owner.isInterrupted
    }
    private val thread=Thread({
        val t=System.nanoTime()
        try{
            if(stop())throw InterruptedException()
            result=compute(::stop)
        }catch(e:Throwable){failure=e}
        finally{elapsedNs=System.nanoTime()-t}
    },"nlink-body201")
    fun take(checkpoint:()->Unit):T {
        check(Thread.currentThread()===owner)
        checkpoint()
        val t=System.nanoTime()
        join.countDown()
        while(thread.isAlive){thread.join(25);checkpoint()}
        joinNs=System.nanoTime()-t
        checkpoint()
        failure?.let{throw it}
        return checkNotNull(result).also{result=null}
    }
    private var closed=false
    override fun close(){
        check(Thread.currentThread()===owner)
        if(closed)return
        closed=true
        aborted=true;join.countDown()
        var interrupted=false
        while(thread.isAlive)try{thread.join()}catch(_:InterruptedException){interrupted=true}
        try{result?.close();result=null}
        finally{lease.close();if(interrupted)Thread.currentThread().interrupt()}
    }

    companion object {
        private const val M=1048576L
        // 576 MiB full RAW allowance plus 768 MiB for the heavier simultaneous model path.
        // Use the existing process-wide CPU reservation; it excludes all graph siblings.
        const val CLAIM=1344L*M
        internal fun permits(p:JpegPacket76.Pressure,heap:Long,cpu:Boolean,reserved:Boolean):Boolean =
            cpu && p.held==(if(reserved)CLAIM else 0L) && p.slots>=2 && heap>=192L*M &&
                p.status==QueuedMonitorPressure.PASSIVE && p.backlog==0L && !p.low && p.thermal in 0..1 &&
                p.available>=(if(reserved)768L*M else CLAIM+768L*M)

        private fun safe(block:()->Boolean)=try{block()}catch(_:Exception){false}
        private fun room(reserved:Boolean)=permits(ExportPressure.packetPressure76(),
            RenderMemory.remainingHeap(),ExportPressure.allowRawOverlap101(),reserved)

        internal fun <T:AutoCloseable> start(compute:(()->Boolean)->T):CpuPair201<T>? {
            if(!safe{room(false)})return null
            val claim=try{ExportPressure.reserveRawAhead12(768*M)}catch(_:Exception){null}?:return null
            return launch(claim,{claim.stillFits() && room(true)},compute)
        }
        internal fun <T:AutoCloseable> launch(
            lease:Closeable,accept:()->Boolean,compute:(()->Boolean)->T
        ):CpuPair201<T>? {
            var transferred=false
            return try{
                if(!safe(accept))return null
                val pair=CpuPair201(lease,accept,compute)
                pair.thread.start()
                transferred=true
                pair
            }catch(_:SecurityException){null}
            catch(_:OutOfMemoryError){null}
            finally{if(!transferred)lease.close()}
        }
    }
}
