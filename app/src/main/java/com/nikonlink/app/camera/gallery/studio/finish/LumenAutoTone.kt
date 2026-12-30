package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import kotlin.math.*

/**
 * Lumen RAW process-2 tone.auto_tone (ebe7a8ac86a0f56f27232139e4aa4df09a9feefe, MIT).
 * Six tone sliders only, not the automatic WB or Actions feature. The JPEG adapter
 * measures decoded sRGB in linear light, without changing the legacy pixel renderer.
 */
internal object LumenAutoTone {
    data class Values(val exposure: Float = 0f, val shadows: Float = 0f, val highlights: Float = 0f,
                      val blacks: Float = 0f, val whites: Float = 0f, val contrast: Float = 0f) {
        fun applyTo(adjust: Adjust) = adjust.copy(brightness = 0f, contrast = 0f, basic = adjust.basic.copy(
            exposure = exposure, shadows = shadows, highlights = highlights,
            blacks = blacks, whites = whites, contrast = contrast,
        ))
    }

    private val linear = FloatArray(256) {
        val v = it / 255.0
        (if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)).toFloat()
    }

    /** Uniform full-source samples in linear light after white balance. Sorts in place. */
    internal fun estimate(luminance: FloatArray, develop: FloatArray? = null): Values {
        require(luminance.isNotEmpty())
        require(develop == null || develop.size == 65537)
        luminance.sort()
        fun percentile(p: Double): Double {
            val index = (luminance.size - 1) * p
            val i = index.toInt()
            val l = luminance[i].toDouble()
            return l + (luminance[min(i + 1, luminance.lastIndex)].toDouble() - l) * (index - i)
        }
        val dark = percentile(.05)
        val middle = percentile(.50)
        val bright = percentile(.98)
        if (bright < 1e-5) return Values()
        fun lookup(v: Double): Double {
            val x = v.toFloat().coerceIn(0f, 4f)
            // tone.table({}) for JPEG/TIFF equals linear clipped to display white.
            if (develop == null) return min(x, 1f).toDouble()
            val pos = x * 16384.0
            val index = min(pos.toInt(), 65535)
            return develop[index] + (develop[index + 1] - develop[index]) * (pos - index)
        }
        var low = -2.5
        var high = 2.5
        repeat(24) {
            val test = (low + high) / 2.0
            if (lookup(max(middle, 1e-6) * 2.0.pow(test)) < .18) low = test else high = test
        }
        val ev = min((low + high) / 2.0, log2(1.6 / max(bright, .01)))
        val gain = 2.0.pow(ev)
        val hi = lookup(bright * gain) + max(0.0, bright * gain - 1)
        val lo = lookup(dark * gain)
        return Values(
            exposure = (round(ev * 100) / 100).toFloat() + 0f,
            shadows = round(((.05 - lo) * 550).coerceIn(0.0, 40.0)).toFloat(),
            highlights = round(((.85 - hi) * 90).coerceIn(-65.0, 0.0)).toFloat(),
            blacks = -5f, contrast = 5f,
        )
    }

    internal fun sampleLinear(w: Int, h: Int, get: (Int, Int) -> Float): FloatArray {
        val d = min(1.0, 500.0 / max(w,h))
        val tw = round(w*d).toInt().coerceAtLeast(1)
        val th = round(h*d).toInt().coerceAtLeast(1)
        val luma = FloatArray(tw*th)
        val dx = w.toDouble()/tw
        val dy = h.toDouble()/th
        for (y in 0 until th) for (x in 0 until tw) {
            val left=x*dx; val right=(x+1)*dx; val top=y*dy; val bottom=(y+1)*dy
            var sum=0.0
            for (sy in top.toInt() until min(h,ceil(bottom).toInt())) {
                val wy = min(bottom,sy+1.0)-max(top,sy.toDouble())
                for (sx in left.toInt() until min(w,ceil(right).toInt()))
                    sum += get(sx,sy) * wy * (min(right,sx+1.0)-max(left,sx.toDouble()))
            }
            luma[y*tw+x]=(sum/(dx*dy)).toFloat()
        }
        return luma
    }

    fun forBitmap(bitmap: Bitmap, adjust: BasicAdjust): Values {
        val w = bitmap.width
        val h = bitmap.height
        val ratio = min(1.0, 500.0 / max(w, h))
        val tw = round(w * ratio).toInt().coerceAtLeast(1)
        val th = round(h * ratio).toInt().coerceAtLeast(1)
        val luma = FloatArray(tw * th)
        val pixel = IntArray(w)
        val row = FloatArray(w)
        val strip = FloatArray(tw)
        val balance = BasicTone.gains(adjust)
        val red = (balance.r * .2126).toFloat()
        val green = (balance.g * .7152).toFloat()
        val blue = (balance.b * .0722).toFloat()
        val dx = w.toDouble() / tw
        val dy = h.toDouble() / th
        // Exact rectangular pixel coverage (INTER_AREA), in linear light.
        for (y in 0 until h) {
            bitmap.getPixels(pixel, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val v = pixel[x]
                row[x] = red * linear[v ushr 16 and 255] + green * linear[v ushr 8 and 255] + blue * linear[v and 255]
            }
            for (tx in 0 until tw) {
                val l = tx * dx
                val r = (tx + 1) * dx
                var total = 0.0
                for (sx in l.toInt() until min(w, ceil(r).toInt()))
                    total += row[sx] * (min(r, sx + 1.0) - max(l, sx.toDouble()))
                strip[tx] = (total / dx).toFloat()
            }
            for (ty in (y / dy).toInt() until min(th, ceil((y + 1) / dy).toInt())) {
                val overlap = (min((ty + 1) * dy, y + 1.0) - max(ty * dy, y.toDouble())) / dy
                if (overlap <= 0) continue
                for (tx in 0 until tw) luma[ty * tw + tx] += strip[tx] * overlap.toFloat()
            }
        }
        return estimate(luma)
    }
}
