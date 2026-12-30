package com.nikonlink.app.camera.monitor

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 待机黑屏上「已等待多久」的文案（规格样例：「等待相机 · 已等待 3 分 12 秒」）。
 * 秒级刷新用的是纯函数，所以这里钉死格式与边界。
 */
class StandbyWaitClockTest {

    @Test
    fun `spec sample - three minutes twelve seconds`() {
        assertEquals("3 分 12 秒", StandbyWaitClock.formatElapsed(192))
    }

    @Test
    fun `under one minute keeps seconds only`() {
        assertEquals("0 秒", StandbyWaitClock.formatElapsed(0))
        assertEquals("7 秒", StandbyWaitClock.formatElapsed(7))
        assertEquals("59 秒", StandbyWaitClock.formatElapsed(59))
    }

    @Test
    fun `exactly one minute keeps a zero second part`() {
        assertEquals("1 分 0 秒", StandbyWaitClock.formatElapsed(60))
    }

    @Test
    fun `over an hour adds the hour part instead of 95 minutes`() {
        assertEquals("1 时 0 分 0 秒", StandbyWaitClock.formatElapsed(3600))
        assertEquals("1 时 5 分 3 秒", StandbyWaitClock.formatElapsed(3903))
    }

    @Test
    fun `negative input clamps to zero`() {
        assertEquals("0 秒", StandbyWaitClock.formatElapsed(-5))
    }
}
