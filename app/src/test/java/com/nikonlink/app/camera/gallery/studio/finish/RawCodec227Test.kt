package com.nikonlink.app.camera.gallery.studio.finish

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Test
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class RawCodec227Test {
    private fun writer(h:Int,permit:()->Boolean={true},checkpoint:()->Unit={},open:()->ExportBandSink):RawCodec227 {
        val w=QueuedBands101(h,1,null,checkpoint,{1},"t227"){open()}
        return RawCodec227(w,permit,checkpoint)
    }
    private class Sink(val body:(IntArray,Int)->Unit):ExportBandSink {
        val closed=AtomicInteger()
        val ended=AtomicBoolean()
        override fun write(pixels:IntArray,rows:Int)=body(pixels,rows)
        override fun finish(){assertTrue(ended.compareAndSet(false,true))}
        override fun close(){closed.incrementAndGet()}
    }
    @Test fun noExtraBandUnderLowHeapOrInvalidGeometry() {
        val mib=1L shl 20
        assertEquals(0L,RawCodec227.room(7*mib-1,1024))
        assertEquals(2*mib,RawCodec227.room(7*mib,1024))
        assertEquals(0L,RawCodec227.room(17*mib-1,3*mib))
        assertEquals(6*mib,RawCodec227.room(17*mib,3*mib))
        assertEquals(0L,RawCodec227.room(Long.MAX_VALUE,Long.MAX_VALUE))
        assertEquals(0L,RawCodec227.room(Long.MIN_VALUE,1))
        assertEquals(0L,RawCodec227.room(12*mib,0))
    }
    @Test fun firstBandOverlapsButPressureOrFallbackDrainsAndLatches() {
        for(retire in listOf(true,false)){
            val entered=CountDownLatch(1)
            val release=CountDownLatch(1)
            val idle=AtomicBoolean(true)
            val done=AtomicInteger()
            val owner=Thread.currentThread()
            val sink=Sink{a,n->
                assertNotSame(owner,Thread.currentThread());assertEquals(1,n)
                if(a[0]==1){entered.countDown();assertTrue(release.await(3,TimeUnit.SECONDS))}
                assertEquals(a[0],done.incrementAndGet())
            }
            writer(4,idle::get){sink}.use {e->
                e.write(intArrayOf(1),1)
                assertTrue(entered.await(3,TimeUnit.SECONDS))
                assertEquals(0,done.get())
                if(!retire)idle.set(false)
                release.countDown()
                if(retire)e.serial() else e.beforeBand()
                assertEquals(1,done.get())
                idle.set(true)
                for(i in 2..4){
                    e.beforeBand()
                    e.write(intArrayOf(i),1)
                    assertEquals(i,done.get())
                }
                e.finish()
            }
            assertTrue(sink.ended.get());assertEquals(1,sink.closed.get())
        }
    }
    @Test fun partialLastBandPreservesOrderedPixelsAndIndependentOwners() {
        val failure=AtomicReference<Throwable?>()
        val start=CountDownLatch(1)
        val callers=(0..1).map{id->Thread {
            try{
                start.await()
                val width=231
                var consumed=0
                val sink=Sink{a,n->
                    assertEquals(width*n,a.size)
                    for(v in a)assertEquals(id*10000000+consumed++,v)
                }
                writer(4040){sink}.use {e->
                    for(y in 0 until 4040 step 96){
                        val n=minOf(96,4040-y)
                        e.beforeBand()
                        e.write(IntArray(n*width){it+y*width+id*10000000},n)
                    }
                    e.finish()
                }
                assertEquals(4040*width,consumed)
                assertTrue(sink.ended.get());assertEquals(1,sink.closed.get())
            }catch(t:Throwable){failure.compareAndSet(null,t)}
        }.apply{start()}}
        start.countDown()
        callers.forEach{it.join(8000);assertFalse(it.isAlive)}
        failure.get()?.let{throw it}
    }
    @Test fun encoderFailureOrPartialHeightNeverFinishes() {
        for(phase in listOf("open","write","short")){
            val sink=Sink{_,_->if(phase=="write")throw IOException("worker")}
            val t=runCatching{
                writer(2){if(phase=="open")throw IOException("opening") else sink}.use {e->
                    e.write(intArrayOf(1),1)
                    e.serial()
                    e.finish()
                }
            }.exceptionOrNull()
            if(phase=="short")assertTrue(t is IllegalStateException) else assertTrue(t is IOException)
            assertEquals(if(phase=="open")0 else 1,sink.closed.get())
            assertFalse(sink.ended.get())
        }
    }
    @Test fun cancelAfterHandoffJoinsBeforeCallerCanReuseResources() {
        val cancel=AtomicBoolean()
        val entered=CountDownLatch(1)
        val release=CountDownLatch(1)
        val sink=Sink{_,_->entered.countDown();assertTrue(release.await(4,TimeUnit.SECONDS))}
        val t=runCatching{
            writer(2,checkpoint={if(cancel.get())throw CancellationException("stop")}){sink}.use {e->
                e.write(intArrayOf(1),1)
                assertTrue(entered.await(3,TimeUnit.SECONDS))
                cancel.set(true)
                try{e.write(intArrayOf(2),1)}finally{release.countDown()}
            }
        }.exceptionOrNull()
        assertTrue(t is CancellationException);assertEquals(1,sink.closed.get());assertFalse(sink.ended.get())
    }
}
