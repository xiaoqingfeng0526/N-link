package com.nikonlink.app.ui.component

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.max

/**
 * Pure Compose luminance histogram (replaces HistogramView in Compose screens, spec §4.12).
 * Draws 12dp rounded background + 3 vertical grid lines + 64 luminance bins in a single Canvas.
 */
object HistogramSampler {
    const val BIN_COUNT = 64

    fun computeBins(bitmap: Bitmap): FloatArray {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return FloatArray(BIN_COUNT)
        val bins = IntArray(BIN_COUNT)
        val stepX = max(1, w / 64)
        val stepY = max(1, h / 48)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val px = bitmap.getPixel(x, y)
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                val lum = (77 * r + 150 * g + 29 * b) shr 8
                val idx = (lum * BIN_COUNT) shr 8
                bins[idx.coerceIn(0, BIN_COUNT - 1)]++
                x += stepX
            }
            y += stepY
        }
        val peak = bins.maxOrNull()?.coerceAtLeast(1) ?: 1
        return FloatArray(BIN_COUNT) { i -> bins[i].toFloat() / peak.toFloat() }
    }
}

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
        val count = bins.size.coerceAtLeast(1)
        val gap = 1f
        val slot = w / count
        val barWidth = max(1f, slot - gap)
        val barColor = Color(0xCCFFFFFF)
        for (i in 0 until count) {
            val ratio = bins[i]
            if (ratio <= 0f) continue
            val barH = max(1f, ratio * h)
            val left = i * slot + gap / 2f
            val top = h - barH
            val isClip = (i == 0 || i == count - 1) && ratio >= 0.98f
            drawRect(
                color = if (isClip) Color.White else barColor,
                topLeft = Offset(left, top),
                size = Size(barWidth, barH),
            )
        }
    }
}
