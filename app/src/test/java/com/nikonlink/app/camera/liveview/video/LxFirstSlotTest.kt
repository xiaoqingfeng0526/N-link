package com.nikonlink.app.camera.liveview.video

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class LxFirstSlotTest {
    @Test fun exactSlotIsConsumedOnceIncludingIndexZero() {
        val slot=LxFirstSlot()
        var polls=0
        slot.reserve(262145,{3},{},{ us -> assertEquals(3000L,us); if(++polls==1) -1 else 0 },{262145})
        assertEquals(0,slot.takeOr { error("unexpected second dequeue") })
        assertEquals(5,slot.takeOr {5})
        assertThrows(IllegalStateException::class.java) { slot.reserve(1,{1},{},{0},{1}) }
    }
    @Test fun smallerSlotCannotConfirmOrBeConsumed() {
        for (size in listOf(262144,262145,2097152)) {
            val slot=LxFirstSlot()
            assertThrows(IOException::class.java) { slot.reserve(size,{20},{},{4},{size-1}) }
            assertEquals(-1,slot.takeOr {-1})
        }
    }
    @Test fun noSlotAndLateResultDoNotAuthorizeStream() {
        for (delay in listOf(true,false)) {
            val slot=LxFirstSlot()
            var budget=10L
            assertThrows(IOException::class.java) {
                slot.reserve(100,{budget},{},{us -> assertEquals(4000L,us);budget=0;if(delay)5 else -1},{100})
            }
            assertEquals(-1,slot.takeOr {-1})
        }
    }
    @Test fun stopDuringCapacityCallbackDoesNotPublish() {
        val slot=LxFirstSlot()
        var stopped=false
        assertThrows(InterruptedException::class.java) {
            slot.reserve(262144,{100},{if(stopped)throw InterruptedException()},{6},{stopped=true;262144})
        }
        assertEquals(-1,slot.takeOr {-1})
    }
    @Test fun noNegotiationPreservesOriginalNonblockingInput() {
        assertEquals(3,LxFirstSlot().takeOr {3})
    }
}