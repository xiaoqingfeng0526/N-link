package com.nikonlink.app.camera.liveview

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 监看错误提示的收起判定。钉死三件事：
 * 1. 恢复取景后立刻消失（不等窗口到期）；
 * 2. 没恢复时窗口内可见、窗口后收起；
 * 3. 窗口是 8–10s 档（规格给的量级），不是一两秒也不是永远。
 */
class LvErrorMessagePolicyTest {

    @Test
    fun `recovered hides immediately even inside the window`() {
        assertTrue(
            LvErrorMessagePolicy.shouldAutoHide(shownAtMs = 1_000L, nowMs = 1_100L, recovered = true)
        )
    }

    @Test
    fun `still visible inside the window when not recovered`() {
        assertFalse(
            LvErrorMessagePolicy.shouldAutoHide(shownAtMs = 1_000L, nowMs = 4_000L, recovered = false)
        )
    }

    @Test
    fun `hidden once the window elapses`() {
        assertTrue(
            LvErrorMessagePolicy.shouldAutoHide(
                shownAtMs = 1_000L,
                nowMs = 1_000L + LvErrorMessagePolicy.VISIBLE_WINDOW_MS,
                recovered = false,
            )
        )
    }

    @Test
    fun `window is in the requested eight to ten second range`() {
        assertTrue(LvErrorMessagePolicy.VISIBLE_WINDOW_MS in 8_000L..10_000L)
    }
}
