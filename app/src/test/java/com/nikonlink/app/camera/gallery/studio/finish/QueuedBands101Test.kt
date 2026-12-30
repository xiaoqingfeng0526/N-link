package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE, sdk=[34], application=android.app.Application::class)
class QueuedBands101Test {
    private fun queue(height:Int, open:(()->Unit)->ExportBandSink) =
        QueuedBands101(height,2,null,{},{1},"test-bands101",open)

    @Test fun bandsRemainInOrderAndFinishThenCloseOnWorker() {
        val caller=Thread.currentThread()
        val events=mutableListOf<String>()
        queue(5) { checkWorker ->
            val owner=Thread.currentThread()
            assertNotSame(caller,owner)
            events.add("open")
            object:ExportBandSink {
                override fun write(pixels:IntArray,rows:Int) {
                    assertSame(owner,Thread.currentThread())
                    checkWorker()
                    events.add(pixels.take(rows).joinToString(","))
                }
                override fun finish(){assertSame(owner,Thread.currentThread());events.add("finish")}
                override fun close(){assertSame(owner,Thread.currentThread());events.add("close")}
            }
        }.use {
            it.write(intArrayOf(1,2),2)
            it.write(intArrayOf(3,4),2)
            it.write(intArrayOf(5,999),1)
            it.finish()
        }
        assertEquals(listOf("open","1,2","3,4","5","finish","close"),events)
    }

    @Test fun shortLastBandCannotCommitAndAlwaysCloses() {
        val committed=AtomicBoolean()
        val closed=AtomicInteger()
        val e=runCatching {
            queue(5) {
                object:ExportBandSink {
                    override fun write(pixels:IntArray,rows:Int) {}
                    override fun finish(){committed.set(true)}
                    override fun close(){closed.incrementAndGet()}
                }
            }.use { it.write(intArrayOf(1,2),2);it.write(intArrayOf(3,4),2);it.finish() }
        }.exceptionOrNull()
        assertTrue("incomplete frame must fail: $e",e is IllegalStateException)
        assertFalse(committed.get())
        assertEquals(1,closed.get())
    }

    @Test fun writerAndTrailerErrorsReachProducerAndReleaseSink() {
        for(phase in listOf("write","finish","close")){
            val closed=AtomicInteger()
            val fault=IOException("test $phase")
            val e=runCatching {
                queue(1) {
                    object:ExportBandSink {
                        override fun write(pixels:IntArray,rows:Int) {if(phase=="write")throw fault}
                        override fun finish(){if(phase=="finish")throw fault}
                        override fun close(){closed.incrementAndGet();if(phase=="close")throw fault}
                    }
                }.use { it.write(intArrayOf(1),1);it.finish() }
            }.exceptionOrNull()
            assertSame("must propagate original $phase failure",fault,e)
            assertEquals(1,closed.get())
        }
    }

    @Test fun interruptedCloseWaitsForAbortDiscardsQueuedRowsAndRestoresCallerInterrupt() {
        val entered=CountDownLatch(1)
        val stopped=AtomicBoolean()
        val closed=AtomicInteger()
        val writes=AtomicInteger()
        val finished=AtomicBoolean()
        val restored=AtomicBoolean()
        val failure=AtomicReference<Throwable?>()
        val q=queue(2) { checkWorker ->
            object:ExportBandSink {
                override fun write(pixels:IntArray,rows:Int) {
                    writes.incrementAndGet()
                    entered.countDown()
                    val until=System.nanoTime()+TimeUnit.SECONDS.toNanos(6)
                    try {
                        while(System.nanoTime()<until){
                            checkWorker()
                            java.util.concurrent.locks.LockSupport.parkNanos(500_000)
                        }
                        error("worker never observed abort")
                    } catch(e:CancellationException) {stopped.set(true);throw e}
                }
                override fun finish(){finished.set(true)}
                override fun close(){closed.incrementAndGet()}
            }
        }
        try {
            q.write(intArrayOf(1),1)
            assertTrue(entered.await(4,TimeUnit.SECONDS))
            q.write(intArrayOf(2),1)
            // A dedicated closer avoids leaking an interrupt to Robolectric/JUnit.
            val closer=Thread({
                try{
                    Thread.currentThread().interrupt()
                    q.close()
                    restored.set(Thread.currentThread().isInterrupted)
                    check(closed.get()==1){"close returned while worker still owned sink"}
                }catch(t:Throwable){failure.set(t)}
            },"interrupted-closer101")
            closer.start()
            closer.join(8000)
            assertFalse("closer blocked",closer.isAlive)
            assertNull(failure.get())
            assertTrue(restored.get())
            assertTrue(stopped.get())
            assertFalse(finished.get())
            assertEquals(1,writes.get())
        }finally{q.close()}
        assertEquals(1,closed.get())
    }
}
