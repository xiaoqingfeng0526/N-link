package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class NefEmbeddedPreviewTest {
    private fun extract(bytes: ByteArray): ByteArray? {
        val file = File.createTempFile("embedded", ".nef")
        try {
            file.writeBytes(bytes)
            return file.inputStream().use { NefEmbeddedPreview.extract(it.channel) }
        } finally { file.delete() }
    }

    @Test fun largestValidSubIfdWinsInEitherByteOrder() {
        for (order in listOf(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            val data = ByteBuffer.allocate(120).order(order)
            fun tag(code: Int, value: Int) {
                data.putShort(code.toShort()).putShort(4).putInt(1).putInt(value)
            }
            data.putShort(if (order == ByteOrder.BIG_ENDIAN) 0x4d4d else 0x4949)
                .putShort(42).putInt(8).putShort(3)
            tag(0x201, 100)
            tag(0x202, 4)
            tag(0x14a, 50)
            data.putInt(8).putShort(2)
            tag(0x201, 106)
            tag(0x202, 6)
            val thumb = byteArrayOf(-1, -40, -1, -39)
            val preview = byteArrayOf(-1, -40, 1, 2, -1, -39)
            data.position(100)
            data.put(thumb)
            data.position(106)
            data.put(preview)
            assertArrayEquals(preview, extract(data.array()))
            assertArrayEquals(thumb, extract(data.array().copyOf(109)))
            assertNull(extract(data.array().copyOf(99)))
        }
    }
}
