package com.nikonlink.app.camera.liveview.video

import org.junit.Assert.*
import org.junit.Test

class MonitorAux83Test {
    @Test fun togglingToolsAndReturningToSameSelectionRejectsOldSample() {
        val requested=VideoAux(waveform=true,zebraIre=90,look=true,lookEpoch94=14)
        val a=requested.presented83(VideoAux())
        val sample=RawVideoAssist.analyze(IntArray(8*8){0xffffffff.toInt()},8,8,a)
        assertTrue(sample.applies83(a))
        assertTrue(sample.applies83(requested.presented83(a)))
        val peak=VideoAux(peaking=true,look=true,lookEpoch94=14).presented83(a)
        assertFalse(sample.applies83(peak))
        assertFalse(sample.applies83(requested.presented83(peak)))
        // The underlying image LUT did not change. Do not restart rendering it.
        assertTrue(a.stillApplies94(peak))
        assertFalse(sample.applies83(a.copy(lookEpoch94=15)))
    }

    @Test fun eachMeterCanChangeWhileOthersRemainActive() {
        val all=VideoAux(histogram=true,waveform=true,zebraIre=90,peaking=true)
        val old=VideoAuxSample(null,null,null,2,2,all.lookEpoch94,all.assistEpoch83)
        for (changed in listOf(all.copy(histogram=false),all.copy(waveform=false),
            all.copy(zebraIre=80),all.copy(peaking=false),all.copy(zebraIre=null),VideoAux())) {
            assertFalse(old.applies83(changed.presented83(all)))
        }
    }
}
