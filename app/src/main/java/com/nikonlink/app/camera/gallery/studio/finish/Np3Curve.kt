package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.export.Np3Curve as ToneCurve
import java.io.File

/** Both the share and studio paths use the same verified NP3 parser and pixel mapping. */
object Np3Curve {
    class Curve internal constructor(internal val mapping: ToneCurve) {
        constructor(points: FloatArray) : this(ToneCurve.fromPoints(DoubleArray(points.size) { points[it].toDouble() }))
        val points = FloatArray(257) { mapping.points[it].toFloat() }

        fun at(x: Float): Float {
            val position = x.coerceIn(0f, 1f) * 256f
            val lower = position.toInt().coerceAtMost(255)
            val mix = position - lower
            return points[lower] * (1f - mix) + points[lower + 1] * mix
        }
    }

    fun parseCurve(file: File, sha256: String = ""): Curve? {
        require(file.length() in 1..65536L) { "NP3 文件不存在或过大" }
        val bytes = file.readBytes()
        require(sha256.isEmpty() || FinishJson.sha256(bytes).equals(sha256, ignoreCase = true)) { "NP3 文件校验失败" }
        return ToneCurve.parse(bytes)?.let(::Curve)
    }

    fun apply(bmp: Bitmap, curve: Curve): Bitmap =
        ColorPipeline.transform(bmp) { curve.mapping.mapArgb(it) }
}
