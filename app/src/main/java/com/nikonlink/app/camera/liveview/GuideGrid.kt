package com.nikonlink.app.camera.liveview

import kotlin.math.floor
import kotlin.math.min

enum class GuideGrid(val label: String) {
    OFF("关闭网格"),
    THIRDS("三分线 3×3"),
    QUARTERS("四分线 4×4"),
    DENSE("密格 6×4"),
    GOLDEN("黄金分割"),
    CROSS("中心十字"),
}

enum class GuideOpacity(val label: String, val alpha: Int) {
    DARK("暗部画面", 110),
    NORMAL("默认", 120),
    BRIGHT("明亮画面", 150),
    STRONG("高亮", 220),
}

/** Match the integer destination rectangle used by the live image Canvas. */
internal data class GridGeometry(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
    val vertical: List<Float>,
    val horizontal: List<Float>,
) {
    companion object {
        fun fit(viewW: Int, viewH: Int, frameW: Int, frameH: Int, grid: GuideGrid): GridGeometry? {
            if (grid == GuideGrid.OFF || minOf(viewW, viewH, frameW, frameH) <= 0) return null
            val scale = min(viewW.toFloat() / frameW, viewH.toFloat() / frameH)
            val w = frameW * scale
            val h = frameH * scale
            val left = ((viewW - w) / 2f).toInt()
            val top = ((viewH - h) / 2f).toInt()
            fun positions(origin: Int, size: Int, divisions: Int): List<Float> {
                val fractions = if (grid == GuideGrid.GOLDEN) listOf(0.382f, 0.618f)
                    else (1 until divisions).map { it.toFloat() / divisions }
                return fractions.map { origin + floor(size * it) + 0.5f }
            }
            val (columns, rows) = when (grid) {
                GuideGrid.THIRDS, GuideGrid.GOLDEN -> 3 to 3
                GuideGrid.QUARTERS -> 4 to 4
                GuideGrid.DENSE -> 6 to 4
                GuideGrid.CROSS -> 2 to 2
                GuideGrid.OFF -> return null
            }
            return GridGeometry(
                left, top, w.toInt(), h.toInt(),
                positions(left, w.toInt(), columns), positions(top, h.toInt(), rows),
            )
        }
    }
}
