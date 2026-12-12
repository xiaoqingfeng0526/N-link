package com.nikonlink.app.camera.liveview

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 旋屏按钮的方向决策（规格 §8 双向 + §9.5 不抖动）。
 *
 * 这里钉死两条验收：
 * 1. 从任何「已定向」状态起连点，10 次点击 = 10 次方向切换，且严格交替（不出现连两次同向）。
 * 2. 切到的常量必须是**传感器双向**常量，不是固定 90° 的 `SCREEN_ORIENTATION_LANDSCAPE`。
 */
class LvOrientationToggleTest {

    @Test
    fun `ten taps from landscape alternate ten times without repeating`() {
        var current = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        var switches = 0
        var lastLandscape = LvOrientationToggle.isLandscapeOrientation(current)
        repeat(10) {
            // 点击瞬间的 configuration 故意给「过期/不变」的值：决策不得依赖它，否则就是抖动来源。
            val next = LvOrientationToggle.next(
                currentRequestedOrientation = current,
                configurationOrientation = Configuration.ORIENTATION_LANDSCAPE,
            )
            val nowLandscape = LvOrientationToggle.isLandscapeOrientation(next)
            assertNotEquals("第 ${it + 1} 次点击没有换方向", lastLandscape, nowLandscape)
            switches++
            lastLandscape = nowLandscape
            current = next
        }
        assertEquals(10, switches)
        // 偶数次点击回到起点档位。
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, current)
    }

    @Test
    fun `ten taps from portrait also alternate ten times`() {
        var current = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        var switches = 0
        var lastLandscape = LvOrientationToggle.isLandscapeOrientation(current)
        // configuration 固定报竖屏，模拟切换过程中的滞后。
        repeat(10) {
            val next = LvOrientationToggle.next(
                currentRequestedOrientation = current,
                configurationOrientation = Configuration.ORIENTATION_PORTRAIT,
            )
            val nowLandscape = LvOrientationToggle.isLandscapeOrientation(next)
            assertNotEquals(lastLandscape, nowLandscape)
            switches++
            lastLandscape = nowLandscape
            current = next
        }
        assertEquals(10, switches)
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, current)
    }

    @Test
    fun `landscape targets are the bidirectional sensor constants`() {
        val toLandscape = LvOrientationToggle.next(
            currentRequestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            configurationOrientation = Configuration.ORIENTATION_PORTRAIT,
        )
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, toLandscape)
        assertNotEquals(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, toLandscape)
        assertNotEquals(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE, toLandscape)

        val toPortrait = LvOrientationToggle.next(
            currentRequestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            configurationOrientation = Configuration.ORIENTATION_LANDSCAPE,
        )
        assertEquals(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT, toPortrait)
        assertNotEquals(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, toPortrait)
    }

    @Test
    fun `undirected state uses the current display orientation only once`() {
        // manifest 是 android:screenOrientation="sensor"：getRequestedOrientation() 返回 SENSOR。
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            LvOrientationToggle.next(
                currentRequestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR,
                configurationOrientation = Configuration.ORIENTATION_LANDSCAPE,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            LvOrientationToggle.next(
                currentRequestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
                configurationOrientation = Configuration.ORIENTATION_PORTRAIT,
            ),
        )
    }

    @Test
    fun `legacy pinned constants still toggle back to the bidirectional pair`() {
        // 老版本按钮可能已经把方向钉成固定常量，升级后第一次点击要能纠正。
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            LvOrientationToggle.next(
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
                Configuration.ORIENTATION_LANDSCAPE,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            LvOrientationToggle.next(
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
                Configuration.ORIENTATION_PORTRAIT,
            ),
        )
    }

    @Test
    fun `landscape detection covers both directions and not sensor`() {
        assertTrue(
            LvOrientationToggle.isLandscapeOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE),
        )
        assertTrue(
            LvOrientationToggle.isLandscapeOrientation(ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE),
        )
        assertFalse(
            LvOrientationToggle.isLandscapeOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT),
        )
        assertFalse(
            LvOrientationToggle.isLandscapeOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR),
        )
    }
}
