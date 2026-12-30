package com.nikonlink.app.camera.gallery

import android.graphics.Bitmap
import android.graphics.Matrix
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Read only IFD0. Nikon thumbnails and embedded JPEGs can have their own orientation,
 * different from that of the original. Also works on a partial GetPartialObject reply. */
internal object PhotoOrientation {
    fun read(input: InputStream): Int? {
        val data = ByteArray(65536)
        var length = 0
        while (length < data.size) {
            val n = input.read(data, length, data.size - length)
            if (n <= 0) break
            length += n
        }
        return read(data, length)
    }

    fun read(data: ByteArray, length: Int = data.size): Int? {
        if (length !in 8..data.size) return null
        fun u(i: Int) = data[i].toInt() and 255
        var start = 0
        var end = length
        if (u(0) == 255 && u(1) == 216) {
            var i = 2
            while (i + 4 <= length && u(i) == 255) {
                val mark = u(i + 1)
                if (mark == 218 || mark == 217) return null
                if (mark == 255) { i++; continue }
                val count = u(i + 2) * 256 + u(i + 3)
                if (count < 2) return null
                if (mark == 225 && count >= 16 && i + 10 <= length &&
                    u(i+4) == 69 && u(i+5) == 120 && u(i+6) == 105 && u(i+7) == 102 &&
                    u(i+8) == 0 && u(i+9) == 0) {
                    start = i + 10
                    end = minOf(length, i + count + 2)
                    break
                }
                i += count + 2
            }
        }
        if (end - start < 8) return null
        val order = when (u(start) * 256 + u(start + 1)) {
            0x4949 -> ByteOrder.LITTLE_ENDIAN
            0x4d4d -> ByteOrder.BIG_ENDIAN
            else -> return null
        }
        val b = ByteBuffer.wrap(data).order(order)
        fun short(at: Int) = b.getShort(at).toInt() and 65535
        if (short(start + 2) != 42) return null
        val offset = b.getInt(start + 4)
        if (offset !in 8..(end - start - 2)) return null
        var entry = start + offset + 2
        repeat(short(entry - 2)) {
            if (entry > end - 12) return null
            if (short(entry) == 0x112 && short(entry + 2) == 3 && b.getInt(entry + 4) == 1)
                return short(entry + 8).takeIf { it in 1..8 }
            entry += 12
        }
        return null
    }

    // Preserve an untagged camera thumbnail without re-encoding its pixels.
    fun tag(jpeg: ByteArray, orientation: Int): ByteArray {
        if (orientation !in 2..8 || jpeg.size < 2 || jpeg[0] != (-1).toByte() ||
            jpeg[1] != (-40).toByte() || read(jpeg) != null) return jpeg
        val header = byteArrayOf(-1,-40,-1,-31,0,34,69,120,105,102,0,0,73,73,42,0,
            8,0,0,0,1,0,18,1,3,0,1,0,0,0,orientation.toByte(),0,0,0,0,0,0,0)
        return header.copyOf(header.size + jpeg.size - 2).also { jpeg.copyInto(it, header.size, 2) }
    }

    fun apply(raw: Bitmap, code: Int?, scale: Float = 1f): Bitmap =
        map(raw,code,scale,scale)

    // Match both edges of the integer display raster. A uniform scale followed
    // by a rounded crop otherwise leaves a fractional shift at the far edge.
    fun alignedPreview(raw: Bitmap, code: Int?, scale: Float): Bitmap {
        require(scale.isFinite() && scale>0f && scale<=1f)
        fun fit(n:Int)=maxOf(1,(n*scale).roundToInt()).toFloat()/n
        return map(raw,code,fit(raw.width),fit(raw.height))
    }

    private fun map(raw: Bitmap, code: Int?, sx: Float, sy: Float): Bitmap {
        if (code !in 2..8 && sx == 1f && sy == 1f) return raw
        val matrix = Matrix().apply {
            val flip = code == 2 || code == 4 || code == 5 || code == 7
            setScale(if (flip) -sx else sx, sy)
            postRotate(when (code) {
                3, 4 -> 180f
                5, 8 -> 270f
                6, 7 -> 90f
                else -> 0f
            })
        }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    }
}
