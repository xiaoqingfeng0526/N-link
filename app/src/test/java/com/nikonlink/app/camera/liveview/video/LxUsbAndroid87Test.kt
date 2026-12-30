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
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class LxUsbAndroid87Test {
    private val manager = mockk<UsbManager>()
    private val device = mockk<UsbDevice>()
    private val cfg = mockk<UsbConfiguration>()
    private val face = mockk<UsbInterface>()
    private val input = mockk<UsbEndpoint>()
    private val output = mockk<UsbEndpoint>()
    private val link = mockk<UsbDeviceConnection>()
    private val side = mockk<LxSide87>()
    @Volatile private var authorized = true
    private fun hex(text: String) = text.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    // SS-single fixture on a nonzero interface, Android lists IN first, raw tree lists OUT first.
    private val config = hex("09022c0001010080010904040002ff4103000705020200040006300000000007058302000400063000000000")
    private val raw = hex("120100030000000934127856000100000001") + config
    init {
        every { device.vendorId } returns 0x1234
        every { device.productId } returns 0x5678
        every { device.deviceName } returns "explicit87"
        every { device.configurationCount } returns 1
        every { device.interfaceCount } returns 1
        every { device.getConfiguration(0) } returns cfg
        every { cfg.id } returns 1
        every { cfg.interfaceCount } returns 1
        every { cfg.getInterface(0) } returns face
        every { face.id } returns 4
        every { face.alternateSetting } returns 0
        every { face.interfaceClass } returns 255
        every { face.interfaceSubclass } returns 0x41
        every { face.interfaceProtocol } returns 3
        every { face.endpointCount } returns 2
        every { face.getEndpoint(0) } returns input
        every { face.getEndpoint(1) } returns output
        every { input.address } returns 0x83
        every { output.address } returns 2
        for (ep in listOf(input, output)) {
            every { ep.maxPacketSize } returns 1024
            every { ep.attributes } returns 2
        }
        every { manager.hasPermission(device) } returns true
        every { manager.deviceList } returns hashMapOf("explicit87" to device)
        every { manager.openDevice(device) } returns link
        every { link.rawDescriptors } answers { raw.copyOf() }
        every { link.claimInterface(face, false) } returns true
        every { link.releaseInterface(face) } returns true
        every { link.close() } returns Unit
        every { side.valid } returns true
        every { side.close() } returns Unit
    }

    private fun open() = LxUsbAndroid87.open(manager,device,{ authorized && it === device }) { c,f ->
        assertSame(link,c)
        assertSame(face,f)
        side
    }

    @Test fun preflightNeverOpensEvenWhenSelectionMatches() {
        fun checkSelected() = LxUsbAndroid87.preflight(manager,device,{ authorized && it === device })
        checkSelected()
        authorized=false
        assertThrows(IllegalArgumentException::class.java) { checkSelected() }
        authorized=true
        every { manager.hasPermission(device) } returns false
        assertThrows(IllegalArgumentException::class.java) { checkSelected() }
        every { manager.hasPermission(device) } returns true
        every { manager.deviceList } returns hashMapOf()
        assertThrows(IllegalArgumentException::class.java) { checkSelected() }
        every { manager.deviceList } returns hashMapOf("explicit87" to device)
        every { face.interfaceProtocol } returns 1
        assertThrows(IllegalArgumentException::class.java) { checkSelected() }
        every { face.interfaceProtocol } returns 3
        checkSelected()
        verify(exactly=0) { manager.openDevice(any()); link.claimInterface(any(),any()) }
        // A successful preflight creates no reservation and cannot bypass open-time authorization.
        authorized=false
        assertThrows(IllegalArgumentException::class.java) { open() }
        authorized=true
        open().close()
    }

    @Test fun discoversCurrentAddressAndKeepsReadBounded() {
        val calls = mutableListOf<Int>()
        every { link.controlTransfer(0xc1, any(), 0, 4, any(), any(), 1000) } answers {
            val req=arg<Int>(1)
            calls += req
            val bytes = if(req==0x56) hex("5a494e46011801010700000005000000030104003c000000")
                else hex("5a4d41500118300007000000050000000301040002000000018302000004010000000100030202000004010000400000")
            assertEquals(if(req==0x56) 24 else 60,arg<Int>(5))
            bytes.copyInto(arg<ByteArray>(4))
            bytes.size
        }
        every { link.bulkTransfer(input,any(),512,200) } returnsMany listOf(157,0,-1)
        val port = open()
        port.use {
            port.config.fill(0)
            assertArrayEquals(config,port.config)
            val route = LxDiscovery87.inspect(port)
            assertEquals(listOf(0x56,0x55,0x56),calls)
            assertEquals(0x83,route.monitor)
            assertEquals(157,port.read(route.monitor,ByteArray(512)))
            assertEquals(0,port.read(route.monitor,ByteArray(512)))
            assertThrows(IOException::class.java) { port.read(route.monitor,ByteArray(512)) }
            assertFalse(port.valid)
        }
        port.close()
        verify(exactly=1) { link.releaseInterface(face); link.close(); side.close() }
    }

    @Test fun refusesUnauthorizedAndAmbiguousBeforeOpening() {
        authorized=false
        assertThrows(IllegalArgumentException::class.java) { open() }
        authorized=true
        every { manager.hasPermission(device) } returns false
        assertThrows(IllegalArgumentException::class.java) { open() }
        every { manager.hasPermission(device) } returns true
        every { manager.deviceList } returns hashMapOf()
        assertThrows(IllegalArgumentException::class.java) { open() }
        every { manager.deviceList } returns hashMapOf("explicit87" to device)
        every { face.alternateSetting } returns 1
        assertThrows(IllegalArgumentException::class.java) { open() }
        every { face.alternateSetting } returns 0
        every { face.interfaceProtocol } returns 1
        assertThrows(IllegalArgumentException::class.java) { open() }
        every { face.interfaceProtocol } returns 3
        every { input.attributes } returns 3
        assertThrows(IllegalArgumentException::class.java) { open() }
        every { input.attributes } returns 2
        every { cfg.interfaceCount } returns 2
        assertThrows(IllegalArgumentException::class.java) { open() }
        every { cfg.interfaceCount } returns 1
        every { device.vendorId } returns 0x04b0
        every { device.productId } returns 0x044c
        assertThrows(IllegalArgumentException::class.java) { open() }
        verify(exactly=0) { manager.openDevice(any()) }
    }

    @Test fun rawAddressMismatchOrInvalidCompanionDoesNotClaim() {
        raw[18+33]=0x84.toByte()
        assertThrows(IllegalArgumentException::class.java) { open() }
        raw[18+33]=0x83.toByte()
        raw[raw.lastIndex]=1
        assertThrows(IllegalArgumentException::class.java) { open() }
        verify(exactly=0) { link.claimInterface(any(),any()) }
        verify(exactly=2) { link.close() }
    }

    @Test fun rejectsParallelClaimAndRetriesOnlyOnExplicitReopen() {
        every { link.claimInterface(face,false) } returnsMany listOf(false,true,true)
        assertThrows(IllegalStateException::class.java) { open() }
        verify(exactly=0) { link.releaseInterface(any()) }
        open().use { assertThrows(IllegalStateException::class.java) { open() } }
        open().use { assertTrue(it.valid) }
        verify(exactly=3) { manager.openDevice(device); link.claimInterface(face,false); link.close() }
        verify(exactly=2) { link.releaseInterface(face) }
    }

    @Test fun failedSidebandAlwaysReleasesAndNeverProbes() {
        assertThrows(IOException::class.java) {
            LxUsbAndroid87.open(manager,device,{true}) { _,_ -> throw IOException("side failed") }
        }
        every { side.valid } returns false
        assertThrows(IllegalStateException::class.java) { open() }
        verify(exactly=2) { link.releaseInterface(face); link.close() }
        verify(exactly=0) { link.controlTransfer(any(),any(),any(),any(),any(),any(),any()) }
    }

    @Test fun refusesWrongRequestLengthsAndWrongEndpoint() {
        for ((req,len) in listOf(0x51 to 8,0x55 to 24,0x56 to 60)) open().use { p ->
            assertThrows(IllegalArgumentException::class.java) { p.control(req,len) }
        }
        for(addr in listOf(2,0x81)) open().use { p ->
            assertThrows(IllegalArgumentException::class.java) { p.read(addr,ByteArray(64)) }
        }
        verify(exactly=0) {
            link.controlTransfer(any(),any(),any(),any(),any(),any(),any())
            link.bulkTransfer(any(),any(),any(),any())
        }
    }

    @Test fun lateTransferCannotCrossConnection() {
        every { link.bulkTransfer(input,any(),64,200) } answers { authorized=false; 40 }
        open().use { p ->
            assertThrows(IOException::class.java) { p.read(0x83,ByteArray(64)) }
            authorized=true
            assertFalse(p.valid)
            assertThrows(IOException::class.java) { p.side.poll() }
        }
        open().use { assertTrue(it.valid) }
    }

    @Test fun closeInvalidatesBeforeDrainingAndReleasesAfterLastRead() {
        val entered=CountDownLatch(1)
        val drain=CountDownLatch(1)
        every { link.bulkTransfer(input,any(),64,200) } answers {
            entered.countDown()
            check(drain.await(5,TimeUnit.SECONDS))
            22
        }
        val p=open()
        var error:Throwable?=null
        val reader=thread { error=runCatching { p.read(0x83,ByteArray(64)) }.exceptionOrNull() }
        assertTrue(entered.await(5,TimeUnit.SECONDS))
        val closer=thread { p.close() }
        try {
            val until=System.nanoTime()+2_000_000_000L
            while(p.valid && System.nanoTime()<until) Thread.sleep(1)
            assertFalse(p.valid)
            assertThrows(IllegalStateException::class.java) { open() }
            verify(exactly=0) { link.releaseInterface(any()) }
        } finally {
            drain.countDown()
            reader.join(5000)
            closer.join(5000)
        }
        assertTrue(error is IOException)
        assertFalse(closer.isAlive)
        verify(exactly=1) { link.releaseInterface(any()); link.close() }
    }
}
