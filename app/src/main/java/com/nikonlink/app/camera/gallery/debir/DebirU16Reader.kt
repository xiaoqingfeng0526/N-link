package com.nikonlink.app.camera.gallery.debir

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Borrowed, immutable active sensor planes. The caller owns each buffer until pack returns.
 * Accepts little-endian uint16 storage with an optional stride, never packed RAW10/12/14.
 * No copy of the full image. Metadata, including origin CFA and source identity, must
 * already have been checked by the source. Do not pass an RGB preview or a PPM here. */
internal class DebirU16Reader(input: List<Plane>) : DebirRowReader {
    class Plane(val frame: DebirFrame, buffer: ByteBuffer, val strideBytes: Int) {
        private val pixels = buffer.slice().asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
        init {
            require(frame.width > 0 && frame.height > 0 && strideBytes >= 2L * frame.width)
            val needed = (frame.height - 1L) * strideBytes + 2L * frame.width
            require(needed <= pixels.remaining()) { "Truncated DEBIR sensor plane" }
        }
        fun copyRow(x: Int, y: Int, count: Int, dst: IntArray) {
            require(y in 0 until frame.height && x >= 0 && count in 1..dst.size && count <= frame.width - x)
            val start = y * strideBytes + 2 * x
            for (i in 0 until count) dst[i] = pixels.getShort(start + 2 * i).toInt() and 65535
        }
    }
    private val planes = input.toList()
    init {
        DebirBurst(planes.map { it.frame })
    }
    override fun read(frame: DebirFrame, x: Int, y: Int, count: Int, dst: IntArray): Int {
        val plane = planes[frame.index]
        require(frame == plane.frame) { "DEBIR source mismatch" }
        plane.copyRow(x, y, count, dst)
        return count
    }
}
