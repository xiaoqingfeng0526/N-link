package org.nlink.portrait

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class YuNet185Test {
    @get:Rule val folder=TemporaryFolder()
    @Test fun preferredAndCorruptMustNotDowngrade185() {
        val root=folder.root
        val old=File(root,YuNet185.OLD+".onnx")
        val latest=File(root,YuNet185.NEW+".onnx")
        assertEquals(YuNet185.OLD,YuNet185.preferred(root))
        old.writeBytes(ByteArray(YuNet185.bytes(YuNet185.OLD)))
        assertEquals(YuNet185.OLD,YuNet185.preferred(root))
        latest.writeBytes(ByteArray(YuNet185.bytes(YuNet185.NEW)))
        assertEquals(YuNet185.NEW,YuNet185.preferred(root))
        assertThrows(IOException::class.java){OrtOps.verify(root,YuNet185.preferred(root))}
        latest.appendBytes(byteArrayOf(1))
        assertThrows(IOException::class.java){OrtOps.verify(root,YuNet185.preferred(root))}
        assertTrue(latest.delete())
        assertEquals(YuNet185.OLD,YuNet185.preferred(root))
        assertThrows(IOException::class.java){OrtOps.verify(root,YuNet185.OLD)}
    }
    @Test fun twoDistinctOfficialModelKeys185() {
        assertEquals("yunet_2023mar",YuNet185.OLD)
        assertEquals("face_detection_yunet_2026may",YuNet185.NEW)
        assertEquals(232589,YuNet185.bytes(YuNet185.OLD))
        assertEquals(229738,YuNet185.bytes(YuNet185.NEW))
        assertEquals("8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4",OrtOps.HASH[OrtOps.id(YuNet185.OLD)])
        assertEquals("ebafce4e3c118d6554634be5c27ab333b4c047a9a8c3faf1d7cf93101c22f0f0",OrtOps.HASH[OrtOps.id(YuNet185.NEW)])
        assertThrows(IllegalArgumentException::class.java){YuNet185.expected("yunet_2026may")}
    }
}
