package com.nikonlink.app.camera.liveview

import org.junit.Assert.*
import org.junit.Test

class PickerSession62Test {
    private fun token(e:Long=1, usb:Int=3, ap:Any?=null, wifi:Long?=null)=
        PickerSession62(e,usb,MovieConfirm47.capture(null,ap!=null,ap,wifi))

    @Test fun returnFromSystemPickerWithUnchangedOwnerIsAllowed() {
        assertTrue(token().accepts(token()))
        assertTrue(token(wifi=42).accepts(token(wifi=42)))
    }
    @Test fun toggledIntakeAndReconnectedSessionsInvalidateOlderResults() {
        val ap=String(charArrayOf('a'))
        assertTrue(token(ap=ap).accepts(token(ap=ap)))
        assertFalse(token(ap=ap).accepts(token(ap=String(charArrayOf('a')))))
        assertFalse(token().accepts(null))
        assertFalse(token().accepts(token(e=3)))
        assertFalse(token().accepts(token(usb=5)))
        assertFalse(token().accepts(token(wifi=1)))
        assertFalse(token(wifi=1).accepts(token(wifi=2)))
        assertFalse(token(wifi=1).accepts(token()))
    }
}
