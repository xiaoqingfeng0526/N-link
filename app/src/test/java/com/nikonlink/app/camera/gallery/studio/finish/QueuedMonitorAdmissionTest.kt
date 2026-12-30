package com.nikonlink.app.camera.gallery.studio.finish

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test
import com.nikonlink.app.camera.gallery.studio.finish.QueuedMonitorPressure.*

class QueuedMonitorAdmissionTest {
    private fun fake(pressure:(Long)->QueuedMonitorPressure)=runBlocking {
        var clock=0L
        waitForQueuedMonitor({clock},{pressure(clock)},{clock+=it},budgetMs=1200L,stableMs=180L,sampleMs=30L)
    }
    @Test fun readyPassiveAndHardDenialNeverWait(){
        for(p in listOf(READY,PASSIVE,TEMP_OR_MEMORY_DENIED)){
            assertEquals(QueuedMonitorWaitResult(QueuedMonitorWaitEnd.SKIPPED,0),fake{p})
        }
    }
    @Test fun transientLateWaitsForReadyAndStable(){
        assertEquals(QueuedMonitorWaitResult(QueuedMonitorWaitEnd.STABLE,780),fake{if(it<600)LATE else READY})
    }
    @Test fun recurringLateResetsStability(){
        assertEquals(QueuedMonitorWaitResult(QueuedMonitorWaitEnd.STABLE,900),fake{
            if(it<390||it in 510..719)LATE else READY
        })
    }
    @Test fun continuousLatenessDoesNotStarveQueue(){
        assertEquals(QueuedMonitorWaitResult(QueuedMonitorWaitEnd.DEADLINE,1200),fake{LATE})
    }
    @Test fun heatOrMemoryEmergencyCancelsWaitWithoutPromisingGpu(){
        assertEquals(QueuedMonitorWaitResult(QueuedMonitorWaitEnd.TEMP_OR_MEMORY,90),fake{if(it<90)LATE else TEMP_OR_MEMORY_DENIED})
        assertEquals(QueuedMonitorWaitResult(QueuedMonitorWaitEnd.NO_MONITOR,90),fake{if(it<90)LATE else PASSIVE})
    }
    @Test fun delayIsCancellableAndDoesNotProceedToRender()=runBlocking{
        var startedDelay=false
        var rendered=false
        val job=async{
            waitForQueuedMonitor({0L},{LATE},{startedDelay=true;awaitCancellation()})
            rendered=true
        }
        while(!startedDelay)yield()
        job.cancel()
        try {job.await();fail("expected cancellation")}catch(_:CancellationException){}
        assertFalse(rendered)
    }
}

