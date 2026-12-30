package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class RawRestore195Test {
    @Test fun restoreRequiredForSuccess() {
        var work = 0
        var restored = 0
        RawGpu194.current195({ work++ }) { restored++; true }
        assertEquals(1, work)
        assertEquals(1, restored)
        val t=runCatching { RawGpu194.current195({ work++ }) { restored++; false } }.exceptionOrNull()
        assertTrue(t is RawGpu194.Lost195)
        assertEquals(2, restored)
    }

    @Test fun cancellationWinsWhenRestoreFails() {
        for (original in listOf(CancellationException(),InterruptedException())) {
            val result = runCatching { RawGpu194.current195({throw original}) { false } }.exceptionOrNull()
            assertSame(original,result)
            assertTrue(original.suppressed.single() is RawGpu194.Lost195)
        }
    }

    @Test fun restoreFailuresAreNotOrdinaryComputeFailures() {
        val fault=IllegalArgumentException("compute")
        val restore=IllegalStateException("restore")
        val t=runCatching { RawGpu194.current195({throw fault}) {throw restore} }.exceptionOrNull()
        assertTrue(t is RawGpu194.Lost195)
        assertSame(restore, requireNotNull(t).cause)
        assertSame(fault,t.suppressed.single())
    }
}
