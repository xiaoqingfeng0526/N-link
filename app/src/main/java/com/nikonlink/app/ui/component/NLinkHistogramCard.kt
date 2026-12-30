package com.nikonlink.app.ui.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.nikonlink.app.camera.liveview.PseudoColorLut

/** Three contiguous R/G/B arrays share the same scale; the tail of FrameSampler's
 * reusable pixel buffer is invalid when the aspect ratio changes. */
internal object HistogramSampler {
    const val BIN_COUNT = 64
    const val RGB_SIZE = BIN_COUNT * 3
    const val INTERVAL_MS = 250L

    fun sample(pixels: IntArray, count: Int, rgb: Boolean): FloatArray {
        if (rgb) return rgb(pixels, count)
        require(count in 0..pixels.size)
        val bins = IntArray(BIN_COUNT)
        var peak = 1
        for (i in 0 until count) {
            val y = PseudoColorLut.lumaOf(pixels[i]) ushr 2
            peak = maxOf(peak, ++bins[y])
        }
        return FloatArray(BIN_COUNT) { bins[it].toFloat() / peak }
    }

    fun rgb(pixels: IntArray, count: Int): FloatArray {
        require(count in 0..pixels.size)
        val bins = IntArray(RGB_SIZE)
        var peak = 1
        for (i in 0 until count) {
            val argb = pixels[i]
            val r = (argb ushr 18) and 63
            val g = BIN_COUNT + ((argb ushr 10) and 63)
            val b = BIN_COUNT * 2 + ((argb ushr 2) and 63)
            peak = maxOf(peak, ++bins[r], ++bins[g])
            peak = maxOf(peak, ++bins[b])
        }
        return FloatArray(RGB_SIZE) { bins[it].toFloat() / peak }
    }
}

private val channels = listOf(Color(0xFFFF575E), Color(0xFF4AE782), Color(0xFF51A8FF))
private val lumaChannel = listOf(Color.White)

@Composable
fun NLinkHistogramCanvas(
    binsProvider: () -> FloatArray,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val radiusPx = 12.dp.toPx()
        drawRoundRect(
            color = Color(0xCC141416),
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = CornerRadius(radiusPx, radiusPx),
        )

        val gridColor = Color(0x33FFFFFF)
        for (i in 1..3) {
            val x = w * i / 4f
            drawLine(
                color = gridColor,
                start = Offset(x, 0f),
                end = Offset(x, h),
                strokeWidth = 1f,
            )
        }

        val bins = binsProvider()
        val count = HistogramSampler.BIN_COUNT
        val palette = when (bins.size) {
            count -> lumaChannel
            HistogramSampler.RGB_SIZE -> channels
            else -> return@Canvas
        }
        val step = w / count
        palette.forEachIndexed { c, color ->
            var previous: Offset? = null
            for (i in 0 until count) {
                val value = bins[c * count + i]
                val point = Offset((i + .5f) * step, h - value * (h - 2.dp.toPx()) - 1.dp.toPx())
                if (value > 0f) drawLine(color.copy(alpha = .28f), point, Offset(point.x, h), step)
                previous?.let { drawLine(color, it, point, 1.dp.toPx()) }
                previous = point
            }
        }
    }
}
