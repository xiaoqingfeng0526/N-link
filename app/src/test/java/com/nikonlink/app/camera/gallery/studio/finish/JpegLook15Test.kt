package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.export.CubeLut
import org.junit.Assert.*
import org.junit.Test

class JpegLook15Test {
    private fun cube(inverted: Boolean = false): CubeLut = checkNotNull(CubeLut.parse(buildString {
        appendLine("LUT_3D_SIZE 2")
        for (b in 0..1) for (g in 0..1) for (r in 0..1) {
            appendLine(if (inverted) "${1-b} ${1-r} ${1-g}" else "$b $r $g")
        }
    }))

    @Test fun changingHaloCollisionAndAlpha() {
        val lut = cube()
        val memo = JpegLook15.Memo(lut)
        val black = 0xff000000.toInt()
        val collision = black + 328757
        val row = intArrayOf(black, black, collision, black, 0, 0x7f123456)
        fun compare(input: IntArray, expectedHits: Int) {
            val data = input.copyOf()
            assertEquals(expectedHits, memo.apply(data, data.size))
            assertArrayEquals(IntArray(data.size) { lut.packedExact(input[it]) }, data)
        }
        compare(row, 1)
        compare(row, 2)
        // Same coordinates, only one opaque pixel changed during the second decode.
        compare(row.copyOf().also { it[1] = -1 }, 1)
    }

    @Test fun differentLookAndWindowSizes() {
        val pixels = java.util.Random(15).ints(257 * 32).toArray()
        for (i in pixels.indices step 2) pixels[i] = pixels[i] or 0xff000000.toInt()
        for (lut in listOf(cube(), cube(true))) {
            val memo = JpegLook15.Memo(lut)
            val expected = IntArray(pixels.size) { lut.packedExact(pixels[it]) }
            for (width in listOf(257, 514, 32)) {
                val actual = pixels.copyOf()
                val hits = memo.apply(actual, width)
                if (width != 257) assertTrue(hits > 0)
                assertArrayEquals(expected, actual)
            }
        }
    }

    @Test fun onlyPreBasicLutAndBoundedBudget() {
        val c = ColorLayer(source=ColorSource.CUBE, cubePath="example.cube", cubeSha256="ab".repeat(32))
        assertTrue(JpegLook15.eligible(c))
        assertFalse(JpegLook15.eligible(ColorLayer()))
        assertFalse(JpegLook15.eligible(c.copy(adjust=Adjust(contrast=.2f))))
        assertFalse(JpegLook15.eligible(c.copy(adjust=Adjust(basic=BasicAdjust(shadows=15f)))))
        assertFalse(JpegLook15.eligible(c.copy(aes=AesLook("flux2_dev",.5f,.8f))))
        assertTrue(JpegLook15.BYTES in (4L shl 20)..(16L shl 20))
    }
}
