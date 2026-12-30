package com.nikonlink.app.camera.liveview.video
import org.junit.Assert.*
import org.junit.Test

class MonitorHandoff95Test {
    @Test fun oldVisibleAndOldHidePreserveProducingEpoch() {
        val events=mutableListOf<MonitorVisibility95>()
        val handoff=MonitorLayer48.scoped { events+=it }
        handoff.firstEffect(handoff.newEffect(),1)
        handoff.direct()
        handoff.submittedDirect(100,2)
        handoff.rendered(100)
        handoff.firstEffect(handoff.newEffect(),3)
        handoff.rendered(110)
        assertEquals(listOf(true to 1L,false to 2L,true to 3L),events.map{it.visible to it.lookEpoch94})
        assertEquals(listOf(true),events.filter{it.lookEpoch94==3L}.map{it.visible})
    }
    @Test fun directOutputWaitsForNewChoiceAfterIgnoredOldHide() {
        val events=mutableListOf<MonitorVisibility95>()
        val handoff=MonitorLayer48.scoped { events+=it }
        handoff.direct()
        handoff.submittedDirect(150,10)
        handoff.submittedDirect(160,11)
        handoff.rendered(150)
        assertTrue(events.isEmpty())
        handoff.rendered(160)
        handoff.rendered(170)
        assertEquals(listOf(MonitorVisibility95(false,11)),events)
    }
    @Test fun delayedAuxiliaryFollowsItsSamplingRequest() {
        val aux=VideoAux(lookEpoch94=8)
        val sample=RawVideoAssist.analyze(IntArray(1),1,1,aux)
        assertEquals(8L,sample.lookEpoch94)
    }
}
