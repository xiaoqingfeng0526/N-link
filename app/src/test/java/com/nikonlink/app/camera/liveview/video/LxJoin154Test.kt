package com.nikonlink.app.camera.liveview.video

import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Real managed provider + dedicated Android adapter + side154 + LX65. Only the Android USB
 * objects and the terminal AU sink are stand-ins. The marker is not a decodable AVC picture. */
class LxJoin154Test {
    @Test fun managedSelectionWaitsForMatchingConfirmationThenDeliversOneAu() = join(false)

    @Test fun wrongConfirmationEpochReleasesWithoutReceivingOrRetryingOut() = join(true)

    private fun join(wrongEpoch: Boolean) {
        val f = PortFixture87()
        // Keep lab137 HS descriptor order opposite to Android's list, and move role 3
        // to a non-default address in both the raw descriptor and its MAP entry.
        f.config[20] = 6
        f.map[25] = 6
        val raw = f.hex("120100020000004034127856000100000001") + f.config
        val ready = f.offer.copyOf().apply { this[4] = 2 }
        val confirmation = ready.copyOf().apply { if (wrongEpoch) this[12] = 2 }
        val marker = byteArrayOf(11,22,33)
        val frame = ByteBuffer.allocate(68 + marker.size).order(ByteOrder.LITTLE_ENDIAN).apply {
            for (word in intArrayOf(0x3536584c,1,1,3,1,36+marker.size,0,0,
                0x58564c4e,1,1,1,0,marker.size,0,marker.size,1)) putInt(word)
            put(marker)
        }.array()
        val manager = mockk<UsbManager>()
        val device = mockk<UsbDevice>()
        val cfg = mockk<UsbConfiguration>()
        val face = mockk<UsbInterface>()
        val input = mockk<UsbEndpoint>()
        val output = mockk<UsbEndpoint>()
        val link = mockk<UsbDeviceConnection>()
        val calls = mutableListOf<String>()
        every { device.vendorId } returns 0x1234
        every { device.productId } returns 0x5678
        every { device.deviceName } returns "join154"
        every { device.configurationCount } returns 1
        every { device.interfaceCount } returns 1
        every { device.getConfiguration(0) } returns cfg
        every { cfg.id } returns 1
        every { cfg.interfaceCount } returns 1
        every { cfg.getInterface(0) } returns face
        every { face.id } returns 3
        every { face.alternateSetting } returns 0
        every { face.interfaceClass } returns 255
        every { face.interfaceSubclass } returns 0x41
        every { face.interfaceProtocol } returns 3
        every { face.endpointCount } returns 2
        every { face.getEndpoint(0) } returns input
        every { face.getEndpoint(1) } returns output
        every { input.address } returns 0x81
        every { output.address } returns 6
        for (ep in listOf(input,output)) {
            every { ep.maxPacketSize } returns 512
            every { ep.attributes } returns 2
        }
        every { manager.hasPermission(device) } returns true
        every { manager.deviceList } returns hashMapOf("join154" to device)
        every { manager.openDevice(device) } answers { calls += "open"; link }
        every { link.rawDescriptors } answers { raw.copyOf() }
        every { link.claimInterface(face,false) } answers { calls += "claim"; true }
        every { link.releaseInterface(face) } answers { calls += "release"; true }
        every { link.close() } answers { calls += "close" }
        every { link.controlTransfer(0xc1,any(),any(),3,any(),any(),any()) } answers {
            val request = arg<Int>(1)
            assertEquals(if (request == 0x57 || request == 0x58) 1024 else 0, arg<Int>(2))
            val data = when (request) {
                0x56 -> f.info
                0x55 -> f.map
                0x57 -> if ("57" in calls) byteArrayOf() else f.offer
                0x58 -> confirmation
                else -> error("unexpected setup $request")
            }
            assertEquals(when (request) {0x56 -> 24; 0x55 -> 60; else -> 40},arg<Int>(5))
            calls += request.toString(16)
            data.copyInto(arg<ByteArray>(4))
            data.size
        }
        every { link.bulkTransfer(output,any(),40,any()) } answers {
            assertArrayEquals(ready,arg<ByteArray>(1).copyOfRange(0,40))
            calls += "out"
            40
        }
        every { link.bulkTransfer(input,any(),1024,any()) } answers {
            check(!wrongEpoch && "58" in calls && "read" !in calls)
            calls += "read"
            frame.copyInto(arg<ByteArray>(1))
            frame.size
        }
        val mode = LxMode(1024,682,30,1,31,65536)
        var stopped = false
        var t = 1L
        val ticket = ShootingCameraMonitor.attachUsb154(manager,device,{it === device},
            mode,3L,1024,LxFile { _,_,_,_ -> error("unexpected file") },clock = { ++t })
        try {
            assertTrue(calls.isEmpty())
            val owner = ShootingVideoInput.source() as ShootingVideoSource.Managed
            owner.provider.acquire(MonitorAcquire(1L) { stopped }).use { lease ->
                val source = lease.source as Lx65Source
                val live = checkNotNull(source.live)
                assertEquals(LxBinding(LxBinding.PROFILE,1,1,3),source.binding)
                assertEquals(mode,source.mode)
                val wire = Lx65Wire(source.binding,mode.maxAu,source.files,object : LxSink {
                    override fun reset(generation: Long) {
                        assertEquals(3L,generation)
                        calls += "slot"
                    }
                    override fun packet(au: LxPacket) {
                        assertEquals(3L,au.generation)
                        assertEquals(1L,au.seq)
                        assertTrue(au.key)
                        assertArrayEquals(marker,au.data.copyOf(au.length))
                        calls += "au"
                    }
                },1024)
                val receive = { live.receive(wire) { stopped = true } }
                if (wrongEpoch) {
                    assertThrows(java.io.IOException::class.java) { receive() }
                    assertEquals(0L,wire.completed)
                } else {
                    receive()
                    wire.end()
                    assertEquals(1L,wire.completed)
                }
            }
        } finally {
            ShootingCameraMonitor.detach(ticket)
        }
        val prefix = listOf("open","claim","56","55","56","57","slot","56","55","56","out","58")
        val tail = if (wrongEpoch) emptyList() else listOf("read","au")
        assertEquals(prefix + tail + listOf("release","close"),calls)
        verify(exactly=1) { link.bulkTransfer(output,any(),40,any()) }
        verify(exactly=if(wrongEpoch) 0 else 1) { link.bulkTransfer(input,any(),any(),any()) }
        assertNull(ShootingVideoInput.source())
    }
}
