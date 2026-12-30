package com.nikonlink.app.camera.gallery

import com.nikonlink.app.device.usb.UsbPtpManager
import io.mockk.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class StudioUsb162Test {
    private fun data(parent:Int):ByteArray {
        val b=ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(1).putShort(0x3801).putShort(0).putInt(567)
        b.position(38)
        b.putInt(parent)
        b.position(52)
        for(s in listOf("DSC_0001.JPG","20241212T120000.1")) {
            b.put((s.length+1).toByte())
            b.put(s.toByteArray(Charsets.UTF_16LE))
            b.putShort(0)
        }
        return b.array().copyOf(b.position())
    }
    @Test fun eventCacheCannotHideHandleSwap()=runBlocking {
        val ctx=RuntimeEnvironment.getApplication()
        val port=mockk<UsbPtpManager>()
        every { port.isConnected() } returns true
        every { port.sessionGeneration } returns 7
        every { port.previewActive } returns true
        var parent=123
        var reads=0
        coEvery { port.getObjectInfo(42) } coAnswers { reads++;data(parent) }
        val manager=spyk(TransferManager(ctx,mockk(),port,mockk(),mockk(),mockk(),mockk(),
            mockk { every { usbIntakeOnly } returns true },mockk(),mockk(),mockk(),mockk(),mockk()))
        every { manager.usbBody47() } returns UsbBody47(7,rawHash47("test"))
        coEvery { manager.completedTransferRecords() } returns emptyList()
        var swap=true
        coEvery { manager.downloadPhotoToCache(any(),any()) } coAnswers {
            secondArg<File>().writeBytes(byteArrayOf(-1,-40,-1)+ByteArray(564))
            if(swap)parent=124
            true
        }
        val first=checkNotNull(manager.fetchPhotoByHandle(42))
        assertEquals("123:20241212T120000.1",first.captureProof158)
        assertEquals(first,manager.fetchPhotoByHandle(42))
        assertEquals(1,reads)
        val weak=first.copy(captureProof158=null)
        val stale=manager.studioSource47(weak,ctx.cacheDir)
        println("old-event=123 current=124 actualReads=$reads oldUri=$stale")
        assertNull(stale)
        assertEquals(3,reads)
        assertTrue(StudioSource47.root(ctx.cacheDir).listFiles().orEmpty().isEmpty())
        swap=false
        val fresh=checkNotNull(manager.studioSource47(weak,ctx.cacheDir))
        assertEquals(5,reads)
        assertEquals("124:20241212T120000.1",manager.rawPairs47.source(fresh)?.source?.jpeg?.captureProof158)
        assertEquals(first,manager.fetchPhotoByHandle(42))
        assertEquals(5,reads)
        Unit
    }
}
