package com.nikonlink.app.camera.liveview.video

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Data-plane adapter. This component never discovers/claims/activates a USB interface,
 * sends camera/firmware commands, or attempts to use the original PTP interface.
 * An authorised caller supplies an already validated, exclusive data binding,
 * and releases it only after the reader has returned.
 */
internal object AuthorizedNlv1Monitor {
    fun openedSession(
        connection:UsbDeviceConnection,
        claimedDedicatedInterface:UsbInterface,
        explicitlyNegotiatedAddress:Int,
        explicitlyNegotiatedPacket:Int,
        descriptor:Nlv1Descriptor,
        width:Int,height:Int,color:MonitorColor,
    ):ShootingVideoSource.Nlv1Stream {
        require(claimedDedicatedInterface.interfaceClass==UsbConstants.USB_CLASS_VENDOR_SPEC&&
            claimedDedicatedInterface.interfaceSubclass==0x41&&claimedDedicatedInterface.interfaceProtocol==3)
        require(explicitlyNegotiatedPacket in setOf(512,1024)&&explicitlyNegotiatedAddress in 129..143)
        val endpoint:UsbEndpoint=(0 until claimedDedicatedInterface.endpointCount)
            .map{claimedDedicatedInterface.getEndpoint(it)}.singleOrNull{it.address==explicitlyNegotiatedAddress}
            ?:throw IllegalArgumentException("Expected one negotiated monitor IN endpoint")
        require(endpoint.type==UsbConstants.USB_ENDPOINT_XFER_BULK&&endpoint.direction==UsbConstants.USB_DIR_IN&&
            endpoint.maxPacketSize==explicitlyNegotiatedPacket)
        // If a Surface is destroyed the actor stops reading the generation. It must
        // never implicitly re-open an old endpoint on a new Surface. Caller rebinds fresh.
        val opened=AtomicBoolean(false)
        return ShootingVideoSource.Nlv1Stream(ByteInput {
            if(!opened.compareAndSet(false,true))throw IOException("监看代次已结束；重新协商后再连接")
            object:InputStream(){
                @Volatile private var done=false
                override fun read():Int {
                    val one=ByteArray(1)
                    return if(read(one,0,1)==1)one[0].toInt() and 255 else -1
                }
                override fun read(b:ByteArray,off:Int,len:Int):Int{
                    if(done)return -1
                    require(len>=0&&off>=0&&off<=b.size-len)
                    if(len==0)return 0
                    val n=connection.bulkTransfer(endpoint,b,off,minOf(16384,len),1000)
                    if(done)return -1
                    if(n<=0||n>len)throw IOException("监看读取停止；等待重新协商")
                    return n
                }
                override fun close(){done=true}
            }
        },descriptor,width,height,false,color)
    }
}

