package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.util.concurrent.CancellationException

class AesBulk91Test {
    private fun direct(n: Int): IntBuffer =
        ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asIntBuffer()

    @Test fun repeatedFullTailAndUnalignedBand() {
        val sparse = AesBulk91(8192)
        val index = direct(8192)
        val result = direct(8192)
        for (size in listOf(1, 8191, 8192, 1, 17, 8192, 255)) {
            val ref = IntArray(size * 5 + 11) { -99 }
            val out = ref.copyOf()
            for (i in 0 until size) {
                sparse.positions[i] = i * 5 + 1
                ref[7 + sparse.positions[i]] = (i * -199) xor size
            }
            sparse.upload(index, size)
            for (i in 0 until size) result.put(i, ref[7 + index[i]])
            var next = 0
            sparse.scatter(result, size, size, { error("unexpected fallback") }) { ix, v ->
                assertEquals(5 * next++ + 1, ix)
                out[7 + ix] = v
            }
            assertArrayEquals(ref, out)
            assertEquals(size, next)
            for (v in listOf(index, result)) {
                assertEquals(0, v.position())
                assertEquals(v.capacity(), v.limit())
            }
        }
    }

    @Test fun partialRefusalAndCancellationDoNotReuseOldResults() {
        val sparse = AesBulk91(10)
        val view = direct(10)
        for (i in 0..9) {
            sparse.positions[i] = i * 7
            view.put(i, i - 100)
        }
        assertThrows(CancellationException::class.java) {
            sparse.scatter(view, 10, 10, { error("unexpected fallback") }) { ix, _ ->
                if (ix == 21) throw CancellationException()
            }
        }
        for (rc in listOf(-1, 0, 7, 10)) {
            val seen = mutableListOf<Int>()
            // Invalid JNI result must not read even one old word.
            sparse.scatter(direct(0), 8, rc, { it + 5 }) { ix, value ->
                assertEquals(ix + 5, value)
                seen += ix
            }
            assertEquals(List(8) { it * 7 }, seen)
        }
        view.put(0, 582)
        sparse.positions[0] = 23
        sparse.scatter(view, 1, 1, { error("unexpected fallback") }) { ix, value ->
            assertEquals(23, ix)
            assertEquals(582, value)
        }
    }

    @Test fun rejectOutOfBoundsAndRestoreBuffer() {
        assertThrows(IllegalArgumentException::class.java) { AesBulk91(8193) }
        val sparse = AesBulk91(4)
        val view = direct(2)
        assertThrows(IllegalArgumentException::class.java) { sparse.upload(view, 5) }
        assertThrows(java.nio.BufferOverflowException::class.java) { sparse.upload(view, 3) }
        assertThrows(java.nio.BufferUnderflowException::class.java) {
            sparse.scatter(view, 3, 3, { error("unexpected fallback") }) { _, _ -> error("read stale") }
        }
        assertEquals(0, view.position())
        assertEquals(2, view.limit())
    }
}
