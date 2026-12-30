package com.nikonlink.app.device.usb

import com.nikonlink.app.camera.gallery.PreviewTransfer
import com.nikonlink.app.camera.liveview.AfFramePacer
import com.nikonlink.app.camera.liveview.UsbFrameWindow
import org.junit.Assert.*
import org.junit.Test

class UsbStartupTraceTest {
    @Test fun distinguishSystemGrantFromExplicitRequestAcrossPowerCycles() {
        var now = 100L
        val log = mutableListOf<String>()
        val trace = UsbStartupTrace({ now }) { stage, ms, delta, round ->
            log.add("$round/$stage/$ms/$delta")
        }
        trace.detected(false, 3)
        trace.detected(false, 2)
        now += 60
        trace.mark("grant_ready")
        now += 40
        trace.mark("connected")
        assertTrue(trace.warming)
        trace.reset()
        trace.detected(true, 0)
        assertFalse(trace.warming)
        assertEquals(listOf("1/enum_no_grant/3/3", "1/grant_ready/63/60",
            "1/connected/103/40", "2/enum_granted/0/0"), log)
    }

    @Test fun slowOrHiddenFramesCannotReportStableThirty() {
        var now = 1L
        val events = mutableListOf<String>()
        val trace = UsbStartupTrace({ now }) { stage, _, _, _ -> events.add(stage) }
        trace.detected(true, 0)
        trace.mark("start_lv")
        repeat(16) { now += 40; trace.frame(33, true) }
        repeat(14) { now += 33; trace.frame(33, false) }
        assertFalse(events.contains("stable_33"))
        repeat(17) { now += 33; trace.frame(33, true) }
        assertEquals(1, events.count { it == "first_decoded" })
        assertEquals(1, events.count { it == "stable_33" })
        assertFalse(trace.warming)
    }

    @Test fun boundedMetadataDelayEvenWhenNoFramesReachScreen() {
        var now = 100L
        val trace = UsbStartupTrace({ now }) { _, _, _, _ -> }
        trace.detected(true, 0)
        trace.mark("connected")
        now += 501
        assertFalse(trace.warming)
        trace.mark("start_lv")
        assertTrue(trace.warming)
        now += 1601
        assertFalse(trace.warming)
    }

    @Test fun focusClockReleasesAfterTouchHoldOrPhysicalFocus() {
        var now = 100L
        val focus = UsbFocusClock { now }
        focus.feedback(-1)
        assertFalse(focus.active)
        focus.start()
        assertTrue(focus.active)
        now += 700
        assertFalse(focus.active)
        focus.hold(true)
        now += 3000
        assertTrue(focus.active)
        focus.hold(false)
        assertFalse(focus.active)
        focus.feedback(1)
        assertTrue(focus.active)
        now += 200
        assertFalse(focus.active)
    }

    @Test fun twentyFpsPacingCorrectsSmallWakeJitterWithoutBurstingAfterSlowCommand() {
        val p = AfFramePacer()
        assertEquals(44L, p.delayMs(true, 1000, 6))
        assertEquals(40L, p.delayMs(true, 1053, 7))
        assertEquals(0L, p.delayMs(true, 1100, 80))
        assertEquals(45L, p.delayMs(true, 1180, 5))
        assertEquals(0L, p.delayMs(false, 1200, 5))
        assertEquals(42L, p.delayMs(true, 1317, 8))
    }

    @Test fun loggedAfPercentilesUseConsecutiveFocusedIntervalsAndKeepFreezes() {
        val meter = UsbFrameWindow(0)
        repeat(20) { meter.sample((it + 1) * 50L, true, focusing = true) }
        meter.sample(1200, true, focusing = true)
        val stats = checkNotNull(meter.sample(5000, false)).toMap()
        assertEquals(20, stats["af_intervals"])
        assertEquals(50L, stats["af_p95_ms"])
        assertEquals(200L, stats["af_freeze_ms"])
        assertEquals(3800L, stats["freeze_ms"])
    }

    @Test fun smallChunksShareATotalBudgetButAlbumBatchRetainsNormalSize() {
        val budget = UsbFrameBudget()
        budget.acquired(100)
        repeat(4) { budget.record(false, true, 1, 3) }
        assertTrue(budget.shouldYield(112, bulk = true))
        assertFalse(budget.shouldYield(112))
        assertFalse(budget.shouldYield(136, bulk = true))
        budget.acquired(135)
        assertFalse(budget.shouldYield(136, bulk = true))
        budget.record(false, false, 2, 6, catalog = true, yielded = 5)
        val stats = budget.drain().toMap()
        assertEquals(6L, stats["catalog_ms"])
        assertEquals(5L, stats["yield_ms"])
        val window = PreviewTransfer()
        assertEquals(131072, window.size(4194304, true, true))
        assertEquals(4194304, window.size(4194304, false, true))
    }

    @Test fun pressureRecoveryAndServiceTailAreIndependentOfVoluntaryYield() {
        val b = UsbFrameBudget()
        for (i in 1L..20L) {
            b.record(false, true, 20 - i, i, yielded = 23, bytes = 131_072, firstMs = i / 2)
            b.record(true, false, i, i + 5, bytes = 4096, firstMs = 3)
        }
        val report = b.drain().toMap()
        assertEquals(19L, report["chunk_hold_p95_ms"])
        assertEquals(18L, report["chunk_wait_p95_ms"])
        assertEquals(19L, report["wait_p95_ms"])
        assertEquals(24L, report["frame_hold_p95_ms"])
        assertEquals(20L * 4096, report["frame_bytes"])
        assertEquals(20L * 131_072, report["chunk_bytes"])
        assertEquals(460L, report["yield_ms"])
        assertTrue(b.congested)
        repeat(6) { b.record(true, false, 0, 2) }
        assertFalse(b.congested)
        assertEquals(-1L, b.drain().toMap()["chunk_hold_p95_ms"])
    }

    @Test fun redrawsOfSameBitmapAndHiddenFramesNeverInflateDrawRate() {
        val b = UsbFrameBudget()
        b.decoded(true)
        b.drawn(100)
        b.drawn(110)
        b.decoded(true)
        b.decoded(true)
        b.drawn(160)
        b.decoded(false)
        b.drawn(800)
        b.decoded(true)
        b.drawn(950)
        val report = b.drain().toMap()
        assertEquals(4, report["decoded"])
        assertEquals(3, report["drawn"])
        assertEquals(60L, report["draw_p95_ms"])
        assertEquals(60L, report["draw_freeze_ms"])
    }

    @Test fun previewAdbMetricsRejectArbitraryFieldsAndNonUsbEvents() {
        val sample = arrayOf("stage" to "connected", "enum_id" to 2, "serial" to 123456,
            "file" to "sample.nef", "session" to "/bus/usb/002/002", "stage" to "private")
        val logger = com.nikonlink.app.shared.common.AppEventLogger
        assertEquals("usb_timing stage=connected enum_id=2", logger.previewUsbLine("usb_timing", sample))
        assertNull(logger.previewUsbLine("model_raw", sample))
        assertNull(logger.previewUsbLine("photo_publish", sample))
    }
}
