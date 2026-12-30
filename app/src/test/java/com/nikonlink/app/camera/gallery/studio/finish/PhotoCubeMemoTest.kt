package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.export.CubeLut
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class PhotoCubeMemoTest {
    private val cube = requireNotNull(CubeLut.parse("""
        LUT_3D_SIZE 2
        -0.2 0.25 0
        0.99 0.5 0
        0 1.2 0.25
        0.85 1 0
        0 0 1
        1 0.3 0.7
        0.05 1 1.1
        1 1 1
    """.trimIndent()))

    @Test fun hitsAndEvictionsPreserveExactCodes() {
        val memo = PhotoCubeMemo(cube)
        val rng = Random(410)
        repeat(100_000) {
            val color = rng.nextInt() or 0xff000000.toInt()
            val expected = cube.packedExact(color)
            assertEquals(expected, memo.packedExact(color))
            assertEquals(expected, memo.packedExact(color))
        }
        assertEquals(200_000L, memo.hits + memo.misses)
        assertEquals(true, memo.hits >= 100_000L)
    }

    @Test fun collidingOpaqueKeysAreComparedInFull() {
        val memo = PhotoCubeMemo(cube)
        val a = 0xff000000.toInt()
        val b = a or 28657 // both map to slot 18176
        for (argb in intArrayOf(a, a, b, a)) {
            assertEquals(cube.packedExact(argb), memo.packedExact(argb))
        }
        assertEquals(1L, memo.hits)
        assertEquals(3L, memo.misses)
    }

    @Test fun transparentPixelsBypassAndIndependentLutsNeverShareResults() {
        val black = requireNotNull(CubeLut.parse("LUT_3D_SIZE 2\n" + "0 0 0\n".repeat(8)))
        val first = PhotoCubeMemo(cube)
        val second = PhotoCubeMemo(black)
        for (argb in intArrayOf(0, 0x01ffffff, 0x7f123456)) {
            assertEquals(cube.packedExact(argb), first.packedExact(argb))
        }
        assertEquals(0L, first.hits + first.misses)
        repeat(2) {
            assertEquals(cube.packedExact(-1), first.packedExact(-1))
            assertEquals(black.packedExact(-1), second.packedExact(-1))
        }
        assertEquals(1L, first.hits)
        assertEquals(1L, second.hits)
    }
}
