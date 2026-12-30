package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.atomic.AtomicLong

/** Only the private instrumentation enables this on the isolated package. Defaults stay frozen. */
internal object P5MonitorExperiment {
    @Volatile var localWait=false
    @Volatile var pressureMs=0L
    private val until=AtomicLong(0L)
    fun arm(now:Long) {
        val length=pressureMs.coerceIn(0L,2200L)
        if(length>0)until.compareAndSet(0,now+length)
    }
    fun tightens(now:Long)=pressureMs!=0L&&now<until.get()
    fun reset(){until.set(0L);pressureMs=0L;localWait=false}
}
