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
    @Test fun switchDropsPartialAndIgnoresLateCodecAtSamePts() {
        val p=PortFixture87()
        fun le(bytes: ByteArray)=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val idr=checkNotNull(javaClass.getResourceAsStream("/fixtures/lx87/photo.bin")).use { it.readBytes() }
        val partial=idr.copyOf(1024)
        le(partial).putInt(44,2).putInt(48,33333)
        val next=idr.copyOf()
        val header=le(next)
        var offset=0
        while (offset<next.size) {
            header.putInt(offset+12,4)
            offset+=32+header.getInt(offset+20)
        }
        val first=idr+partial
        var data=first
        var read=0
        p.nextRead={ dst ->
            val n=minOf(data.size-read,dst.size)
            if(n==0) p.stopped=true
            data.copyInto(dst,0,read,read+n)
            read+=n
            if (read==data.size && data===first) {
                p.pending=p.offer.copyOf().also { le(it).putInt(16,4) }
                data=next
                read=0
            }
            n
        }
        val events=mutableListOf<String>()
        val provider=LxProvider87(mode,3,1024,noFiles,{},{events+=it},{p.now}) { p }
        val surface=mockk<Surface>()
        every { surface.isValid } returns true
        val metrics=VideoMetrics("rebind")
        val listeners=mutableListOf<MediaCodec.OnFrameRenderedListener>()
        val codecs=List(2) { index ->
            val codec=mockk<MediaCodec>(relaxed=true)
            var pending=false
            val buffer=ByteBuffer.allocate(mode.maxAu+index)
            every { codec.canonicalName } returns "test-only"
            every { codec.setOnFrameRenderedListener(any(),any()) } answers {
                firstArg<MediaCodec.OnFrameRenderedListener?>()?.let { listeners+=it }
                Unit
            }
            every { codec.dequeueInputBuffer(any()) } returns 7
            every { codec.getInputBuffer(7) } returns buffer
            every { codec.queueInputBuffer(7,0,any(),0L,any()) } answers { pending=true }
            every { codec.dequeueOutputBuffer(any(),any()) } answers {
                if (!pending) MediaCodec.INFO_TRY_AGAIN_LATER else {
                    pending=false
                    firstArg<MediaCodec.BufferInfo>().set(0,1,0L,0)
                    9
                }
            }
            every { codec.getOutputFormat(9) } returns android.media.MediaFormat.createVideoFormat("video/avc",1024,682)
            codec
        }
        every { codecs[1].releaseOutputBuffer(9,true) } answers {
            listeners[0].onFrameRendered(codecs[0],0L,0L)
            assertEquals(0L,metrics.read().framesRendered)
            repeat(2) { listeners[1].onFrameRendered(codecs[1],0L,0L) }
        }
        mockkObject(LxHardware)
        try {
            every { LxHardware.probe(mode) } returns LxAvailability(mode,listOf("test-only"),emptyList(),null,null)
            every { LxHardware.open(any(),surface) } returnsMany codecs
            provider.acquire(MonitorAcquire(1){p.stopped}).use {
                LxReplay.play(it.source as Lx65Source,surface,metrics,{p.stopped},{error("pump")},{_,_->})
            }
            val totals=metrics.read()
            val last=checkNotNull(totals.lx)
            assertEquals(listOf(2,2),p.kinds)
            assertEquals(2L,totals.decoded)
            assertEquals(1L,totals.framesRendered)
            assertEquals(4L,last.generation)
            assertEquals(1L,last.decoded)
            assertEquals(1L,last.rendered)
            assertEquals(1L,last.complete)
            assertEquals(1L,last.queued)
            assertEquals(mode.maxAu+1,last.minSlotBytes)
            assertEquals(1L,totals.rejected)
            val before=last.copy(generation=3,rendered=0,minSlotBytes=mode.maxAu)
            assertEquals(listOf(before.event(),last.event()),events.filter{it.startsWith("lx-stats ")})
        } finally {
            unmockkObject(LxHardware)
        }
    }
    @Test fun photoStartsOnlyOnReservedSlot()=exercise(false,mode.maxAu)
    @Test fun standbyStartsOnlyOnReservedSlot()=exercise(true,mode.maxAu)
    @Test fun oneByteShortDeclinesWithoutReading()=exercise(false,mode.maxAu-1)
    @Test fun slotShrinksAfterReady()=exercise(false,mode.maxAu,shrink=true)
    @Test fun noAckNoBytes()=exercise(true,mode.maxAu,accept=false)
    private fun exercise(standby:Boolean,capacity:Int,shrink:Boolean=false,accept:Boolean=true) {
        val p=PortFixture87()
        p.readyAccepted=accept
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
        var slots=0
        every { codec.getInputBuffer(7) } answers {
            if (++slots > 1 && shrink) ByteBuffer.allocate(capacity-1) else actual
        }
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
            val stats=checkNotNull(meters.read().lx)
            assertTrue(stats.finished)
            assertEquals(listOf(1L,1L,3L),listOf(stats.session,stats.epoch,stats.generation))
            assertEquals(spec,stats.mode)
            assertEquals(spec.maxAu,stats.negotiatedMaxAu)
            assertEquals(if(shrink)capacity-1 else capacity,stats.minSlotBytes)
            assertEquals(1,stats.decoderStarts)
            assertEquals(accept && capacity>=spec.maxAu,stats.usbReady)
            assertEquals(if(stats.usbReady==true) 1L else 0L,stats.complete)
            assertEquals(if(stats.complete>0)expected else 0,stats.completePeakBytes)
            assertEquals(if(outcome.isSuccess)1L else 0L,stats.queued)
            assertEquals(if(outcome.isSuccess)expected else 0,stats.queuedPeakBytes)
            assertEquals(0L,stats.decoded)
            assertEquals(0L,stats.rendered)
            assertEquals(listOf(stats.event()),events.filter{it.startsWith("lx-stats ")})
            if(!accept || shrink) {
                assertTrue(outcome.isFailure)
                assertEquals(listOf(2),p.kinds)
                if(!accept)assertEquals(0,p.reads)
                verify(exactly=0){codec.queueInputBuffer(any(),any(),any(),any(),any())}
            } else if(capacity<spec.maxAu) {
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
