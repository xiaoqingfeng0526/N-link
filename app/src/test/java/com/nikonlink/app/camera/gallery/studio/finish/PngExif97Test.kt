package com.nikonlink.app.camera.gallery.studio.finish

import androidx.exifinterface.media.ExifInterface as E
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class PngExif97Test {
    private class Reader(bytes: ByteArray) {
        val t = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun ifd(offset: Int): Map<Int, Int> {
            val n = t.getShort(offset).toInt()
            assertEquals(0,t.getInt(offset + 2 + 12*n))
            val entries = List(n) { offset + 2 + it*12 }.associate {
                (t.getShort(it).toInt() and 65535) to (it+8)
            }
            assertEquals(n, entries.size)
            assertEquals(entries.keys.sorted(), entries.keys.toList())
            return entries
        }
        val root = ifd(t.getInt(4))
        val photo = ifd(t.getInt(root.getValue(0x8769)))
    }

    @Test fun onlyAllowedCaptureFieldsAndNoLinkedIfds() {
        val allowed = mapOf(E.TAG_EXPOSURE_BIAS_VALUE to "-1/3", E.TAG_LENS_MODEL to "Test 97",
            E.TAG_MAKE to "CameraMaker", E.TAG_LENS_MAKE to "LensMaker", E.TAG_MODEL to "Camera", E.TAG_PHOTOGRAPHIC_SENSITIVITY to "65535",
            E.TAG_EXPOSURE_TIME to "1/60", E.TAG_ORIENTATION to "8")
        val bytes = PngExif97.encode(643,507,false,true){allowed[it] ?: "PRIVATE"}
        assertFalse(String(bytes,Charsets.US_ASCII).contains("PRIVATE"))
        assertTrue(bytes.take(8).toByteArray().contentEquals(byteArrayOf(73,73,42,0,8,0,0,0)))
        with(Reader(bytes)){
            assertEquals(setOf(0x100,0x101,0x110,0x112,0x8769,0x10f),root.keys)
            assertEquals(setOf(0x8827,0x829a,0x9204,0x9000,0xa000,0xa001,0xa002,0xa003,0xa433,0xa434),photo.keys)
            assertEquals(1,t.getInt(root.getValue(0x112)))
            assertEquals(65535,t.getInt(photo.getValue(0x8827)))
            val exposure=t.getInt(photo.getValue(0x829a))
            assertEquals(1,t.getInt(exposure))
            assertEquals(60,t.getInt(exposure+4))
            val bias=t.getInt(photo.getValue(0x9204))
            assertEquals(-1,t.getInt(bias))
            assertEquals(3,t.getInt(bias+4))
        }
    }

    @Test fun strippedOutputNeverTouchesTheSource() {
        val bytes=PngExif97.encode(643,507,true,true){error("source touched")}
        with(Reader(bytes)){
            assertEquals(setOf(0x100,0x101,0x112,0x8769),root.keys)
            assertEquals(setOf(0x9000,0xa000,0xa001,0xa002,0xa003),photo.keys)
            assertEquals(643,t.getInt(root.getValue(0x100)))
            assertEquals(507,t.getInt(root.getValue(0x101)))
            assertEquals(643,t.getInt(photo.getValue(0xa002)))
            assertEquals(507,t.getInt(photo.getValue(0xa003)))
            assertEquals(1,t.getInt(photo.getValue(0xa001)))
        }
        assertThrows(IllegalArgumentException::class.java) { PngExif97.encode(1,-1,true,true){null} }
    }
}