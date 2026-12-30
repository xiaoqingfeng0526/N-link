package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.data.QueueRow47
import com.nikonlink.app.shared.data.StudioJob
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class ViewedPriority92Test {
    private val a=QueueRow47("a","content://one/card1/7","DSC.jpg",true,"queued","")
    private val b=a.copy(ticket="b",source="content://two/card2/7")

    @Test fun staleResolverAndSameNameDoNotStealNewTurn() {
        val p=ViewedPriority92()
        val first=p.start()
        val second=p.start()
        val last=p.start()
        assertFalse(p.pin(second,b,null))
        assertTrue(p.pin(last,a,null))
        assertFalse(p.pin(first,a,null))
        p.consumed(StudioJob("a",b.source,b.name,1,"{}",true,123))
        assertEquals(a.source,p.peek()?.source)
        p.consumed(StudioJob("a",a.source,a.name,1,"{}",true,123))
        assertNull(p.peek())
        assertFalse(p.pin(p.start(),b,"a"))
        for(s in listOf("failed","cancelled","done","blocked_base","blocked_model")){
            assertFalse(p.pin(p.start(),a.copy(state=s),null))
        }
    }

    @Test fun viewingWhileWaitingDisplacesUnclaimedWorkWithoutCancellation()=runBlocking {
        val p=ViewedPriority92()
        val pool=PhotoAdmission16(false)
        val current=pool.acquire(false){false}
        assertTrue(p.pin(p.start(),a,null))
        val waiter=async(start=CoroutineStart.UNDISPATCHED){
            pool.acquireFor92(false,{false}){p.peek()?.ticket=="a"}
        }
        assertFalse(waiter.isCompleted)
        assertTrue(p.pin(p.start(),b,null))
        current.close()
        withTimeout(3000){
            assertNull(waiter.await())
            val selected=requireNotNull(pool.acquireFor92(false,{false}){p.peek()?.ticket=="b"})
            selected.close()
        }
    }

    @Test fun pairedGateRespectsHeadroomAndReturnsTokensOnCancellationAndError()=runBlocking {
        val pool=PhotoAdmission16(true)
        val first=pool.acquire(true){true}
        assertEquals(1,first.count)
        val waiting=async(start=CoroutineStart.UNDISPATCHED){
            pool.acquireFor92(true,{false}){error("should still wait for both tokens")}
        }
        assertFalse(waiting.isCompleted)
        waiting.cancelAndJoin()
        first.close()
        withTimeout(3000){
            try {
                pool.acquireFor92(true,{false}){error("new selection unreadable")}
                fail()
            }catch(e:IllegalStateException){assertEquals("new selection unreadable",e.message)}
            val full=pool.acquire(false){true}
            assertEquals(2,full.count)
            full.close()
        }
    }
}
