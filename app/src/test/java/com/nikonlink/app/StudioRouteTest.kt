package com.nikonlink.app

import org.junit.Assert.*
import org.junit.Test

class StudioRouteTest {
    @Test fun notificationContract() {
        assertEquals(listOf("CAMERA", "GALLERY", "CAMERA", "AUTO", "SETTINGS"),
            (0..4).map { StudioRoute.legacy(it)?.name })
        assertEquals(StudioRoute.EDITOR, StudioRoute.legacy(3, true))
        assertNull(StudioRoute.legacy(5))
        assertEquals(MainActivity.TAB_ALBUM, StudioRoute.GALLERY.id)
    }

    @Test fun coldStartWaitsForDefiniteStatusAndIsConsumedOnce() {
        val gate = ColdConnection(true)
        assertFalse(gate.decide(null, true))
        assertTrue(gate.decide(true, true))
        assertFalse(gate.decide(true, true))
        val restored = ColdConnection(gate.pending)
        assertFalse(restored.decide(true, true))
        val connected = ColdConnection(true)
        assertFalse(connected.decide(false, true))
        assertFalse(connected.decide(true, true))
        assertFalse(ColdConnection(true).decide(true, false))
    }
}
