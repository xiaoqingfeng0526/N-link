package com.nikonlink.app.camera.liveview.video

import org.junit.Assert.*
import org.junit.Test

class MonitorEpoch94Test {
    @Test fun oldWarmRenderCannotCommitAfterOffOn() {
        val warm=VideoAux(look=true,lookEpoch94=1)
        assertTrue(warm.stillApplies94(warm.copy(histogram=true)))
        assertFalse(warm.stillApplies94(warm.copy(look=false)))
        assertFalse(warm.stillApplies94(warm.copy(lookEpoch94=3)))
    }
    @Test fun objectIdentityAloneDoesNotRenewATransform() {
        val a=MonitorLut47.prepare(2,FloatArray(24))
        val b=MonitorLut47.prepare(2,FloatArray(24))
        val frame=VideoAux(look=true,photoLut47=a,lookEpoch94=13)
        assertFalse(frame.stillApplies94(frame.copy(photoLut47=b)))
        assertFalse(frame.stillApplies94(frame.copy(lookEpoch94=15)))
        assertTrue(frame.stillApplies94(frame.copy(waveform=true)))
    }
    @Test fun oldMetricsKeepTheirOwnFailureIdentity() {
        val meter=VideoMetrics("test")
        assertNull(meter.read().failedLook94)
        meter.failedLook94=17
        val old=meter.read()
        meter.failedLook94=null
        assertEquals(17L,old.failedLook94)
        assertNull(meter.read().failedLook94)
    }
}
