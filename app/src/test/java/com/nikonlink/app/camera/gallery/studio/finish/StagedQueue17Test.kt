package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class StagedQueue17Test {
    private fun enabled()=ExportPerf.Trace("F").apply { count("stagedJpeg16",1) }

    @Test fun arrivalCanWakeFirstTicketWithoutCompletion()=runBlocking {
        val wake=StagedQueueWake17()
        val done=Channel<String>(3)
        val first=async(start=CoroutineStart.UNDISPATCHED){wake.next(done,true)}
        assertFalse(first.isCompleted)
        wake.notifyEnqueued()
        assertNull(withTimeout(3000){first.await()})
        done.send("first")
        assertEquals("first",withTimeout(3000){wake.next(done,true)})
    }

    @Test fun capacityAndCompletionHavePriorityAndArrivalIsOnlyAHint()=runBlocking {
        val wake=StagedQueueWake17()
        val done=Channel<String>(3)
        repeat(20){wake.notifyEnqueued()}
        val full=async(start=CoroutineStart.UNDISPATCHED){wake.next(done,false)}
        assertFalse(full.isCompleted)
        done.send("one")
        assertEquals("one",withTimeout(3000){full.await()})
        done.send("two")
        done.send("three")
        assertEquals("two",withTimeout(3000){wake.next(done,true)})
        assertEquals("three",withTimeout(3000){wake.next(done,true)})
        assertNull(withTimeout(3000){wake.next(done,true)})
        val afterBurst=async(start=CoroutineStart.UNDISPATCHED){wake.next(done,true)}
        assertFalse(afterBurst.isCompleted)
        done.send("four")
        assertEquals("four",withTimeout(3000){afterBurst.await()})
    }

    @Test fun fallbackContendsWithStripsAndReleasesBeforeEncode() {
        val pool=Executors.newFixedThreadPool(2)
        val inStrip=CountDownLatch(1)
        val allowRelease=CountDownLatch(1)
        val bitmapWaiting=CountDownLatch(1)
        val trace=enabled()
        try {
            val strip=pool.submit<Int> {
                JpegStreaming.staged16(enabled(),{},{}) {
                    inStrip.countDown()
                    check(allowRelease.await(5,TimeUnit.SECONDS))
                    1
                }
            }
            assertTrue(inStrip.await(5,TimeUnit.SECONDS))
            val bitmap=pool.submit<Int> {
                var released=false
                val result=JpegStreaming.stagedBitmap17(trace,{bitmapWaiting.countDown()},
                    {released=true},{error("discarded valid result")}){2}
                check(released)
                result
            }
            assertTrue(bitmapWaiting.await(5,TimeUnit.SECONDS))
            assertFalse(bitmap.isDone)
            allowRelease.countDown()
            assertEquals(1,strip.get(5,TimeUnit.SECONDS).toInt())
            assertEquals(2,bitmap.get(5,TimeUnit.SECONDS).toInt())
            assertEquals(1L,trace.value("stagedBitmap17"))
        }finally{
            allowRelease.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun failedReleaseDiscardsCompletedOutputAndOrdinaryPathsRemainUntouched() {
        val out=Any()
        val discarded=mutableListOf<Any>()
        val failed=IllegalStateException("close")
        val cause=runCatching {
            JpegStreaming.stagedBitmap17(enabled(),{},{throw failed},{discarded.add(it)}){out}
        }.exceptionOrNull()
        assertSame(failed,cause)
        assertSame(out,discarded.single())
        for(trace in listOf(null,ExportPerf.Trace("F"))) {
            assertSame(out,JpegStreaming.stagedBitmap17(trace,{error("checkpoint")},
                {error("owner close")},{error("discard")}){out})
        }
    }
}
