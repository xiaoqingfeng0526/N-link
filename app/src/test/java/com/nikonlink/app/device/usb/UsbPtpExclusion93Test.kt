package com.nikonlink.app.device.usb

import android.hardware.usb.*
import com.camerakit.api.CameraError
import com.camerakit.usb.*
import io.mockk.*
import org.junit.Assert.*
import org.junit.Test

class UsbPtpExclusion93Test {
    // Raw 18-byte device + 32-byte config from the Z6II C1.70 / Y700 field receipt.
    private val descriptor=("1201100200000040b0044c04700101020301"+
        "0902200001010040000904000002fff000040705810200020007050202000200")
        .chunked(2).map {it.toInt(16)}
    private fun le(i:Int)=descriptor[i]+256*descriptor[i+1]
    private fun face(c:Int=descriptor[32],s:Int=descriptor[33],p:Int=descriptor[34]):UsbInterface {
        val intf=mockk<UsbInterface>()
        every { intf.interfaceClass } returns c
        every { intf.interfaceSubclass } returns s
        every { intf.interfaceProtocol } returns p
        every { intf.endpointCount } returns descriptor[31]
        for(i in 0..1){
            val at=36+7*i
            val ep=mockk<UsbEndpoint>()
            every {ep.type} returns (descriptor[at+3] and 3)
            every {ep.direction} returns (descriptor[at+2] and 0x80)
            every {ep.address} returns descriptor[at+2]
            every {ep.maxPacketSize} returns le(at+4)
            every {intf.getEndpoint(i)} returns ep
        }
        return intf
    }
    private fun device(vararg interfaces:UsbInterface):UsbDevice {
        val dev=mockk<UsbDevice>()
        every {dev.vendorId} returns le(8)
        every {dev.productId} returns le(10)
        every {dev.interfaceCount} returns interfaces.size
        interfaces.forEachIndexed{i,f-> every {dev.getInterface(i)} returns f}
        return dev
    }
    private fun excluded(vararg ifaces:UsbInterface){
        val dev=device(*ifaces)
        val connection=mockk<UsbDeviceConnection>(relaxed=true)
        val ex=assertThrows(UsbPtpTransportException::class.java){UsbPtpTransport.open(connection,dev)}
        assertEquals(UsbPtpTransportFailure.NO_PTP_INTERFACE,ex.failure)
        assertThrows(CameraError.Protocol::class.java){UsbPtpLink.open(connection,dev)}
        verify { connection wasNot Called }
    }
    @Test fun originalModeNotAdvertisedAsPtpByDiscovery() {
        val ctx=mockk<android.content.Context>()
        every {ctx.applicationContext} returns ctx
        every {ctx.getSystemService(android.content.Context.USB_SERVICE)} returns null
        val discovery=UsbCameraDiscovery(ctx)
        assertFalse(discovery.isNikonPtp(device(face())))
        assertFalse(discovery.isNikonPtp(device(face(0xff,0x41,3))))
        assertTrue(discovery.isNikonPtp(device(face(),face(6,1,1))))
        assertTrue(discovery.isNikonPtp(device(face(0xff,0,0))))
    }
    @Test fun stockIphoneRealDescriptor(){
        val stock=face()
        assertEquals(50,descriptor.size)
        assertEquals(0x04b0,le(8));assertEquals(0x044c,le(10))
        assertEquals(0x81,stock.getEndpoint(0).address)
        assertEquals(0x02,stock.getEndpoint(1).address)
        assertEquals(512,stock.getEndpoint(0).maxPacketSize)
        excluded(stock)
    }
    @Test fun dedicatedAndCompositeDoNotBecomePtp(){
        excluded(face(0xff,0x41,3))
        excluded(face(),face(0xff,0x41,3))
    }
    private fun accepted(standard:Boolean){
        val compatible=face(0xff,0,0)
        val preferred=if (standard) face(6,1,1) else compatible
        val base=listOf(face(),face(0xff,0x41,3),compatible)
        val device=device(*(if(standard) base+preferred else base).toTypedArray())
        for(i in 0..1){
            val c=mockk<UsbDeviceConnection>(relaxed=true)
            every {c.claimInterface(preferred,true)} returns true
            if(i==0)assertSame(preferred,UsbPtpTransport.open(c,device).usbInterface)
            else UsbPtpLink.open(c,device)
            verify(exactly=1){c.claimInterface(preferred,true)}
            verify(exactly=1){c.claimInterface(any(),any())}
        }
    }
    @Test fun sameCameraStandardPtpRemainsFirst()=accepted(true)
    @Test fun legacyBidirectionalTransportStillWorks()=accepted(false)
}
