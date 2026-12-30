package com.nikonlink.app.camera.gallery.studio.finish

import kotlinx.coroutines.*
import org.junit.Test
import org.junit.Assert.*

class PhotoAdmission16Test {
    @Test fun exclusiveHeadCanBeCancelledWithoutLeakingHalfAGrant() = runBlocking {
        val gate=PhotoAdmission16(true)
        val first=gate.acquire(true){true}
        val exclusive=async(start=CoroutineStart.UNDISPATCHED){gate.acquire(false){true}}
        val queued=async(start=CoroutineStart.UNDISPATCHED){gate.acquire(true){true}}
        assertFalse(exclusive.isCompleted)
        assertFalse(queued.isCompleted)
        exclusive.cancelAndJoin()
        val second=withTimeout(2000){queued.await()}
        assertEquals(1,second.count)
        second.close();second.close();first.close()
        withTimeout(2000){gate.acquire(false){true}.use{assertEquals(2,it.count)}}
    }
    @Test fun pressureAndUnqualifiedWorkMustRunAlone() = runBlocking {
        val gate=PhotoAdmission16(true)
        val first=gate.acquire(true){true}
        val pending=async(start=CoroutineStart.UNDISPATCHED){gate.acquire(true){false}}
        assertFalse(pending.isCompleted)
        first.close()
        val solo=withTimeout(2000){pending.await()}
        assertEquals(2,solo.count)
        val later=async(start=CoroutineStart.UNDISPATCHED){gate.acquire(true){true}}
        assertFalse(later.isCompleted)
        solo.close()
        withTimeout(2000){later.await()}.close()
    }
    @Test fun noLeakOnPressureFailureAndLegacyIsSerial() = runBlocking {
        val gate=PhotoAdmission16(true)
        assertTrue(runCatching{gate.acquire(true){error("pressure")}}.isFailure)
        withTimeout(2000){gate.acquire(false){true}.close()}
        val legacy=PhotoAdmission16(false)
        val first=legacy.acquire(true){error("no pressure query")}
        val wait=async(start=CoroutineStart.UNDISPATCHED){legacy.acquire(true){true}}
        assertFalse(wait.isCompleted)
        first.close()
        withTimeout(2000){wait.await()}.close()
    }
}
