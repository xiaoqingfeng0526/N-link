package com.nikonlink.app.camera.gallery.studio.finish

import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class ExportRasterTest {
    @Test fun exactGeometryAndOverflowAreIndependentOfOrientation() {
        for((w,h) in listOf(10000 to 10000,12500 to 8000,8000 to 12500)){
            assertEquals(100_000_000L,ExportRaster.pixels(w,h))
            assertTrue(ExportRaster.source(w,h))
            assertTrue(ExportRaster.beyondJpeg(w,h))
        }
        assertFalse(ExportRaster.source(12501,8000))
        assertFalse(ExportRaster.source(10000,10001))
        assertFalse(ExportRaster.source(0,10000))
        assertFalse(ExportRaster.source(Int.MAX_VALUE,Int.MAX_VALUE))
        assertTrue(ExportRaster.output(12800,10000))
        assertFalse(ExportRaster.output(12801,10000))
    }
    @Test fun raw8240SeriesSpatialDoesNotInheritTheLegacyJpegEdge() {
        val settings=FinishRecipe(color=ColorLayer(detail=DevelopDetail(clarity=18f,sharpness=22f)))
        for((w,h) in listOf(8288 to 5520,5520 to 8288,8280 to 5520)){
            assertTrue(ExportRaster.beyondJpeg(w,h))
            assertFalse(ExportRaster.beyondRaw(w,h))
            assertNull(JpegStreaming.extendedIssue(w,h,settings,true))
            assertNotNull(JpegStreaming.extendedIssue(w,h,settings,false))
        }
        assertNotNull(JpegStreaming.extendedIssue(12500,8000,settings,true))
        assertNotNull(JpegStreaming.extendedIssue(10000,6501,settings,true))
        assertNotNull(JpegStreaming.extendedIssue(0,5520,settings,true))
    }
    @Test fun earlyJpegParserKeepsPhysicalGeometryAndProgressiveClassification() {
        fun header(w:Int,h:Int,type:Int)=byteArrayOf(
            -1,-40,-1,-32,0,4,7,9,-1,type.toByte(),0,8,8,(h shr 8).toByte(),h.toByte(),
            (w shr 8).toByte(),w.toByte(),3)
        val sequential=ExportRaster.jpegHeader(ByteArrayInputStream(header(12500,8000,0xc0)))
        assertEquals(ExportRaster.JpegHeader(12500,8000,true),sequential)
        val progressive=ExportRaster.jpegHeader(ByteArrayInputStream(header(8000,12500,0xc2)))
        assertEquals(ExportRaster.JpegHeader(8000,12500,false),progressive)
        assertNull(ExportRaster.jpegHeader(ByteArrayInputStream(header(123,456,0xc0).copyOf(12))))
    }
}
