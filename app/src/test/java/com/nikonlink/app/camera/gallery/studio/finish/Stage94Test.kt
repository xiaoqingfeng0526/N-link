package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.data.QueueRow47
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class Stage94Test {
    private class Seed:AutoCloseable {
        val closed=AtomicInteger()
        override fun close(){check(closed.incrementAndGet()==1)}
    }
    private fun select(viewed:ViewedPriority92,ticket:String) {
        val row=QueueRow47(ticket,"file:///$ticket","DSC.jpg",true,"queued","")
        check(viewed.pin(viewed.start(),row,ticket))
    }

    @Test fun oldPairedGateCanClaimBWhileAStillHoldsColor()=runBlocking {
        val paired=PhotoAdmission16(true)
        val a=paired.acquire(true){true}
        val order=mutableListOf("A")
        val b=withTimeout(2000){paired.acquireFor92(true,{true}){order.add("B")}}
        assertEquals(1,b?.count)
        val c=async(start=CoroutineStart.UNDISPATCHED){
            paired.acquireFor92(true,{true}){order.add("C")}
        }
        assertFalse(c.isCompleted)
        a.close()
        requireNotNull(c.await()).close()
        b?.close()
        assertEquals(listOf("A","B","C"),order)
    }

    @Test fun warmBButTapCWhileAIsBusyOnlyCClaimsNext()=runBlocking {
        val pool=PhotoAdmission16(false)
        val a=pool.acquire(true){true}
        val view=ViewedPriority92()
        val order=mutableListOf("A")
        val seed=Seed()
        val preceding=Stage94<Seed>()
        val slot=Stage94<Seed>()
        val prepared=CompletableDeferred<Unit>()
        val b=async(start=CoroutineStart.UNDISPATCHED){
            pool.awaitStage94(preceding,slot,{true},{
                prepared.complete(Unit)
                seed
            },{view.peek()==null && order.add("B")})
        }
        assertFalse(prepared.isCompleted)
        preceding.ready()
        withTimeout(3000){prepared.await()}
        assertFalse(b.isCompleted)
        assertEquals(listOf("A"),order)
        select(view,"C")
        a.close()
        assertNull(withTimeout(3000){b.await()})
        assertEquals(1,seed.closed.get())
        assertNull(slot.take())
        val c=pool.acquireFor92(false,{false}){order.add(requireNotNull(view.peek()).ticket)}
        c?.close()
        assertEquals(listOf("A","C"),order)
        preceding.close()
    }

    @Test fun unchangedSelectionTransfersOnlyOnceAndReleaseOutsideWorkerDoesNotDoubleClose()=runBlocking {
        val pool=PhotoAdmission16(false)
        val start=Stage94<Seed>().also { it.ready() }
        val slot=Stage94<Seed>()
        val seed=Seed()
        val grant=pool.awaitStage94(start,slot,{true},{seed},{true})
        assertSame(seed,slot.take())
        assertNull(slot.take())
        slot.close()
        assertEquals(0,seed.closed.get())
        seed.close()
        grant?.close()
        start.close()
    }

    @Test fun skippedPriorColorAndDeniedPressureAndFailedWarmupDoNotBlockNormalTicket()=runBlocking {
        val pool=PhotoAdmission16(false)
        for(test in 0..3){
            val start=Stage94<Seed>()
            if(test==0)start.close() else start.ready()
            if(test==3)start.close()
            val slot=Stage94<Seed>()
            var calls=0
            val grant=withTimeout(3000){
                pool.awaitStage94(start,slot,{test!=1},{calls++;error("not available")},{true})
            }
            assertEquals(if(test==2)1 else 0,calls)
            assertNull(slot.take())
            checkNotNull(grant).close()
            slot.close()
            start.close()
        }
    }

    @Test fun cancelledDrainDoesNotLeakOrPublishSpeculation()=runBlocking {
        val pool=PhotoAdmission16(false)
        val a=pool.acquire(false){false}
        val preceding=Stage94<Seed>().also{it.ready()}
        val slot=Stage94<Seed>()
        val seed=Seed()
        val ready=CompletableDeferred<Unit>()
        val done=CountDownLatch(1)
        val b=async(start=CoroutineStart.UNDISPATCHED){
            pool.awaitStage94(preceding,slot,{true},{ready.complete(Unit);done.await();seed},{error("cancelled")})
        }
        try{withTimeout(3000){ready.await()};b.cancel()}finally{done.countDown()}
        withTimeout(3000){b.join()}
        a.close()
        assertEquals(1,seed.closed.get())
        assertNull(slot.take())
        val retry=withTimeout(3000){pool.acquire(false){false}}
        retry.close()
        preceding.close()
    }
}
