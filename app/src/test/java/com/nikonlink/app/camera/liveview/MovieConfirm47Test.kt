package com.nikonlink.app.camera.liveview

import org.junit.Assert.*
import org.junit.Test

class MovieConfirm47Test {
    private data class Session(val device: String)
    private fun snap(usb: Long? = null, ap: Session? = null, wifi: Long? = null) =
        MovieConfirm47.capture(usb, ap != null, ap, wifi)

    @Test fun wifiReconnectionOrRouteChangeInvalidatesBothActions() {
        val old = snap(wifi = 8)!!
        assertTrue(old.matches(snap(wifi = 8)))
        assertFalse(old.matches(snap(wifi = 9)))
        assertFalse(old.matches(snap(usb = 8, wifi = 8)))
        assertFalse(old.matches(snap(ap = Session("A"), wifi = 8)))
        assertFalse(old.matches(null))
    }

    @Test fun sameCameraApReconnectionRequiresFreshConfirmation() {
        val original = Session("A")
        val old = snap(ap = original, wifi = 8)!!
        assertTrue(old.matches(snap(ap = original, wifi = 9)))
        assertFalse(old.matches(snap(ap = original.copy(), wifi = 8)))
        assertFalse(old.matches(snap(usb = 8, ap = original)))
        assertFalse(old.matches(snap(wifi = 8)))
    }

    @Test fun disconnectedOrIncompleteApCannotFallThroughToWifi() {
        assertNull(snap())
        assertNull(MovieConfirm47.capture(null, true, null, 8))
        val usb = snap(usb = 8)!!
        assertTrue(usb.matches(snap(usb = 8, ap = Session("A"))))
        assertFalse(usb.matches(snap(usb = 9)))
        assertFalse(usb.matches(snap(wifi = 8)))
    }
}
