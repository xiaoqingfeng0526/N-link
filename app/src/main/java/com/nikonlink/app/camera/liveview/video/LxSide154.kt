package com.nikonlink.app.camera.liveview.video

import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbConstants
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Argus 154: single generation on an explicitly approved, already claimed
 * connection. All transfers are serialized by LxUsbAndroid87.Port. */
internal class LxSide154(
    private val link:UsbDeviceConnection, private val face:UsbInterface,
    private val recordBytes:Int, private val live:()->Boolean, private val clock:()->Long,
    private val maxAu:Int=262144
):LxSide87 {
    private enum class Phase { NEW, WAIT, OFFER, SENT, ACTIVE, DECLINED, CLOSED }
    @Volatile private var phase=Phase.NEW
    private var start:Long?=null
    private lateinit var route:LxMap87
    private lateinit var proposal:LxOffer91
    private val endpoints=(0 until face.endpointCount).map { face.getEndpoint(it) }
    init {
        require(recordBytes==1024 || recordBytes==4096)
        require(face.interfaceClass==0xff && face.interfaceSubclass==0x41 &&
            face.interfaceProtocol==3 && face.alternateSetting==0 && face.id in 0..255)
        require(endpoints.size==2 && endpoints.all { it.attributes==UsbConstants.USB_ENDPOINT_XFER_BULK } &&
            endpoints.count { it.address in 1..15 }==1 && endpoints.count { it.address in 129..143 }==1)
    }
    private val out=endpoints.single { it.address in 1..15 }
    override val valid:Boolean
        get() {
            if(phase==Phase.CLOSED) return false
            if(!live()) phase=Phase.CLOSED
            return phase!=Phase.CLOSED
        }
    override fun close() { phase=Phase.CLOSED }
    private inline fun <T> guarded(block:()->T):T {
        try {
            check(valid)
            val result=block()
            check(valid)
            return result
        } catch(t:Throwable) {
            close()
            throw t
        }
    }
    override fun bind(route:LxMap87)=guarded {
        check(phase==Phase.NEW)
        require(route.config.interfaceId==face.id && route.config.alternate==0 &&
            route.file==null && route.fileLimit==null && route.control==out.address &&
            route.monitor==endpoints.single { it.address>128 }.address &&
            route.config.endpoints.keys==endpoints.map { it.address }.toSet() &&
            endpoints.all { it.maxPacketSize==route.packet } &&
            route.limit>=recordBytes && route.controlLimit>=40L)
        this.route=route
        phase=Phase.WAIT
    }
    private fun budget():Int {
        check(valid)
        val now=clock()
        val origin=start ?: now.also { start=it }
        val elapsed=now-origin
        if(elapsed !in 0L..999L)throw IOException("NB91 侧带确认超时")
        return (1000L-elapsed).toInt()
    }
    private fun read(request:Int):ByteArray? {
        val data=ByteArray(40)
        val n=link.controlTransfer(0xc1,request,recordBytes,face.id,data,40,budget())
        budget()
        return when(n) {
            0 -> null
            40 -> data
            else -> throw IOException("NB91 侧带响应长度异常 $n")
        }
    }
    override fun poll():ByteArray?=guarded {
        if(phase==Phase.ACTIVE) return@guarded null
        check(phase==Phase.WAIT)
        val bytes=read(0x57) ?: return@guarded null
        val g=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(16).toLong() and 0xffffffffL
        // Validate sideband identity independently. The owner additionally checks
        // the requested generation, mode and separately agreed AU capacity.
        proposal=LxOffer91.parse(LxBinding(LxBinding.PROFILE,route.session,route.epoch,g),bytes,0,maxAu)
        phase=Phase.OFFER
        bytes
    }
    override fun isolated(generation:Long)=valid && phase==Phase.OFFER &&
        proposal.generation==generation
    override fun reply(bytes:ByteArray):Boolean=guarded {
        check(phase==Phase.OFFER)
        val expected=bytes.copyOf()
        val ready=expected.contentEquals(proposal.response(true))
        require(ready || expected.contentEquals(proposal.response(false)))
        phase=Phase.SENT
        if(link.bulkTransfer(out,expected.copyOf(),40,budget())!=40)
            throw IOException("NB91 回复未完整送达")
        budget()
        var confirmation=read(0x58)
        while(confirmation==null) {
            Thread.sleep(minOf(4,budget()).toLong())
            confirmation=read(0x58)
        }
        if(!expected.contentEquals(confirmation))throw IOException("NB91 确认与本次回复不一致")
        budget()
        phase=if(ready)Phase.ACTIVE else Phase.DECLINED
        true
    }
}
