package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RawSpool09IntegrationTest {
    @get:Rule val dir=TemporaryFolder()
    private fun create(label:String,header:String,raster:ByteArray):File=dir.newFile(label).apply {
        outputStream().use{it.write(header.toByteArray(Charsets.US_ASCII));it.write(raster)}
    }
    @Test fun apparentWhitespaceAtFirstSampleIsPixelData(){
        val header="P6\n2 3\n65535\n"
        val raster=ByteArray(36){if(it==0)0x0a.toByte() else (it*17).toByte()}
        val f=create("valid",header,raster)
        val read=RawSpool09.verify(f,2,3,100_000_000)
        assertEquals(header.length.toLong(),read.payload)
        assertEquals((header.length+24).toLong(),read.rowOffset(2))
    }
    @Test fun parserRejectsOldBackCalculatedOffsetWhenTruncated(){
        val header="P6\n22 23\n65535\n"
        val body=ByteArray(22*23*6-1)
        val f=create("truncated",header,body)
        assertTrue(f.length()-22L*23L*6 in 10L..4096L)
        try{RawSpool09.verify(f,22,23,100_000_000);fail("old shifted offset accepted")}
        catch(_:java.io.EOFException){ }
    }
}
