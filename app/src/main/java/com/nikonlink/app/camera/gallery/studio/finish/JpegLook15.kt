package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.export.CubeLut

/** One verified photography LUT per export. Only the pointwise pass before Basic
 * can be shared. Neither decoder coordinates nor the source bitmap identify a pixel. */
internal object JpegLook15 {
    private const val BITS = 19
    const val BYTES = 4194304L + 512L

    internal fun eligible(color: ColorLayer) =
        color.source == ColorSource.CUBE && color.adjust.isNeutral &&
            !BaseColorRuntime.needs(color) && color.portrait?.active != true

    /** Bind both paths to the same, already parsed cube. Caller reserves BYTES
     * in addition to the regular CubeLut.apply input/output strip allowance. */
    fun wrap(color: ColorLayer, cube: CubeLut,
             fallback: (Bitmap, Int, Int, Int, Int) -> Bitmap): (Bitmap, Int, Int, Int, Int) -> Bitmap {
        return wrap66(color,cube,fallback,null)
    }

    // The private guide owner alone can consume the pixels immediately. Other callers
    // always receive the old premultiplied sRGB bitmap produced by the original method.
    internal fun wrap66(color: ColorLayer, cube: CubeLut,
             fallback: (Bitmap, Int, Int, Int, Int) -> Bitmap,
             packed: ((IntArray) -> Boolean)?): (Bitmap, Int, Int, Int, Int) -> Bitmap {
        if (!eligible(color)) return fallback
        val owner = Thread.currentThread()
        val memo = Memo(cube)
        return operation@{ src, x, y, w, h ->
            if (Thread.currentThread() !== owner) fallback(src, x, y, w, h)
            else {
                val width = src.width
                val height = src.height
                val pixels = IntArray(Math.multiplyExact(width, height))
                src.getPixels(pixels, 0, width, 0, 0, width, height)
                val hits = memo.apply(pixels, width)
                ExportPerf.current()?.let {
                    it.count("jpegLook15Hits", hits.toLong())
                    it.count("jpegLook15Evaluations", (pixels.size - hits).toLong())
                }
                if (packed?.invoke(pixels) == true) return@operation src
                // Match the same sRGB and premultiplication boundary as CubeLut.blend.
                val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                try {
                    out.setPixels(pixels, 0, width, 0, 0, width, height)
                    out
                } catch (failure: Throwable) {
                    out.recycle()
                    throw failure
                }
            }
        }
    }

    internal class Memo(private val cube: CubeLut) {
        // High word is the complete input ARGB, low word the exact output.
        // Opaque keys can never match an unused zero-initialized entry.
        private val entries = LongArray(1 shl BITS)

        fun apply(pixels: IntArray, width: Int): Int {
            require(width > 0 && pixels.size % width == 0)
            var hits = 0
            for (start in pixels.indices step width) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                for (i in start until start + width) {
                    val input = pixels[i]
                    if (input ushr 24 != 255) {
                        pixels[i] = cube.packedExact(input)
                        continue
                    }
                    val index = (input * -1640531527).ushr(32 - BITS)
                    val entry = entries[index]
                    if ((entry ushr 32).toInt() == input) {
                        pixels[i] = entry.toInt()
                        hits++
                    } else {
                        val output = cube.packedExact(input)
                        entries[index] = (input.toLong() shl 32) or (output.toLong() and 0xffffffffL)
                        pixels[i] = output
                    }
                }
            }
            return hits
        }
    }
}
