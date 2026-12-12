package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.export.CubeLut
import java.io.File
import kotlin.math.roundToInt

/** Inputs are borrowed. Return the input for a no-op, otherwise an owned, mutable result. */
object ColorPipeline {
    fun apply(bmp: Bitmap, color: ColorLayer): Bitmap {
        val adjust = if (color.source == ColorSource.NP3 && color.np3?.hasCurve == true) {
            color.adjust.copy(brightness = 0f, contrast = 0f)
        } else color.adjust
        val source = when (color.source) {
            ColorSource.NONE -> bmp
            ColorSource.BUILTIN -> applyBuiltinFilter(bmp, color.filter, color.filterIntensity)
            ColorSource.CUBE -> {
                val file = File(requireNotNull(color.cubePath) { "请先导入 LUT" })
                require(file.length() in 1..5L * 1024 * 1024) { "LUT 不存在或过大" }
                val bytes = file.readBytes()
                require(color.cubeSha256.isEmpty() || FinishJson.sha256(bytes) == color.cubeSha256) { "LUT 已更换，请重新选择" }
                requireNotNull(CubeLut.parse(bytes.decodeToString())) { "LUT 格式无效" }.apply(bmp)
            }
            ColorSource.NP3 -> {
                val ref = requireNotNull(color.np3) { "请先导入 NP3" }
                val curve = Np3Curve.parseCurve(File(ref.path), ref.sha256)
                if (curve == null) bmp else Np3Curve.apply(bmp, curve)
            }
        }
        if (adjust.isNeutral) return source
        return transform(source, reuse = source !== bmp) { adjustPixel(it, adjust) }
    }

    /** Parse once on selection, never read files or parse the LUT in the frame loop. */
    internal fun monitorTransform(color: ColorLayer): (Bitmap) -> Bitmap {
        return when (color.source) {
            ColorSource.CUBE -> {
                val file = File(requireNotNull(color.cubePath))
                require(file.length() in 1..5L * 1024 * 1024)
                val bytes = file.readBytes()
                require(FinishJson.sha256(bytes) == color.cubeSha256)
                val lut = requireNotNull(CubeLut.parse(bytes.decodeToString()))
                lut::apply
            }
            ColorSource.NP3 -> {
                val ref = requireNotNull(color.np3)
                val curve = requireNotNull(Np3Curve.parseCurve(File(ref.path), ref.sha256)) { "纯参数 NP3 没有可预览的曲线" }
                val transform: (Bitmap) -> Bitmap = { Np3Curve.apply(it, curve) }
                transform
            }
            else -> { bitmap -> apply(bitmap, color) }
        }
    }

    private fun applyBuiltinFilter(src: Bitmap, filter: BuiltinFilter, intensity: Float): Bitmap {
        if (filter == BuiltinFilter.NONE || intensity <= 0f) return src
        val amount = intensity.coerceIn(0f, 1f)
        return transform(src) { filterPixel(it, filter, amount) }
    }

    internal fun filterPixel(pixel: Int, filter: BuiltinFilter, amount: Float): Int {
        val r = pixel ushr 16 and 255
        val g = pixel ushr 8 and 255
        val b = pixel and 255
        val y = luma(r, g, b)
        fun mix(input: Int, full: Float) = clip(input + amount * (full.coerceIn(0f, 255f) - input))
        fun result(red: Float, green: Float, blue: Float) =
            pack(pixel, mix(r, red), mix(g, green), mix(b, blue))
        return when (filter) {
            BuiltinFilter.NONE -> pixel
            BuiltinFilter.WARM_FILM -> result(0.92f*r + 0.06f*y + 14f, 0.91f*g + 0.06f*y + 7f, 0.84f*b + 0.08f*y + 5f)
            BuiltinFilter.COOL_CYAN -> {
                val mid = 1f - kotlin.math.abs(y / 127.5f - 1f)
                result(0.94f*r - 7f*mid, g + 6f*mid, 1.03f*b + 8f*mid)
            }
            BuiltinFilter.LOW_CONTRAST_FADE -> result(0.65f*r + 0.17f*y + 27f, 0.65f*g + 0.17f*y + 26f, 0.65f*b + 0.17f*y + 25f)
            BuiltinFilter.MONO_SILVER -> {
                val gray = (0.4f*r + 0.48f*g + 0.12f*b - 128f) * 1.07f + 128f
                val tint = (gray - 128f) / 48f
                result(gray + tint, gray, gray - tint)
            }
            BuiltinFilter.EDITORIAL_VIVID -> {
                val base = y + (y - 127.5f) * 0.14f * (1f - kotlin.math.abs(y / 127.5f - 1f))
                result(base + 1.17f*(r-y), base + 1.17f*(g-y), base + 1.17f*(b-y))
            }
        }
    }

    fun applyAdjust(bmp: Bitmap, adjust: Adjust): Bitmap =
        if (adjust.isNeutral) bmp else transform(bmp) { adjustPixel(it, adjust) }

    internal fun adjustPixel(pixel: Int, adjust: Adjust): Int {
        fun channel(v: Int) = contrast(brightness(v and 255, adjust.brightness), adjust.contrast)
        val r = channel(pixel ushr 16)
        val g = channel(pixel ushr 8)
        val b = channel(pixel)
        val y = luma(r, g, b)
        return pack(pixel, saturate(r, y, adjust.saturation), saturate(g, y, adjust.saturation), saturate(b, y, adjust.saturation))
    }

    fun brightness(v: Int, b: Float) = clip(v + b.coerceIn(-1f, 1f) * 63.75f)
    fun contrast(v: Int, c: Float) = clip((v - 127.5f) * (1f + c.coerceIn(-1f, 1f)) + 127.5f)
    fun luma(r: Int, g: Int, b: Int) = 0.299f*r + 0.587f*g + 0.114f*b
    private fun saturate(v: Int, y: Float, s: Float) = clip(y + (v - y) * (1f + s.coerceIn(-1f, 1f)))
    fun saturation(r: Int, g: Int, b: Int, s: Float): Triple<Int, Int, Int> {
        val y = luma(r, g, b)
        return Triple(saturate(r, y, s), saturate(g, y, s), saturate(b, y, s))
    }

    private fun clip(value: Float) = value.roundToInt().coerceIn(0, 255)
    private fun pack(pixel: Int, r: Int, g: Int, b: Int) =
        (pixel and 0xff000000.toInt()) or (r shl 16) or (g shl 8) or b

    internal inline fun transform(src: Bitmap, reuse: Boolean = false, fn: (Int) -> Int): Bitmap {
        val row = IntArray(src.width)
        val result = if (reuse && src.isMutable) src
            else Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until src.height) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                src.getPixels(row, 0, row.size, 0, y, row.size, 1)
                for (x in row.indices) row[x] = fn(row[x])
                result.setPixels(row, 0, row.size, 0, y, row.size, 1)
            }
            return result
        } catch (failure: Throwable) {
            result.recycle()
            throw failure
        } finally {
            if (reuse && result !== src) src.recycle()
        }
    }
}
