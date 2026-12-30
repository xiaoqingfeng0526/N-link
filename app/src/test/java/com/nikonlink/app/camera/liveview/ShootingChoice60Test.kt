package com.nikonlink.app.camera.liveview

import com.nikonlink.app.ui.liveview.MonitorBadge60
import com.nikonlink.app.ui.liveview.deliveryLabel60
import org.junit.Assert.*
import org.junit.Test

class ShootingChoice60Test {
    private val owner = Any()
    private val route = Any()
    private fun request(intake: Boolean = false, epoch: Long = 9L, usb: Int = 41,
                        channel: MovieConfirm47? = null, window: Any = owner, input: Any = route) =
        ShootingChoice60(intake, epoch, usb, channel, window, input)

    @Test fun acceptsOnlyTheOppositeAndOnlyFromTheSamePresentation() {
        for (intake in listOf(false, true)) {
            val original = request(intake)
            assertTrue(original.accepts(request(intake), !intake))
            assertFalse(original.accepts(request(intake), intake))
            assertFalse(original.accepts(request(!intake), !intake))
            assertFalse(original.accepts(null, !intake))
            assertFalse(original.accepts(request(intake, epoch = 11L), !intake))
            assertFalse(original.accepts(request(intake, usb = 43), !intake))
            assertFalse(original.accepts(request(intake, window = Any()), !intake))
            assertFalse(original.accepts(request(intake, input = Any()), !intake))
        }
    }

    @Test fun declinesOldChoicesAfterReconnection() {
        fun ap(value: Any) = request(channel = MovieConfirm47.capture(null, true, value, null))
        fun wifi(id: Long) = request(channel = MovieConfirm47.capture(null, false, null, id))
        val device = listOf("Z8")
        assertTrue(ap(device).accepts(ap(device), true))
        assertFalse(ap(device).accepts(ap(listOf("Z8")), true))
        assertFalse(ap(device).accepts(request(), true))
        assertFalse(request().accepts(wifi(9), true))
        assertFalse(wifi(9).accepts(wifi(10), true))
        assertFalse(wifi(9).accepts(ap(device), true))
    }

    private fun error(label: String, recovery: String? = null) =
        MonitorBadge60.from(label, recovery, running = false, starting = false, error = true)

    @Test fun disconnectedOrUnsettledIsNotAStreamError() {
        assertEquals(MonitorBadge60.DETACHED, error("连接设备"))
        for (label in listOf("检查连接", "连接中", "连接状态", "连接设备")) {
            val state = error(label)
            assertFalse(state.danger)
            assertTrue(state.openConnection)
            assertFalse(state.showRate("29/30 帧"))
        }
        assertTrue(error("已连接").danger)
        assertFalse(error("已连接").openConnection)
    }

    @Test fun usbRecoveryKeepsItsOwnActionAndState() {
        val cases = mapOf(
            "重试取景会话" to MonitorBadge60.RETRY, "正在重建取景会话" to MonitorBadge60.RECOVERING,
            "正在连接相机" to MonitorBadge60.RECOVERING, "重新检测 USB" to MonitorBadge60.USB,
            "授权并恢复监看" to MonitorBadge60.PERMISSION, "等待系统授权" to MonitorBadge60.PERMISSION
        )
        cases.forEach { (label, expected) ->
            val state = error("连接设备", label)
            assertEquals(expected, state)
            assertEquals(label == "重试取景会话", state.danger)
            assertFalse(state.openConnection)
        }
    }

    @Test fun initialZeroIsNotACameraRateAndCheckingDoesNotHideARealStream() {
        assertEquals(MonitorBadge60.IDLE, MonitorBadge60.from("已连接", null, false, false, false))
        assertEquals(MonitorBadge60.START, MonitorBadge60.from("检查连接", null, false, true, false))
        val live = MonitorBadge60.from("连接中", null, true, false, false)
        assertEquals(MonitorBadge60.LIVE, live)
        assertFalse(live.showRate("0/30 帧"))
        assertFalse(live.showRate(""))
        assertTrue(live.showRate("26/30 帧"))
    }

    @Test fun deliveryStatusNeverGuessesOnOrOff() {
        assertEquals("自动出片", deliveryLabel60(null))
        assertEquals("自动出片 · 开", deliveryLabel60(true))
        assertEquals("自动出片 · 关", deliveryLabel60(false))
    }
}
