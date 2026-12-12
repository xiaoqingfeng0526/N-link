package com.nikonlink.app.camera.liveview

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class LvDiagnosticsTest {
    @Test fun ringHoldsLast200AndFreezeDoesNotFollowNewFrames() {
        val log = LvDiagnostics()
        repeat(250) {
            log.record("frame", "RUNNING", "CONNECTED", 30, 18, 50000, now = it * 40L)
        }
        val report = log.snapshot("Phone", "已连接", "OK")
        log.record("lv_fail", "ERROR", "DISCONNECTED", 0, 0, code = 0x2019, now = 10000)
        assertEquals(200, report.events.size)
        assertEquals(2000L, report.events.first().timestamp)
        assertEquals(1250000L, report.events.last().usbBytesPerSecond)
        assertEquals("frame", report.events.last().kind)
        val next = log.snapshot("Phone", "", "")
        assertNull(next.events.last().usbBytesPerSecond)
        assertTrue(next.text().contains("0x2019"))
    }

    @Test fun reportBeforeFirstFrameAndRetention() {
        val directory = Files.createTempDirectory("lv-diag").toFile()
        try {
            val log = LvDiagnostics()
            log.camera = "Z 6II"
            log.firmware = "1.70"
            log.record("lv_stop/link_dead", "ERROR", "CONNECTED", 0, 0)
            val snapshot = log.snapshot("Phone", "不可用", "")
            repeat(5) {
                val text = snapshot.write(directory, null, null).readText()
                assertTrue(text.contains("Z 6II · 固件 1.70"))
                assertTrue(text.contains("lv_stop/link_dead"))
                assertTrue(text.contains("无可用截图"))
            }
            assertEquals(3, directory.listFiles()!!.size)
        } finally {
            directory.listFiles()?.forEach { it.delete() }
            directory.delete()
        }
    }
}
