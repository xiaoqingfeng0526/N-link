package com.nikonlink.app.ui.liveview

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import androidx.compose.ui.unit.IntSize
import com.nikonlink.app.camera.liveview.GridGeometry
import com.nikonlink.app.camera.liveview.GuideGrid
import com.nikonlink.app.camera.liveview.GuideOpacity

/** This view owns a separate display list. Only geometry and style changes invalidate it. */
internal class GuideGridView(context: Context) : View(context) {
    private var frame = IntSize.Zero
    private var grid = GuideGrid.OFF
    private var geometry: GridGeometry? = null
    private val lines = Paint().apply {
        color = Color.WHITE
        isAntiAlias = false
        strokeWidth = 1f
    }

    fun update(size: IntSize, style: GuideGrid, opacity: GuideOpacity, widthPx: Int = 2) {
        if (frame == size && grid == style && lines.alpha == opacity.alpha && lines.strokeWidth == widthPx.toFloat()) return
        frame = size
        grid = style
        lines.alpha = opacity.alpha
        lines.strokeWidth = widthPx.coerceIn(1, 8).toFloat()
        updateGeometry()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = updateGeometry()

    private fun updateGeometry() {
        geometry = GridGeometry.fit(width, height, frame.width, frame.height, grid)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val area = geometry ?: return
        val left = area.left.toFloat()
        val top = area.top.toFloat()
        val right = left + area.width
        val bottom = top + area.height
        canvas.save()
        canvas.clipRect(left, top, right, bottom)
        for (x in area.vertical) canvas.drawLine(x, top, x, bottom, lines)
        for (y in area.horizontal) canvas.drawLine(left, y, right, y, lines)
        if (grid == GuideGrid.CROSS) {
            val x = area.vertical.single().toInt()
            val y = area.horizontal.single().toInt()
            val alpha = lines.alpha
            lines.alpha = 255
            canvas.drawRect(x - 1f, y - 1f, x + 2f, y + 2f, lines)
            lines.alpha = alpha
        }
        canvas.restore()
    }
}
