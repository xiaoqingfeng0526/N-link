package com.nikonlink.app.camera.gallery.debir

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class DebirBurstTest {
    private val levels = listOf(128, 132, 135, 143).mapIndexed { i, black ->
        DebirFrame.Level(black.toFloat(), 16000f + i * 100)
    }
    private val frames = List(4) { i ->
        DebirFrame("series-a", i, ('a' + i).toString().repeat(64), 100L + i, 1000L, 400,
            18, 10, "RGGB", 6, levels)
    }
    private val reader = DebirRowReader { f, x, y, count, dst ->
        assertTrue(x >= 0 && x + count <= f.width && y in 0 until f.height)
        for (i in 0 until count) dst[i] = (f.index * 7309 + y * 1003 + (x + i) * 277) % 20000
        count
    }

    @Test fun packMatchesNumpyAndDoesNotApplyExif() {
        val burst = DebirBurst(frames)
        val packed = FloatArray(4 * 24 * 16)
        burst.pack(0, 0, 24, 16, packed, reader)
        val bytes = ByteBuffer.allocate(4 * packed.size).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asFloatBuffer().put(packed)
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes.array())
        assertEquals("23c4eb34a3fad0ada7439fbb622873d7156eecb11d8c03e92a95a942bfe2dfb8",
            hash.joinToString("") { "%02x".format(it) })
        assertEquals(6, burst.orientation)
    }

    @Test fun rightBottomCornerMatchesFullWindowAndUnpacksInMosaicOrder() {
        val burst = DebirBurst(frames)
        val full = FloatArray(4 * 24 * 16)
        val corner = FloatArray(4 * 8 * 8)
        burst.pack(0, 0, 24, 16, full, reader)
        burst.pack(16, 8, 8, 8, corner, reader)
        for (i in 0 until 16) for (r in 0..3) for (c in 0..3) {
            assertEquals(full[i * 96 + (r + 4) * 12 + c + 8], corner[i * 16 + r * 4 + c], 0f)
        }
        val ys = mutableListOf<Int>()
        burst.unpack(16, 8, 8, 8, corner.copyOf(64)) { x, y, row ->
            ys.add(y)
            assertEquals(16, x)
            assertEquals(2, row.size)
            for (c in 0..1) {
                val level = levels[(y - 8) * 2 + c]
                assertEquals((y * 1003 + (x + c) * 277 - level.black) / (level.white - level.black), row[c], 0f)
            }
        }
        assertEquals(listOf(8, 9), ys)
    }

    @Test fun rejectsWrongFrameCountMixedOrReorderedCaptureAndUncalibratedRaw() {
        fun reject(f: List<DebirFrame>) = assertThrows(IllegalArgumentException::class.java) { DebirBurst(f) }
        reject(emptyList())
        reject(frames.take(1))
        reject(frames + frames)
        reject(frames.reversed())
        val f = frames.last()
        listOf(f.copy(groupId = "other"), f.copy(timestampNs = 100), f.copy(index = 0),
            f.copy(sourceSha256 = frames[0].sourceSha256.uppercase()), f.copy(iso = 0),
            f.copy(width = 20), f.copy(cfa = "GRBG"), f.copy(exifOrientation = 1),
            f.copy(levels = emptyList()), f.copy(levels = List(4) { DebirFrame.Level(1f, Float.NaN) })
        ).forEach { reject(frames.dropLast(1) + it) }
    }

    @Test fun sensorClockEndMustFitEvenOnTheLastExposure() {
        val t = frames.last().copy(timestampNs = Long.MAX_VALUE - 10, exposureNs = 10L)
        DebirBurst(frames.dropLast(1) + t)
        assertThrows(IllegalArgumentException::class.java) {
            DebirBurst(frames.dropLast(1) + t.copy(exposureNs = 11L))
        }
    }

    @Test fun rejectsPhaseSizeAndArithmeticOverflowBeforeReading() {
        val burst = DebirBurst(frames)
        listOf(1 to 8, 0 to 7, 0 to 32, Int.MAX_VALUE to 8).forEach { (x, width) ->
            assertThrows(IllegalArgumentException::class.java) { burst.pack(x, 0, width, 8, FloatArray(256), reader) }
        }
        val big = DebirBurst(frames.map { it.copy(width = 65536, height = 65536) })
        assertThrows(IllegalArgumentException::class.java) { big.pack(0, 0, 65536, 65536, FloatArray(0), reader) }
        assertThrows(IllegalArgumentException::class.java) { big.unpack(0, 0, 65536, 65536, FloatArray(0)) { _, _, _ -> fail() } }
        assertThrows(IllegalArgumentException::class.java) { DebirBurst(frames.map { it.copy(width = Int.MAX_VALUE - 1) }) }
    }

    @Test fun shortReadsCancellationAndInvalidOutputPropagate() {
        val burst = DebirBurst(frames)
        assertThrows(IllegalStateException::class.java) {
            burst.pack(0, 0, 8, 8, FloatArray(256), DebirRowReader { _, _, _, n, _ -> n - 1 })
        }
        assertThrows(CancellationException::class.java) {
            burst.pack(0, 0, 8, 8, FloatArray(256), reader) { throw CancellationException() }
        }
        assertThrows(IllegalArgumentException::class.java) {
            burst.unpack(0, 0, 8, 8, FloatArray(64) { Float.NaN }) { _, _, _ -> fail() }
        }
        burst.unpack(0, 0, 8, 8, FloatArray(64) { if (it < 32) -1f else 2f }) { _, y, row ->
            assertTrue(row.all { it == (y % 2).toFloat() })
        }
    }
}
