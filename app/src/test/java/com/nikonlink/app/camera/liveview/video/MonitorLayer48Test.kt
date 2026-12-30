package com.nikonlink.app.camera.liveview.video

import org.junit.Assert.*
import org.junit.Test

class MonitorLayer48Test {
    @Test fun lateDirectCallbackCannotCoverNewEffect() {
        val shown = mutableListOf<Boolean>()
        val handoff = MonitorLayer48 { shown += it }
        handoff.firstEffect(handoff.newEffect())
        handoff.direct()
        handoff.submittedDirect(200)
        handoff.firstEffect(handoff.newEffect())
        handoff.rendered(200)
        handoff.rendered(201)
        assertEquals(listOf(true, true), shown)
    }
    @Test fun firstMatchingOrLaterDirectFrameHidesOnce() {
        val shown = mutableListOf<Boolean>()
        val handoff = MonitorLayer48 { shown += it }
        val first = handoff.newEffect()
        handoff.firstEffect(first)
        handoff.direct()
        handoff.rendered(200)
        handoff.submittedDirect(400)
        handoff.submittedDirect(405)
        handoff.rendered(390)
        assertEquals(listOf(true), shown)
        handoff.rendered(402)
        handoff.rendered(405)
        handoff.firstEffect(first)
        assertEquals(listOf(true, false), shown)
    }
    @Test fun revokedEffectMustNeverReshowAfterSignalChange() {
        val shown = mutableListOf<Boolean>()
        val handoff = MonitorLayer48 { shown += it }
        val stale = handoff.newEffect()
        handoff.invalidate()
        handoff.firstEffect(stale)
        assertEquals(listOf(false), shown)
    }
}
