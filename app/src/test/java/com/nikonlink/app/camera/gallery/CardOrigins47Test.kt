package com.nikonlink.app.camera.gallery

import org.junit.Assert.*
import org.junit.Test

class CardOrigins47Test {
    private val jpeg=CameraFile(1,"DSC_0123.JPG",512,0x3801,42,CameraFileFormat.JPEG,123000L)
    private val raw=CameraFile(2,"DSC_0123.NEF",1024,0x3800,42,CameraFileFormat.RAW,123000L)
    private val body=UsbBody47(8,"a".repeat(64))
    private val stamp=StoredJpeg47(RawSource47(body.digest,jpeg,"c".repeat(64)),"d".repeat(64),501)
    @Test fun onlyUniqueCardPair() {
        fun pair(vararg files:CameraFile)=CardOrigins47.selected(listOf(raw),files.toList())
        assertEquals(jpeg to raw,pair(jpeg,raw)[jpeg.handle])
        assertTrue(pair(raw).isEmpty())
        assertTrue(pair(jpeg,raw,jpeg.copy(handle=9)).isEmpty())
        assertTrue(pair(jpeg.copy(storageId=40),raw).isEmpty())
        assertTrue(pair(jpeg.copy(captureTimeMillis=122000L),raw).isEmpty())
        assertTrue(pair(jpeg.copy(captureTimeMillis=null),raw).isEmpty())
        assertTrue(pair(jpeg,raw.copy(size=1025)).isEmpty())
        assertTrue(pair(jpeg,raw,jpeg.copy(storageId=40)).isEmpty())
        assertEquals(1,pair(jpeg,raw,jpeg.copy(handle=10,storageId=40)).size)
    }
    @Test fun fingerprintAndDevice() {
        assertTrue(CardOrigins47.matches(body,stamp,jpeg))
        assertFalse(CardOrigins47.matches(body.copy(digest="e".repeat(64)),stamp,jpeg))
        assertFalse(CardOrigins47.matches(body,stamp,jpeg.copy(formatCode=0x3802)))
        assertFalse(CardOrigins47.matches(body,stamp,jpeg.copy(size=501)))
        assertFalse(CardOrigins47.matches(body,stamp,jpeg.copy(fileName="DSC_0124.JPG")))
        assertFalse(CardOrigins47.matches(body,stamp,jpeg.copy(storageId=999)))
    }
}
