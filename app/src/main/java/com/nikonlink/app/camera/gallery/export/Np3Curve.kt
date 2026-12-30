package com.nikonlink.app.camera.gallery.export

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** NP3 master tone curve in the display-encoded Rec.601 luma domain. */
class Np3Curve private constructor(internal val points: DoubleArray, private val lut: FloatArray) {
    companion object {
        private const val LUT_SIZE = 4096

        /** A valid parameter-only recipe returns null. Truncated or malformed records are rejected. */
        fun parse(bytes: ByteArray): Np3Curve? =
            Np3Parser.records(bytes)[2]?.let(::readCurve)

        internal fun readCurve(block: ByteArray): Np3Curve {
            val data = ByteBuffer.wrap(block).order(ByteOrder.BIG_ENDIAN)
            require(block.size == 578 && data.short.toInt() == 0x4930) { "NP3 曲线块无效" }
            data.position(64)
            return fromPoints(DoubleArray(257) {
                val raw = data.short.toInt()
                require(raw >= 0) { "NP3 曲线值超出范围" }
                raw / 32767.0
            })
        }

        internal fun fromPoints(points: DoubleArray): Np3Curve {
            require(points.size == 257 && points.all { it in 0.0..1.0 })
            return Np3Curve(points, FloatArray(LUT_SIZE) { index ->
                val position = index * 256.0 / (LUT_SIZE - 1)
                val lower = position.toInt().coerceAtMost(255)
                val mix = position - lower
                (points[lower] * (1.0 - mix) + points[lower + 1] * mix).toFloat()
            })
        }
    }

    internal fun gpuEntries(): FloatArray = lut.copyOf()

    fun mapArgb(pixel: Int): Int {
        val red = (pixel ushr 16 and 255) / 255.0
        val green = (pixel ushr 8 and 255) / 255.0
        val blue = (pixel and 255) / 255.0
        val y = red * 0.299 + green * 0.587 + blue * 0.114
        val target = lut[(y * (LUT_SIZE - 1) + 0.5).toInt()].toDouble()
        val ratio = if (y > 1e-5) target / y else 0.0
        val maximum = maxOf(red, green, blue) * ratio
        val grayMix = when {
            y <= 1e-5 -> 1.0
            maximum > 1.0 -> ((1.0 - target) / (maximum - target).coerceAtLeast(1e-5)).coerceIn(0.0, 1.0)
            else -> 0.0
        }
        fun channel(input: Double): Int {
            val scaled = input * ratio
            val mapped = scaled + grayMix * (target - scaled)
            return (mapped * 255.0 + 0.5).toInt().coerceIn(0, 255)
        }
        return (pixel and 0xff000000.toInt()) or (channel(red) shl 16) or
            (channel(green) shl 8) or channel(blue)
    }
}
