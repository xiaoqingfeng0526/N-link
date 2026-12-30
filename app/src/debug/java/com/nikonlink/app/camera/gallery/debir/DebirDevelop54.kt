package com.nikonlink.app.camera.gallery.debir

import kotlin.math.pow
import kotlin.math.roundToInt

/** Diagnostic linear RGGB -> bilinear RGB -> sRGB transfer. Neutral gains by default.
 * Does not reapply sensor black/white levels. EXIF is applied once, after interpolation. */
internal object DebirDevelop54 {
    data class Picture(val width: Int, val height: Int, val argb: IntArray)
    fun render(raw: FloatArray, w: Int, h: Int, orientation: Int, guard: () -> Unit = {}): Picture {
        require(w >= 2 && h >= 2 && w%2 == 0 && h%2 == 0 && w.toLong()*h == raw.size.toLong())
        require(orientation in 1..8 && raw.all { it.isFinite() })
        val width = if (orientation <= 4) w else h
        val height = if (orientation <= 4) h else w
        val flipX = orientation in listOf(2,3,7,8)
        val flipY = orientation in listOf(3,4,6,7)
        val out = IntArray(w*h)
        fun code(x: Float): Int {
            val v = x.coerceIn(0f,1f).toDouble()
            return (255*(if (v <= .0031308) 12.92*v else 1.055*v.pow(1/2.4)-.055)).roundToInt()
        }
        fun channel(x: Int, y: Int) = x%2 + y%2
        for (y in 0 until h) {
            guard()
            for (x in 0 until w) {
                val c = channel(x,y)
                var pixel = -0x1000000
                for (k in 0..2) {
                    var sum = 0f
                    var n = 0
                    if (c == k) {
                        sum = raw[y*w+x]
                        n = 1
                    } else {
                        for (j in maxOf(0,y-1)..minOf(h-1,y+1))
                            for (i in maxOf(0,x-1)..minOf(w-1,x+1))
                                if (channel(i,j) == k) { sum += raw[j*w+i]; n++ }
                    }
                    pixel = pixel or (code(sum/n) shl (16-8*k))
                }
                val xx = if (flipX) w-1-x else x
                val yy = if (flipY) h-1-y else y
                out[if (orientation > 4) xx*h+yy else yy*w+xx] = pixel
            }
        }
        guard()
        return Picture(width,height,out)
    }
}
