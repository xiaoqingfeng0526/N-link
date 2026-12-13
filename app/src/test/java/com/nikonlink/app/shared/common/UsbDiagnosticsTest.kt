package com.nikonlink.app.shared.common

import com.nikonlink.app.device.usb.UsbConnectionState
import com.nikonlink.app.shared.common.UsbDiagnostics.Action
import com.nikonlink.app.shared.common.UsbDiagnostics.Source
import org.junit.Assert.*
import org.junit.Test

class UsbDiagnosticsTest {
    private var t = 0L
    private var wall = 1_797_000_000_000L
    private val log = UsbDiagnostics({ t }, { wall })
    private fun click() = log.snapshot(UsbConnectionState.CONNECTED, preview = true, standby = false)

    @Test fun inclusiveLastThirtySecondsUseMonotonicTimeOnly() {
        log.observe(Action.ATTACH, Source.BROADCAST, 1, 1)
        log.frame(1)
        t = 1L
        log.observe(Action.CHECK, Source.STARTUP, 1, 1, granted = true)
        log.frame(1)
        t = 30_000
        log.frame(1)
        assertTrue("t_ms=-30000 usb_flow action=ATTACH" in click().render())
        t++
        wall -= 3_600_000
        log.frame(1)
        val text = click().render()
        assertFalse("action=ATTACH" in text)
        assertTrue("t_ms=-30000 usb_flow action=CHECK" in text)
        assertTrue("t_ms=0 usb_frames" in text)
        assertTrue("available_ms=30000" in text)
        assertEquals(3, Regex("new_frames=([0-9]+)").findAll(text).sumOf { it.groupValues[1].toInt() })
        assertTrue("last_frame_age_ms=0" in text)
        assertTrue(text.trim().lines().last().startsWith("t_ms=0 usb_snapshot"))
    }

    @Test fun oldGenerationDoesNotCreateGhostFramesOnReconnect() {
        log.observe(Action.OPEN, Source.PTP, 1, 1)
        log.frame(1)
        t = 200
        log.frame(1)
        log.observe(Action.LOST, Source.MONITOR, 1, 1)
        log.observe(Action.CLOSE, Source.PTP, 1, 2)
        t = 222
        log.observe(Action.DETACH, Source.BROADCAST, 1, 2)
        log.observe(Action.ATTACH, Source.BROADCAST, 1, 2, matched = false)
        log.observe(Action.CHECK, Source.GRANT_PROBE, 2, 2, granted = false)
        log.observe(Action.REQUEST, Source.SHOOTING_BUTTON, 2, 2, pending = true)
        log.observe(Action.PERMISSION_RESULT, Source.CALLBACK, 2, 2, granted = true)
        log.observe(Action.OPEN, Source.PTP, 2, 3)
        log.frame(1)
        log.frame(3)
        val text = click().render()
        assertTrue("gap_ms=200" in text)
        assertTrue("session=1 enum_id=1 new_frames=2" in text)
        assertTrue("session=3 enum_id=2 new_frames=1" in text)
        assertTrue("action=REQUEST source=SHOOTING_BUTTON" in text)
        assertTrue("action=PERMISSION_RESULT source=CALLBACK" in text)
        assertTrue("cause=UNLABELED" in text)
    }

    @Test fun consecutiveClicksAreIndependentImmutableAndExposeInFlightCommand() {
        log.observe(Action.OPEN, Source.PTP, 1, 2)
        val id = log.begin(2, 1234, 107)
        t = 411
        val a = click()
        val b = click()
        assertNotEquals(a.filename, b.filename)
        assertNotEquals(a.id, b.id)
        assertEquals(4, a.id.length)
        assertTrue(a.filename.endsWith("-${a.id}.txt"))
        log.end(id, 420, -1, 2)
        t = 500
        val c = click()
        assertTrue("available_ms=411" in a.render())
        assertTrue("in_flight_ms=411" in a.render())
        assertFalse("usb_tx" in b.render())
        assertFalse("in_flight_ms" in c.render())
        assertTrue("op=1234 code=-1 attempts=2 wait_ms=107 held_ms=420" in c.render())
    }

    @Test fun noImageDeviceNameSerialPathStageInjectionOrGeneralLog() {
        val secret = "/dev/bus/usb/secret-camera DSC_1234.NEF\nserial=secret"
        log.metric("usb_timing", arrayOf("ms" to 127, "serial" to secret, "stage" to secret,
            "bytes" to byteArrayOf(1,2,3), "device" to secret, "filename" to secret))
        log.metric("usb_session", arrayOf("ok" to true, "reason" to secret))
        log.metric(secret, arrayOf("session" to 12))
        log.metric("setting", arrayOf("stage" to "connected"))
        val text = click().render()
        assertTrue("usb_timing ms=127" in text)
        assertTrue("usb_session ok=true" in text)
        for (forbidden in listOf("secret", ".NEF", "/dev/", "serial", "filename", "setting", "bytes=", "stage="))
            assertFalse(forbidden, forbidden in text)
    }

    @Test fun defaultOffDetailsStopImmediatelyAndExpireEvenIfNoTimerExecuted() {
        fun success(op: Int) = log.end(log.begin(1, op, 1), 1, 0x2001, 1)
        assertFalse(log.detailActive())
        success(11)
        log.setDetail(true)
        success(22)
        log.setDetail(false)
        success(33)
        val text = click().render()
        assertFalse("op=11" in text)
        assertTrue("op=22" in text)
        assertFalse("op=33" in text)
        log.setDetail(true)
        t = 180_000L
        success(44)
        assertFalse(log.detailActive())
        assertFalse("usb_tx" in click().render())
    }

    @Test fun fastFocusAndFailedLocationDoNotRequireVerboseLogging() {
        log.end(log.begin(2, 0x90c1, 0), 3, 0x2001, 1, essential = true)
        log.end(log.begin(2, 0x9523, 0), 5, -1, 1, true, UsbDiagnostics.Stage.DATA_OUT)
        val report = click().render()
        assertTrue("op=${0x90c1} code=8193" in report)
        assertTrue("last_stage=DATA_OUT" in report)
        assertFalse("detailed=true" in report)
    }

    @Test fun saturatedPtpRingCannotEvictControlEventsAndReportsGap() {
        log.observe(Action.DETACH, Source.BROADCAST, 3, 5)
        repeat(2_200) { log.end(log.begin(5, it, 21), 10, 0x2001, 1) }
        val text = click().render()
        assertTrue("truncated=true" in text)
        assertTrue("action=DETACH" in text)
        assertEquals(2048, text.lines().count { "usb_tx " in it })
        t = 30_001
        assertTrue("truncated=false" in click().render())
    }
}
