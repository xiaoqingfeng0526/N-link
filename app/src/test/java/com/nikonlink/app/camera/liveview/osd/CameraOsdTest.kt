package com.nikonlink.app.camera.liveview.osd

import org.junit.Assert.*
import org.junit.Test

class CameraOsdTest {
    @Test fun onlyZ6IIIsEligible() {
        assertTrue(CameraOsd.supportedModel("NIKON Z 6_2"))
        assertTrue(CameraOsd.supportedModel("Z 6II"))
        assertFalse(CameraOsd.supportedModel("Z 6III"))
        assertFalse(CameraOsd.supportedModel("Z 6"))
    }

    @Test fun rejectBadRangesBusyAndOversize() {
        val h = OsdRleDecoder.Header(3, 2, 0, 512, 341, 0xc4100000, 4000, 0, 0, 300, 1)
        assertTrue(CameraOsd.valid(h))
        assertFalse(CameraOsd.valid(h.copy(bufAddr = 0)))
        assertFalse(CameraOsd.valid(h.copy(bufAddr = 0xc7fffffe)))
        assertFalse(CameraOsd.valid(h.copy(seq = -1)))
        assertFalse(CameraOsd.valid(h.copy(status = 1)))
        assertFalse(CameraOsd.valid(h.copy(rleBytes = 524289)))
    }
}
