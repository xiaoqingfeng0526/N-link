package com.nikonlink.app.camera.liveview

import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.metrics.BaselineMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 取景帧率档位（15 / 30）的取帧节奏单测。
 *
 * 这里是「回退保障」的第一道闸：15 帧档必须与**改动前**逐位一致 ——
 * 改动前的 USB / STA 只有 66ms 一档（`BaselineMetrics.LV_TARGET_INTERVAL_MS`），
 * 且 USB 侧的重复帧去重从来不会被执行。30 帧档才是新行为（USB 连续拉取 + 去重）。
 *
 * 纯 JVM 用例：决策全部落在 [LiveViewFramePacing] 这个纯函数对象上，
 * 不构造 LiveViewManager、不碰 Android。
 */
class LiveViewFramePacingTest {

    private val ap = LiveViewFramePacing.Channel.AP
    private val usb = LiveViewFramePacing.Channel.USB
    private val other = LiveViewFramePacing.Channel.OTHER

    private fun interval(
        fps: Int,
        channel: LiveViewFramePacing.Channel,
        frameArrived: Boolean,
    ): Long =
        LiveViewFramePacing.frameIntervalMs(
            fps = fps,
            channel = channel,
            apContinuousPull = false,
            frameArrived = frameArrived,
        )

    // ── 15 帧档：回退档，必须与改动前逐位一致 ─────────────────────────────

    @Test
    fun `15 fps tier throttles USB to the legacy 66ms interval`() {
        // 有帧、无帧都给 66ms —— 这就是改动前 USB 的唯一节奏（空帧退避在 15 档不存在）
        assertEquals(66L, interval(AppSettings.LIVE_VIEW_FPS_15, usb, frameArrived = true))
        assertEquals(66L, interval(AppSettings.LIVE_VIEW_FPS_15, usb, frameArrived = false))
    }

    @Test
    fun `15 fps tier keeps STA at 66ms`() {
        assertEquals(66L, interval(AppSettings.LIVE_VIEW_FPS_15, other, frameArrived = true))
        assertEquals(66L, interval(AppSettings.LIVE_VIEW_FPS_15, other, frameArrived = false))
    }

    @Test
    fun `15 fps tier interval equals the pre-change constant`() {
        // 两个常量必须同源：口径文档与 FR-01 判定阈值都锚在 66ms
        assertEquals(66L, BaselineMetrics.LV_TARGET_INTERVAL_MS)
        assertEquals(BaselineMetrics.LV_TARGET_INTERVAL_MS, LiveViewFramePacing.POWER_SAVE_INTERVAL_MS)
        assertEquals(66L, LiveViewFramePacing.POWER_SAVE_INTERVAL_MS)
    }

    @Test
    fun `15 fps tier does not dedupe USB frames`() {
        // 改动前 USB 从不调用 isSameFrame（指纹状态不被改动），15 档必须保持一致
        assertFalse(LiveViewFramePacing.dedupeFrames(AppSettings.LIVE_VIEW_FPS_15, usb))
    }

    // ── 30 帧档：USB 走连续拉取 ─────────────────────────────────────────

    @Test
    fun `30 fps tier pulls USB continuously with 8ms gap when a frame arrived`() {
        assertEquals(8L, interval(AppSettings.LIVE_VIEW_FPS_30, usb, frameArrived = true))
    }

    @Test
    fun `30 fps tier falls back to the existing empty-frame backoff on USB`() {
        // 无帧时沿用既有退避（100ms），不许按 8ms 猛敲 0x9203 把出帧那一轮往后挤
        assertEquals(100L, interval(AppSettings.LIVE_VIEW_FPS_30, usb, frameArrived = false))
        assertEquals(
            LiveViewFramePacing.EMPTY_FRAME_INTERVAL_MS,
            interval(AppSettings.LIVE_VIEW_FPS_30, usb, frameArrived = false),
        )
    }

    @Test
    fun `30 fps tier dedupes USB frames`() {
        assertTrue(LiveViewFramePacing.dedupeFrames(AppSettings.LIVE_VIEW_FPS_30, usb))
    }

    @Test
    fun `30 fps tier leaves STA on the 66ms throttle`() {
        // Wi-Fi 侧带宽/省电口径没验过，本档位只放开 USB
        assertEquals(66L, interval(AppSettings.LIVE_VIEW_FPS_30, other, frameArrived = true))
        assertEquals(66L, interval(AppSettings.LIVE_VIEW_FPS_30, other, frameArrived = false))
        assertFalse(LiveViewFramePacing.dedupeFrames(AppSettings.LIVE_VIEW_FPS_30, other))
    }

    // ── AP 通道：与档位无关，保持改动前行为 ─────────────────────────────

    @Test
    fun `AP channel ignores the tier and follows its own gate`() {
        for (fps in intArrayOf(AppSettings.LIVE_VIEW_FPS_15, AppSettings.LIVE_VIEW_FPS_30)) {
            assertEquals(
                8L,
                LiveViewFramePacing.frameIntervalMs(fps, ap, apContinuousPull = true, frameArrived = true),
            )
            assertEquals(
                100L,
                LiveViewFramePacing.frameIntervalMs(fps, ap, apContinuousPull = true, frameArrived = false),
            )
            assertEquals(
                66L,
                LiveViewFramePacing.frameIntervalMs(fps, ap, apContinuousPull = false, frameArrived = true),
            )
            // AP 一直在去重（改动前就是 isApChannel() && isSameFrame(...)）
            assertTrue(LiveViewFramePacing.dedupeFrames(fps, ap))
        }
    }

    // ── 非法值与默认值 ──────────────────────────────────────────────────

    @Test
    fun `invalid tier values fall back to the default 30 fps`() {
        assertEquals(AppSettings.LIVE_VIEW_FPS_30, AppSettings.LIVE_VIEW_FPS_DEFAULT)
        for (bad in intArrayOf(0, -1, -30, 20, 60, 1000)) {
            assertEquals(AppSettings.LIVE_VIEW_FPS_30, LiveViewFramePacing.normalizeFps(bad))
            // 生效行为也必须是 30 档：USB 有帧 8ms、开去重
            assertEquals(8L, interval(bad, usb, frameArrived = true))
            assertEquals(100L, interval(bad, usb, frameArrived = false))
            assertTrue(LiveViewFramePacing.dedupeFrames(bad, usb))
            assertEquals(33L, LiveViewFramePacing.targetIntervalMs(bad))
        }
    }

    @Test
    fun `default tier is 30 fps and maps to the smooth target interval`() {
        assertEquals(33L, LiveViewFramePacing.targetIntervalMs(AppSettings.LIVE_VIEW_FPS_30))
        assertEquals(66L, LiveViewFramePacing.targetIntervalMs(AppSettings.LIVE_VIEW_FPS_15))
        assertEquals(30, AppSettings.LIVE_VIEW_FPS_30)
        assertEquals(15, AppSettings.LIVE_VIEW_FPS_15)
    }

    // ── 切换即时生效 ────────────────────────────────────────────────────

    @Test
    fun `switching tier takes effect on the very next interval query`() {
        // 模拟用户切档：同一个纯函数连续问两次，第二次就必须是新档位的值 ——
        // 说明帧循环里没有缓存间隔（每轮现读设置）
        assertEquals(66L, interval(AppSettings.LIVE_VIEW_FPS_15, usb, frameArrived = true))
        assertEquals(8L, interval(AppSettings.LIVE_VIEW_FPS_30, usb, frameArrived = true))
        assertEquals(66L, interval(AppSettings.LIVE_VIEW_FPS_15, usb, frameArrived = true))
        assertEquals(66L, LiveViewFramePacing.targetIntervalMs(AppSettings.LIVE_VIEW_FPS_15))
        assertEquals(33L, LiveViewFramePacing.targetIntervalMs(AppSettings.LIVE_VIEW_FPS_30))
    }

    @Test
    fun `tier labels match the persisted values`() {
        assertEquals("15 帧（省电）", AppSettings.liveViewFpsLabelOf(15))
        assertEquals("30 帧（流畅）", AppSettings.liveViewFpsLabelOf(30))
        // 脏值按默认档显示，与实际生效的节奏一致
        assertEquals("30 帧（流畅）", AppSettings.liveViewFpsLabelOf(20))
        assertEquals("30 帧（流畅）", AppSettings.liveViewFpsLabelOf(0))
    }
}
