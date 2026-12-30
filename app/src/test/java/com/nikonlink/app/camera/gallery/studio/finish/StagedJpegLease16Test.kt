package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class StagedJpegLease16Test {
    private fun enabled()=ExportPerf.Trace("F").apply { count("stagedJpeg16",1) }

    @Test fun ordinaryPathsKeepTheOuterOwner() {
        for(trace in listOf(null,ExportPerf.Trace("F"))) {
            val result=JpegStreaming.staged16(trace,{error("unexpected wait")},{error("early release")}) { 29 }
            assertEquals(29,result)
        }
    }

    @Test fun aWaitingTicketCannotAcquireUntilSynchronousOwnerReleaseCompletes() {
        val pool=Executors.newFixedThreadPool(2)
        val releasing=CountDownLatch(1)
        val observedWait=CountDownLatch(1)
        val allowClose=CountDownLatch(1)
        val closed=CountDownLatch(1)
        try {
            val first=pool.submit<Int> {
                JpegStreaming.staged16(enabled(),{},{
                    releasing.countDown()
                    check(allowClose.await(5,TimeUnit.SECONDS))
                    closed.countDown()
                }) { 1 }
            }
            assertTrue(releasing.await(5,TimeUnit.SECONDS))
            val second=pool.submit<Int> {
                JpegStreaming.staged16(enabled(),{observedWait.countDown()},{}) {
                    check(closed.count==0L)
                    2
                }
            }
            assertTrue(observedWait.await(5,TimeUnit.SECONDS))
            assertFalse(second.isDone)
            allowClose.countDown()
            assertEquals(1,first.get(5,TimeUnit.SECONDS).toInt())
            assertEquals(2,second.get(5,TimeUnit.SECONDS).toInt())
        }finally{
            allowClose.countDown()
            pool.shutdownNow()
        }
    }

    @Test fun cancellationUnwindsLeaseAndPreservesPrimaryError() {
        val cause=CancellationException("render cancelled")
        val cleanup=IllegalStateException("release")
        var releases=0
        val failure=runCatching {
            JpegStreaming.staged16<Unit>(enabled(),{},{releases++;throw cleanup}) { throw cause }
        }.exceptionOrNull()
        assertSame(cause,failure)
        assertSame(cleanup,cause.suppressed.single())
        assertEquals(1,releases)
        val pool=Executors.newSingleThreadExecutor()
        try {
            val next=pool.submit<Int> { JpegStreaming.staged16(enabled(),{},{}) { 9 } }
            assertEquals(9,next.get(5,TimeUnit.SECONDS).toInt())
        }finally{pool.shutdownNow()}
    }

    @Test fun cancelledWaiterCannotReleaseAnotherTicketsLease() {
        val pool=Executors.newSingleThreadExecutor()
        val inRender=CountDownLatch(1)
        val resume=CountDownLatch(1)
        try {
            val first=pool.submit<Boolean> {
                JpegStreaming.staged16(enabled(),{},{}) {
                    inRender.countDown()
                    resume.await(5,TimeUnit.SECONDS)
                }
            }
            assertTrue(inRender.await(5,TimeUnit.SECONDS))
            var releases=0
            assertThrows(CancellationException::class.java) {
                JpegStreaming.staged16<Unit>(enabled(),{throw CancellationException()},{releases++}) {
                    error("cancelled waiter should not render")
                }
            }
            assertEquals(0,releases)
            resume.countDown()
            assertTrue(first.get(5,TimeUnit.SECONDS))
        }finally{
            resume.countDown()
            pool.shutdownNow()
        }
    }
}
