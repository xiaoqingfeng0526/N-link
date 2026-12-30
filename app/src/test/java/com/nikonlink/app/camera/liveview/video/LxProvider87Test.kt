package com.nikonlink.app.camera.liveview.video

import android.media.MediaCodec
import android.view.Surface
import io.mockk.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Real managed provider + player, synthetic lab137 first IDR, fake port and decoder.
 * No USB, hardware or presentation claim. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=android.app.Application::class)
class LxProvider87Test {
    private val mode=LxMode(1024,682,30,1,31)
    private val noFiles=LxFile { _,_,_,_->error("file lane") }
    @Test fun cancelledBeforeOpenAndNoReuseAfterRelease() {
        val p=PortFixture87()
        var opens=0
        val provider=LxProvider87(mode,3,1024,noFiles,{},{},{p.now}) { opens++;p }
        assertTrue(runCatching { provider.acquire(MonitorAcquire(1){true}) }.isFailure)
        assertEquals(0,opens)
        provider.acquire(MonitorAcquire(2){false}).use {
            assertEquals(mode.width to mode.height,it.source.size)
            assertNull((it.source as Lx65Source).input)
        }
        assertEquals(listOf(3),p.kinds)
        assertEquals(1,p.closes)
        assertTrue(runCatching { provider.acquire(MonitorAcquire(3){false}) }.isFailure)
        assertEquals(1,opens)
    }
    @Test fun unknownAndPtpNeverDisplaceManagedSelection() {
        val manager=mockk<android.hardware.usb.UsbManager>()
        val device=mockk<android.hardware.usb.UsbDevice>()
        every { device.vendorId } returns 0x04b0
        every { device.productId } returns 0x044c
        val previous=ShootingVideoInput.source()
        assertTrue(runCatching {
            ShootingCameraMonitor.attachAuthorizedLx87(manager,device,{true},{_,_->error("sideband")},
                mode,3,1024,noFiles)
        }.exceptionOrNull() is IllegalArgumentException)
        verify(exactly=0) { manager.openDevice(any()) }
        assertSame(previous,ShootingVideoInput.source())
    }
    @Test fun photoStartsOnlyOnReservedSlot()=exercise(false,mode.maxAu)
    @Test fun standbyStartsOnlyOnReservedSlot()=exercise(true,mode.maxAu)
    @Test fun oneByteShortDeclinesWithoutReading()=exercise(false,mode.maxAu-1)
    private fun exercise(standby:Boolean,capacity:Int) {
        val p=PortFixture87()
        val spec=if(standby)mode.copy(height=576) else mode
        if(standby) ByteBuffer.wrap(p.offer).order(ByteOrder.LITTLE_ENDIAN).putInt(20,2).putInt(28,576)
        val name=if(standby)"video" else "photo"
        val bytes=checkNotNull(javaClass.getResourceAsStream("/fixtures/lx87/$name.bin")).use { it.readBytes() }
        val expected=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(52)
        val actual=ByteBuffer.allocate(capacity)
        var off=0
        p.nextRead={ data->
            val n=minOf(bytes.size-off,data.size)
            if(n==0)p.stopped=true
            bytes.copyInto(data,0,off,off+n)
            off+=n
            n
        }
        val caps=mutableListOf<LxAvailability>()
        val events=mutableListOf<String>()
        val provider=LxProvider87(spec,3,1024,noFiles,{caps+=it},{events+=it},{p.now}) { p }
        val codec=mockk<MediaCodec>(relaxed=true)
        val surface=mockk<Surface>()
        every { surface.isValid } returns true
        every { codec.canonicalName } returns "test-only"
        every { codec.dequeueInputBuffer(any()) } answers {
            check(p.replies.isEmpty())
            7
        }
        every { codec.getInputBuffer(7) } returns actual
        every { codec.dequeueOutputBuffer(any(),any()) } returns MediaCodec.INFO_TRY_AGAIN_LATER
        val meters=VideoMetrics("test")
        mockkObject(LxHardware)
        try {
            every { LxHardware.probe(spec) } returns LxAvailability(spec,listOf("test-only"),emptyList(),null,null)
            every { LxHardware.open(any(),surface) } returns codec
            val outcome=runCatching {
                provider.acquire(MonitorAcquire(1){p.stopped}).use {
                    LxReplay.play(it.source as Lx65Source,surface,meters,{p.stopped},{error("replay pump")},{_,_->})
                }
            }
            if(capacity<spec.maxAu) {
                assertTrue(outcome.exceptionOrNull() is java.io.IOException)
                assertEquals(listOf(3),p.kinds)
                assertEquals(0,p.reads)
            } else {
                outcome.getOrThrow()
                assertEquals(listOf(2),p.kinds)
                assertEquals(1L,meters.offered.get())
                assertEquals(bytes.size.toLong(),meters.bytes.get())
                assertEquals(expected,actual.position())
                assertTrue(events.contains("usb g=3 bytes=${bytes.size} au=1 truncated=0 queued=1 decoded=0 rendered=0"))
                verify(exactly=1){codec.queueInputBuffer(7,0,expected,0L,MediaCodec.BUFFER_FLAG_KEY_FRAME)}
            }
            assertTrue(caps.any{it.slotBytes==capacity})
            assertEquals(1,p.closes)
            verify(exactly=1){codec.release()}
        } finally {
            unmockkObject(LxHardware)
        }
    }
}
