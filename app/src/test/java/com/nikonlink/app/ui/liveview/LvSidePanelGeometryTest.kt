package com.nikonlink.app.ui.liveview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 横屏侧边栏宽度算法（规格 §3 / §9.2）。
 *
 * 钉住的三件事：
 * 1. 宽度按运行期黑边算，不是写死的像素值（同一个函数喂不同画幅必须给出不同宽度）。
 * 2. 停靠（不遮挡画面）时面板宽度**不超过**黑边宽度。
 * 3. 黑边低于下限时改走覆盖式，而不是把面板硬塞进黑边。
 */
class LvSidePanelGeometryTest {

    // 小米 15 Ultra 横屏：2400×1080，density 450 → 1dp = 2.8125px。
    private val screenW = 2400f
    private val screenH = 1080f
    private val minPanelPx = 120f * 2.8125f // 120dp 下限
    private val overlayPanelPx = 280f * 2.8125f

    private fun metrics(aspect: Float) = lvLandscapePanelMetrics(
        screenWidthPx = screenW,
        screenHeightPx = screenH,
        frameAspect = aspect,
        minPanelWidthPx = minPanelPx,
        overlayWidthPx = overlayPanelPx,
    )

    @Test
    fun `3 to 2 frame docks the panel inside the measured black bar`() {
        // 实测帧 1626×1080（宽高比 1.506），左右各 387px 黑边（规格 §9.2）。
        val m = metrics(1626f / 1080f)
        assertEquals(387f, m.blackBarPx, 2f)
        assertFalse(m.overlay)
        assertEquals(m.blackBarPx, m.panelPx, 0.01f)
        assertTrue(m.panelPx <= m.blackBarPx)
    }

    @Test
    fun `width follows the frame aspect instead of a hard coded value`() {
        val twoThree = metrics(3f / 2f)
        val fourThree = metrics(4f / 3f)
        val sixteenNine = metrics(16f / 9f)
        assertEquals(390f, twoThree.blackBarPx, 1f)
        assertEquals(480f, fourThree.blackBarPx, 1f)
        assertEquals(240f, sixteenNine.blackBarPx, 1f)
        assertTrue(twoThree.panelPx != fourThree.panelPx)
        assertTrue(fourThree.panelPx != sixteenNine.panelPx)
    }

    @Test
    fun `narrow black bar falls back to an overlay panel wider than the bar`() {
        // 16:9 只有 240px 黑边 = 85dp，低于 120dp 下限 → 覆盖式。
        val m = metrics(16f / 9f)
        assertTrue(m.overlay)
        assertEquals(overlayPanelPx, m.panelPx, 0.01f)
        assertTrue(m.panelPx > m.blackBarPx)
    }

    @Test
    fun `full bleed frame leaves no black bar and uses the overlay panel`() {
        val m = metrics(screenW / screenH) // 画面比例等于屏幕比例
        assertEquals(0f, m.blackBarPx, 0.01f)
        assertTrue(m.overlay)
    }

    @Test
    fun `invalid aspect falls back to the 3 to 2 placeholder`() {
        val zero = metrics(0f)
        val nan = metrics(Float.NaN)
        assertEquals(390f, zero.blackBarPx, 1f)
        assertEquals(390f, nan.blackBarPx, 1f)
    }

    @Test
    fun `degenerate constraints do not produce a panel`() {
        val zero = lvLandscapePanelMetrics(
            screenWidthPx = 0f,
            screenHeightPx = 0f,
            frameAspect = 1.5f,
            minPanelWidthPx = minPanelPx,
            overlayWidthPx = overlayPanelPx,
        )
        assertEquals(0f, zero.panelPx, 0.01f)
        assertFalse(zero.overlay)

        // 无界约束（Infinity）同样不产出面板，否则 Infinity 宽度会在测量阶段崩。
        val unbounded = lvLandscapePanelMetrics(
            screenWidthPx = Float.POSITIVE_INFINITY,
            screenHeightPx = Float.POSITIVE_INFINITY,
            frameAspect = 1.5f,
            minPanelWidthPx = minPanelPx,
            overlayWidthPx = overlayPanelPx,
        )
        assertEquals(0f, unbounded.panelPx, 0.01f)
        assertFalse(unbounded.overlay)
    }
}
