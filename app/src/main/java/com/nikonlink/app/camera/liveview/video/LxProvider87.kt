package com.nikonlink.app.camera.liveview.video

import java.util.concurrent.atomic.AtomicBoolean

/** An explicit binding is one-shot. A Surface restart or reconnect needs a fresh
 * authorization and OFFER. Never reopen old endpoints from a previous claim. */
internal class LxProvider87(
    private val mode:LxMode, private val firstGeneration:Long, private val recordBytes:Int,
    private val files:LxFile, private val report:(LxAvailability)->Unit,
    private val event:(String)->Unit, private val clock:()->Long,
    private val openPort:()->LxPort87
):CameraMonitorProvider {
    init {
        require(firstGeneration in 1..0xffffffffL)
        require(recordBytes==1024 || recordBytes==4096)
    }
    private val acquired=AtomicBoolean()
    override fun acquire(request:MonitorAcquire):MonitorLease {
        check(!request.stopped() && acquired.compareAndSet(false,true)) { "监看绑定已结束，请重新连接" }
        val live=LxLive87.open(openPort(),mode,firstGeneration,recordBytes,request.stopped,clock)
        try {
            check(live.valid)
            return MonitorLease(Lx65Source(live.binding,mode,null,files,report,event,live),live::close)
        } catch(t:Throwable) {
            try { live.close() } catch(other:Exception) { t.addSuppressed(other) }
            throw t
        }
    }
}
