package com.nikonlink.app.camera.gallery.studio.finish

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class UltraHdrMpfTest {
    private fun fixture(order:ByteOrder,good:Boolean=true):ByteArray {
        val t=ByteBuffer.allocate(72).order(order)
        t.put((if(order==ByteOrder.BIG_ENDIAN)"MM" else "II").toByteArray()).putShort(42).putInt(8)
        t.putShort(2)
        t.putShort(0xb001.toShort()).putShort(4).putInt(1).putInt(2)
        t.putShort(0xb002.toShort()).putShort(7).putInt(32).putInt(40)
        t.putShort(0)
        t.putInt(40,0x030000)
        t.putInt(44,125)
        t.putInt(48,0)
        t.putInt(60,12)
        t.putInt(64,158-10)
        val p=ByteArrayOutputStream()
        p.write(byteArrayOf(255.toByte(),216.toByte(),255.toByte(),226.toByte(),0,78))
        p.write(byteArrayOf(77,80,70,0));p.write(t.array())
        p.write(byteArrayOf(255.toByte(),218.toByte(),0,8))
        while(p.size()<156)p.write(1)
        p.write(byteArrayOf(255.toByte(),(if(good)217 else 213).toByte()))
        p.write(byteArrayOf(255.toByte(),216.toByte(),1,1,1,1,1,1,1,1,255.toByte(),217.toByte()))
        return p.toByteArray()
    }
    @Test fun modifiesOnlyFourBytesOfPrimarySizeInEachEndian() {
        for(b in listOf(ByteOrder.LITTLE_ENDIAN,ByteOrder.BIG_ENDIAN)){
            val f=File.createTempFile("test-nlink-gainmap",".jpg")
            try {
                val a=fixture(b);f.writeBytes(a)
                val end=UltraHdrMpf.normalizeEncodedPair(f)
                assertEquals(UltraHdrMpf.Layout(158,158,12),end)
                val v=f.readBytes()
                assertEquals(158,ByteBuffer.wrap(v).order(b).getInt(10+44))
                assertTrue(a.indices.filter{a[it]!=v[it]}.all{it in 54..57})
                UltraHdrMpf.normalizeEncodedPair(f);assertArrayEquals(v,f.readBytes())
            }finally{f.delete()}
        }
    }
    @Test fun refusesPostExifMisalignmentInsteadOfLabelingItHdr() {
        val f=File.createTempFile("test-nlink-invalid-gainmap",".jpg")
        try {
            val a=fixture(ByteOrder.BIG_ENDIAN,false);f.writeBytes(a)
            assertThrows(IllegalArgumentException::class.java){UltraHdrMpf.normalizeEncodedPair(f)}
            assertArrayEquals(a,f.readBytes())
        }finally{f.delete()}
    }
}
