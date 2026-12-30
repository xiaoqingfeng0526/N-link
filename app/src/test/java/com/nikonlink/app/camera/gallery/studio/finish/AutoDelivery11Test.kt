package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class AutoDelivery11Test {
    @Test fun previousUsersOptInAndTwoVersionsStayDistinct() {
        assertEquals(AutoDelivery11.LEGACY,AutoDelivery11.load(null))
        assertEquals(AutoDelivery11.LEGACY,AutoDelivery11.load("unknown"))
        assertEquals(listOf(true,false),CaptureVersions11.versions(AutoDelivery11.BOTH))
        val a=CaptureVersions11.hash("camera:first:event")
        val b=CaptureVersions11.hash("camera:second:event")
        val p=CaptureVersions11.hash("immutable recipe")
        val q=CaptureVersions11.id(a,p,true)
        val f=CaptureVersions11.id(a,p,false)
        assertTrue(CaptureVersions11.quick(q))
        assertTrue(CaptureVersions11.full(f))
        assertNotEquals(q,f)
        assertEquals(a,CaptureVersions11.group(q))
        assertEquals(a,CaptureVersions11.group(f))
        assertNotEquals(q,CaptureVersions11.id(b,p,true))
        assertNotEquals(q,CaptureVersions11.id(a,CaptureVersions11.hash("later recipe"),true))
    }
}
