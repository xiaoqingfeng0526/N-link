package com.nikonlink.app.camera.gallery.export

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class Np3ParserTest {
    private fun sample(curve: Boolean, modern: Boolean = true): ByteArray {
        val out = ByteBuffer.allocate(1024).putInt(Np3Parser.MAGIC)
        fun field(tag: Int, data: ByteArray) {
            out.putInt(tag).putInt(data.size).put(data)
        }
        field(256, (if (modern) "0310" else "0300").toByteArray())
        field(512, "Film".toByteArray().copyOf(20))
        for (i in 3..if (modern) 30 else 22) field(i * 256, byteArrayOf(130.toByte(), 1))
        if (curve) field(2, byteArrayOf(73, 48).copyOf(578))
        if (modern) {
            field(0x1f00, ByteArray(28))
            field(0x2000, ByteArray(20))
        } else field(0x10100, "原始备注".toByteArray())
        out.putInt(0)
        return out.array().copyOf(out.position())
    }

    @Test fun stripOnlyCurveAndRetainOpaqueFieldsAndNote() {
        for (modern in listOf(true, false)) {
            val full = sample(true, modern)
            val data = Np3Parser.parse(full)
            assertEquals("Film", data.name)
            assertEquals("2", data.parameters["亮度"])
            assertEquals(257, data.curve!!.points.size)
            val result = Np3Stripper.stripCurve(full)
            assertArrayEquals(sample(false, modern), result)
            assertArrayEquals(result, Np3Stripper.stripCurve(result))
            assertNull(Np3Parser.parse(result).curve)
            if (modern) {
                assertEquals(978, full.size)
                assertEquals(392, result.size)
                assertEquals(29, data.parameterCount)
            } else assertEquals("原始备注", data.note)
        }
    }

    @Test fun rejectInvalidVersionMissingParametersAndTruncation() {
        val good = sample(true)
        for (bad in listOf(good.copyOf(391), good.clone().apply { this[12] = 88 },
            good.clone().apply { this[46] = 99 })) {
            assertThrows(IllegalArgumentException::class.java) { Np3Stripper.stripCurve(bad) }
        }
    }
}
