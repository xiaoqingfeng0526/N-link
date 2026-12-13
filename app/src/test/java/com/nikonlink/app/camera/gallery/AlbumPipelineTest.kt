package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.liveview.focalLabel
import com.nikonlink.app.device.ptp.PtpConstants
import com.nikonlink.app.device.usb.UsbPermissionPolicy
import com.camerakit.ap.movieRestrictionHint
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AlbumPipelineTest {
    @Test fun prefetchCanOnlyReuseAcknowledgedBytes() = runBlocking {
        val temp = File.createTempFile("next", ".part")
        try {
            val received = NextPhoto.readPrefix(temp, 100, false, { true }, { 16 }) { offset, count, sink ->
                sink.write(ByteArray(if (offset == 32) 7 else count) { (it + offset).toByte() })
                true
            }
            assertEquals(32L, received)
            assertArrayEquals(ByteArray(32) { it.toByte() }, temp.readBytes())
            val rejected = NextPhoto.readPrefix(temp, 100, false, { true }, { 16 }) { _, count, sink ->
                sink.write(ByteArray(count))
                false
            }
            assertEquals(0L, rejected)
            assertEquals(0L, temp.length())
        } finally { temp.delete() }
        Unit
    }

    @Test fun readAheadStopsAtPublicationAndNefProbeBoundary() = runBlocking {
        val temp = File.createTempFile("next", ".part")
        try {
            var saving = true
            val partial = NextPhoto.readPrefix(temp, 4096, false, { saving }, { 256 }) { _, n, sink ->
                sink.write(ByteArray(n))
                saving = false
                true
            }
            assertEquals(256L, partial)
            val bytes = NextPhoto.readPrefix(temp, 50000000, true, { true }, { 8 * NextPhoto.MIB }) { _, n, sink ->
                sink.write(ByteArray(n))
                true
            }
            assertEquals(NextPhoto.MIB.toLong(), bytes)
        } finally { temp.delete() }
        Unit
    }

    @Test fun noBackgroundPromptOrReconnectionAfterHandoff() {
        for (granted in listOf(true, false)) {
            assertEquals(UsbPermissionPolicy.IGNORE, UsbPermissionPolicy.decide(granted, false, false, true))
            assertNotEquals(UsbPermissionPolicy.REQUEST, UsbPermissionPolicy.decide(granted, false, false, false))
        }
        assertEquals(UsbPermissionPolicy.OPEN, UsbPermissionPolicy.decide(true, false, false, false))
        assertEquals(UsbPermissionPolicy.REQUEST, UsbPermissionPolicy.decide(false, true, false, false))
        assertEquals(UsbPermissionPolicy.IGNORE, UsbPermissionPolicy.decide(false, true, true, false))
        assertEquals(UsbPermissionPolicy.WAIT_FOR_SYSTEM, UsbPermissionPolicy.decide(false, false, false, false))
    }

    @Test fun deleteOnlyAnIdenticalUnprotectedObject() {
        val a = CameraFile(25, "DSC_0050.JPG", 200, 0x3801, 2, protectionStatus = 0)
        assertNull(CardDeletion.check(a, a))
        for (other in listOf(null, a.copy(storageId = 3), a.copy(size = 900),
            a.copy(fileName = "other"), a.copy(protectionStatus = 1), a.copy(protectionStatus = null)))
            assertNotNull(CardDeletion.check(a, other))
        assertEquals(listOf(25, 0), PtpConstants.deleteParams(25))
        for (id in listOf(0, -1)) assertTrue(runCatching { PtpConstants.deleteParams(id) }.isFailure)
        assertNull(CardDeletion.rejection(0x2001))
        assertTrue(CardDeletion.rejection(0x2019)!!.contains("2019"))
        assertNotNull(CardDeletion.rejection(null))
    }

    @Test fun zoomAndMovieStatus() {
        assertEquals("62 mm", focalLabel(62.0, 24.0, 70.0))
        assertEquals("62.5 mm", focalLabel(62.5, 24.0, 70.0))
        assertEquals("24–70 mm", focalLabel(null, 24.0, 70.0))
        assertEquals("— mm", focalLabel(0.0, 0.0, 0.0))
        assertNull(movieRestrictionHint(0))
        assertTrue(movieRestrictionHint((1 shl 13) or 8)!!.contains("视频"))
        assertTrue(movieRestrictionHint(8)!!.contains("已满"))
    }

    @Test fun readBothEndianTiffHeadersAndRejectTruncation() {
        val big = byteArrayOf(77,77,0,42,0,0,0,8,0,1,1,18,0,3,0,0,0,1,0,6,0,0,0,0,0,0)
        assertEquals(6, PhotoOrientation.read(big))
        for (length in 0..21) assertNull(PhotoOrientation.read(big, length))
        val jpeg = byteArrayOf(-1,-40,-1,-39)
        for (code in 2..8) {
            val bytes = PhotoOrientation.tag(jpeg, code)
            assertEquals(code, PhotoOrientation.read(bytes))
            assertSame(bytes, PhotoOrientation.tag(bytes, 8))
            assertEquals(code, PhotoOrientation.read(bytes.copyOfRange(12, bytes.size)))
        }
    }
}
