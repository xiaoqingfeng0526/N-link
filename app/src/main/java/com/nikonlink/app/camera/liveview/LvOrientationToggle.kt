package com.nikonlink.app.camera.liveview

import android.content.pm.ActivityInfo
import android.content.res.Configuration

/**
 * 全屏监看页「旋屏」按钮的方向决策（纯函数，可单测）。
 *
 * 修的是两个问题（规格 §8 / §9.5）：
 * 1. **单向**：`SCREEN_ORIENTATION_LANDSCAPE` 是固定 90°，只认左横。所以要写
 *    `SENSOR_LANDSCAPE` / `SENSOR_PORTRAIT`，横持哪个方向都跟。
 * 2. **抖动**：反推依据不能用 `resources.configuration.orientation` —— 它反映的是**显示**方向，
 *    切换过程中会滞后一档，连点时会读到过期值，于是来回翻转（真机曾观察到 8 次连续交替，
 *    而当时只注入了 2 次点击）。这里改成以**上一次自己写下的 `requestedOrientation`** 为准：
 *    每次点击都把我们自己的状态推进一步，与显示方向无关，因此 10 次点击必然 10 次切换。
 */
internal object LvOrientationToggle {

    /**
     * @param currentRequestedOrientation 当前 Activity 的 `requestedOrientation`
     * @param configurationOrientation   当前配置方向，只在「还没定向」的第一次点击用作判断依据
     * @return 下一次要写下的 `requestedOrientation`
     */
    fun next(currentRequestedOrientation: Int, configurationOrientation: Int): Int =
        when (currentRequestedOrientation) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
            -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT

            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
            -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE

            // manifest 里是 sensor（四向跟随），用户第一次点按钮时按当前显示方向取反。
            else ->
                if (configurationOrientation == Configuration.ORIENTATION_LANDSCAPE) {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                }
        }

    /** 该方向常量是否意味着「横屏档」。仅用于判定，不参与取值。 */
    fun isLandscapeOrientation(orientation: Int): Boolean = when (orientation) {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
        -> true

        else -> false
    }
}
