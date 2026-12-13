package com.nikonlink.app.camera.params

import org.junit.Assert.*
import org.junit.Test

class ExposureAccessTest {
    @Test fun modeMatrixOverridesOptimisticDescriptors() {
        for ((mode, pair) in mapOf(1 to (true to true), 2 to (false to false),
            3 to (false to true), 4 to (true to false))) {
            val access = ExposureAccess.from(mode, true, true, true)
            assertEquals(pair, access.shutter to access.aperture)
        }
    }

    @Test fun descriptorsRestrictBothShutterRoutes() {
        val data = byteArrayOf(0x0d, 0x50, 6, 0, 0)
        assertEquals(false, ExposureAccess.writable(0x500d, data))
        assertNull(ExposureAccess.writable(0xd100, data))
        assertNull(ExposureAccess.writable(0x500d, data.take(4).toByteArray()))
        assertFalse(ExposureAccess.from(1, false, false, false).shutter)
        assertTrue(ExposureAccess.from(1, false, true, null).shutter)
        assertFalse(ExposureAccess.from(3, true, true, false).aperture)
    }

    @Test fun unknownActualIsoCannotFallBackToConfiguredIso() {
        assertEquals("AUTO｜实值不可读", isoLabel(0xffff))
        assertEquals("ISO 3200 AUTO", isoLabel(0xffff, 3200))
        assertEquals("ISO 400", isoLabel(400, 3200))
    }
}
