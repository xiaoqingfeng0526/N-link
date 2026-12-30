package com.nikonlink.app.camera.liveview.video

import java.io.Closeable
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

internal data class MonitorAcquire(val readerGeneration:Long,val stopped:()->Boolean)
/** Provider opens an already-authorized stream, with fresh negotiated epoch and close ownership. */
internal interface CameraMonitorProvider {
    fun acquire(request:MonitorAcquire):MonitorLease
    /** Called on the serialized session worker, before returning the existing lease. */
    fun onLeaving(rateHint:Int):Boolean=false
}
internal class MonitorLease(val source:ShootingVideoSource,private val release:()->Unit):Closeable {
    override fun close()=release()
}
internal object ShootingCameraMonitor {
    /** In-process integration contract; no exported Intent or speculative USB discovery. */
    fun attach(provider:CameraMonitorProvider,width:Int,height:Int):Long=
        ShootingVideoInput.select(ShootingVideoSource.Managed(provider,width,height,"相机专用 · 仅监看"))

    /** Owner selects the experimental configuration and supplies the already
     * agreed transport. No probing other USB devices or taking over PTP. */
    fun attachAuthorizedLx87(
        manager:android.hardware.usb.UsbManager,device:android.hardware.usb.UsbDevice,
        authorized:(android.hardware.usb.UsbDevice)->Boolean,
        sideband:(android.hardware.usb.UsbDeviceConnection,android.hardware.usb.UsbInterface)->LxSide87,
        mode:LxMode,firstGeneration:Long,recordBytes:Int,files:LxFile,
        report:(LxAvailability)->Unit={},event:(String)->Unit={}
    ):Long {
        LxUsbAndroid87.preflight(manager,device,authorized)
        val provider=LxProvider87(mode,firstGeneration,recordBytes,files,report,event,
            android.os.SystemClock::elapsedRealtime) {
            LxUsbAndroid87.open(manager,device,authorized,sideband)
        }
        return attach(provider,mode.width,mode.height)
    }

    /** Lab154, only after explicit dedicated single-IN authorization. The caller
     * must agree mode.maxAu independently of the LX65 record limit. */
    fun attachUsb154(
        manager:android.hardware.usb.UsbManager,device:android.hardware.usb.UsbDevice,
        authorized:(android.hardware.usb.UsbDevice)->Boolean,
        mode:LxMode,firstGeneration:Long,recordBytes:Int,files:LxFile,
        report:(LxAvailability)->Unit={},event:(String)->Unit={},
        clock:()->Long=android.os.SystemClock::elapsedRealtime
    ):Long {
        LxUsbAndroid87.preflight(manager,device,authorized)
        require(device.getConfiguration(0).getInterface(0).endpointCount==2) { "154 仅支持专用单 IN" }
        val provider=LxProvider87(mode,firstGeneration,recordBytes,files,report,event,clock) {
            LxUsbAndroid87.open(manager,device,authorized) { link, face ->
                LxSide154(link,face,recordBytes,{ authorized(device) },clock,mode.maxAu)
            }
        }
        return attach(provider,mode.width,mode.height)
    }

    fun attachAuthorizedNlv1(width:Int,height:Int,negotiated:(MonitorAcquire)->AuthorisedUsbMonitor):Long=
        attach(object:CameraMonitorProvider{
            override fun acquire(request:MonitorAcquire):MonitorLease{
                val own=negotiated(request)
                try {
                    check(!request.stopped())
                    val source=AuthorizedNlv1Monitor.openedSession(own.connection,own.claimedInterface,own.endpoint,own.packet,
                        own.descriptor,width,height,own.color)
                    return MonitorLease(source,own.release)
                }catch(t:Throwable){own.release();throw t}
            }
        },width,height)
    fun detach(ticket:Long)=ShootingVideoInput.revoke(ticket)
}
internal object MonitorOwnership {
    private val gate=ReentrantLock(true)
    private val serial=AtomicLong()
    val stale=AtomicLong();val acquired=AtomicLong();val released=AtomicLong();val live=AtomicLong()
    val peak=AtomicLong()
    fun <T> one(body:(Long)->T):T {
        gate.lockInterruptibly()
        val n=live.incrementAndGet()
        peak.updateAndGet{maxOf(n,it)}
        acquired.incrementAndGet()
        try{return body(serial.incrementAndGet())}
        finally{released.incrementAndGet();live.decrementAndGet();gate.unlock()}
    }
    fun requireLive(route:ShootingVideoSource.Managed,stopped:()->Boolean){
        if(stopped()||ShootingVideoInput.source()!==route){
            stale.incrementAndGet()
            throw IOException("监看来源已切换")
        }
    }
}

/** The provider has already completed normal USB permission, claim and negotiation. */
internal data class AuthorisedUsbMonitor(val connection:android.hardware.usb.UsbDeviceConnection,
    val claimedInterface:android.hardware.usb.UsbInterface,val endpoint:Int,val packet:Int,
    val descriptor:Nlv1Descriptor,val color:MonitorColor,val release:()->Unit)
