package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/** Only opaque, CRC-verified, already posed post-Aes/CUBE rows enter here.
 * A single owner keeps source files, GL state, encoder, cancellation and publication.
 * Two workers can only touch assigned rows of an uncommitted band. */
internal class RawTail192 private constructor(
    private val guide:BasicTone.Guide, a:BasicAdjust, edit:DevelopColor, plan194:RawGpu194.Plan?, reuse242:Boolean
) : AutoCloseable {
    companion object {
        private val leased=AtomicBoolean()
        const val BYTES=10L shl 20 // three private 2 MiB memo tables, two 1 MiB stacks + margin
        fun permits(p:JpegPacket76.Pressure,heap:Long)=
            p.status==QueuedMonitorPressure.PASSIVE && p.backlog==0L && p.slots>=2 &&
            PortraitHost.fits120(BYTES,heap,p)
        fun idle()=permits(ExportPressure.packetPressure76(),RenderMemory.remainingHeap())
        fun open(guide:BasicTone.Guide,a:BasicAdjust,edit:DevelopColor,plan194:RawGpu194.Plan?=null,reuse242:Boolean=false):RawTail192? {
            if(!BasicTone.SelectiveScalar12.supports(a)||!idle()||Runtime.getRuntime().availableProcessors()<4 ||
                !leased.compareAndSet(false,true))return null
            var task:RawTail192?=null
            try{
                val instance=RawTail192(guide,a,edit,plan194,reuse242)
                task=instance
                check(instance.pool.prestartAllCoreThreads()==2)
                return instance
            }catch(t:Throwable){
                if(task!=null)task.close() else leased.set(false)
                if(t is OutOfMemoryError||t is SecurityException)return null
                throw t
            }
        }
    }

    private val owner=Thread.currentThread()
    private val w=guide.sourceWidth
    // The probe is admitted only with the explicit Preview diagnostic and the
    // same heap/backlog gates as the original three-lane tail.
    private val reused=if(reuse242 && plan194!=null)ColorReuse242.borrow(edit)else null
    private val op=if(edit.neutral)null else LumenColor(reused?.edit?:edit)
    private val gpu194=plan194?.let{RawGpu194(it,guide,a,requireNotNull(op))}
    private var lanes=Array(3){Lane(a,guide,op,reused?.tables?.get(it),reused?.lanes?.get(it))}
    private val pool=ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,ArrayBlockingQueue(2),{r->
        Thread(null,r,"nlink-raw-tail192",1L shl 20).apply{isDaemon=true;priority=Thread.NORM_PRIORITY-1}
    })
    private var retired=false
    private var closed=false
    private var hits=0
    private var core=0L
    private class Lane(a:BasicAdjust,g:BasicTone.Guide,private val op:LumenColor?,loan:LongArray?,private val counts:ColorReuse242.Counts?){
        private val scalar=BasicTone.SelectiveScalar12(a,g,true)
        private val stock=BasicTone.Operator(a,prepared=g)
        private val cache=loan?:if(op!=null) LongArray(1 shl 18) else null
        private fun byte(c:Double)=(c.coerceIn(0.0,1.0)*255).roundToInt()
        fun basic(incoming:Int,x:Int,y:Int):Int{
            val selected=scalar.opaqueOrStock(incoming,x,y)
            return if(selected!=0)selected else stock.pixel(incoming,x,y)
        }
        fun at(incoming:Int,x:Int,y:Int)=correct(basic(incoming,x,y))
        fun correct(argb:Int):Int{
            if(cache==null||op==null)return argb
            // Identical integer boundary and exact memo key to LumenColor.prepare.
            val rgb=argb and 0xffffff
            val slot=(rgb*0x9e3779b9.toInt()) ushr 14
            val memo=cache[slot]
            val found=(memo ushr 24).toInt()==rgb+1
            counts?.record(slot,found)
            if(found)return -16777216 or memo.toInt()
            val p=op.pixel((rgb ushr 16)/255.0,(rgb ushr 8 and 255)/255.0,(rgb and 255)/255.0)
            val value=(byte(p.r) shl 16) or (byte(p.g) shl 8) or byte(p.b)
            cache[slot]=((rgb+1L) shl 24) or value.toLong()
            return -16777216 or value
        }
    }

    fun render(top:Int,n:Int,checkpoint:()->Unit,load:()->IntArray?):IntArray? {
        check(owner===Thread.currentThread())
        if(retired)return null
        check(!closed)
        require(top>=0 && n in 1..guide.sourceHeight-top)
        checkpoint()
        if(owner.isInterrupted)throw InterruptedException()
        if(!idle()){retired=true;close();return null}
        val input=load()
        if(input==null){retired=true;close();return null}
        require(input.size.toLong()==w*n.toLong())
        if(!LookSpool.opaque18(input,input.size)){retired=true;close();return null}
        checkpoint()
        if(!idle()){retired=true;close();return null}
        val start=System.nanoTime()
        val marked=gpu194?.band(top,n,input,checkpoint){v,x,y,basicOnly->
            if(basicOnly)lanes[0].basic(v,x,y) else lanes[0].at(v,x,y)
        }
        if(gpu194!=null){checkpoint();if(!idle()){retired=true;close();return null}}
        val failed=AtomicReference<Throwable?>()
        val done=CountDownLatch(2)
        fun rows(i:Int) {
            try{
                val lane=lanes[i]
                for(j in i*n/3 until (i+1)*n/3){
                    if(failed.get()!=null)return
                    if(Thread.currentThread().isInterrupted)throw InterruptedException()
                    if(i==0&&j%4==0)checkpoint()
                    var at=j*w
                    if(marked==null){
                        for(x in 0 until w){input[at]=lane.at(input[at],x,top+j);at++}
                    }else for(x in 0 until w){
                        val result=marked[at]
                        input[at]=when{
                            result==0->lane.at(input[at],x,top+j)
                            result ushr 24==1->lane.correct(result or -16777216)
                            else->result
                        }
                        at++
                    }
                }
            }catch(e:Throwable){failed.compareAndSet(null,e)}
        }
        for(i in 1..2){
            try{pool.execute{try{rows(i)}finally{done.countDown()}}}
            catch(t:Throwable){failed.compareAndSet(null,t);done.countDown()}
        }
        rows(0)
        var interrupted=false
        while(done.count!=0L){
            try{if(!done.await(10,TimeUnit.MILLISECONDS)&&failed.get()==null)checkpoint()}
            catch(e:Throwable){
                if(e is InterruptedException)interrupted=true
                failed.compareAndSet(null,e)
            }
        }
        if(interrupted)owner.interrupt()
        failed.get()?.let{throw it}
        if(owner.isInterrupted)throw InterruptedException()
        checkpoint()
        core+=System.nanoTime()-start
        hits+=n
        return input
    }
    fun report()="RAW192 packedRows="+hits+" retired="+retired+" coreNs="+core+(gpu194?.report()?:"")
    internal fun discard242(){
        check(owner===Thread.currentThread())
        retired=true
        close()
    }
    override fun close(){
        check(owner===Thread.currentThread())
        if(closed)return
        closed=true
        var interrupted=false
        try{
            try{gpu194?.close()}finally{
                pool.shutdown()
                while(!pool.isTerminated)try{pool.awaitTermination(100,TimeUnit.MILLISECONDS)}
                    catch(_:InterruptedException){interrupted=true}
            }
        }finally{
            lanes=emptyArray()
            if(reused!=null && !interrupted && !retired && !owner.isInterrupted && hits==guide.sourceHeight){
                try {
                    android.util.Log.i("NLinkNikonRaw",reused.summary())
                    if(idle())ColorReuse242.recycle(reused)
                }catch(_:RuntimeException){ /* Optional counters do not control the render. */ }
            }
            leased.set(false)
            if(interrupted)owner.interrupt()
        }
    }
}
