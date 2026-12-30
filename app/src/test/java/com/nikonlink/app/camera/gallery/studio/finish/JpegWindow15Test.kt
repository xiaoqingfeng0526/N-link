package com.nikonlink.app.camera.gallery.studio.finish

import java.io.BufferedInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JpegWindow15Test {
    private fun sample(y: Int, cb: Int = 0x11, cr: Int = 0x11): ByteArray {
        val data = intArrayOf(255,216,255,225,0,7,1,2,3,4,5,255,192,0,17,
            8,0,29,0,43,3,1,y,0,2,cb,1,3,cr,1,255,218)
        return ByteArray(data.size) { data[it].toByte() }
    }

    @Test fun cutAxisHasNoChromaInterpolationAcrossRequestedEdges() {
        for (exif in 1..8) {
            fun allowed(bytes: ByteArray) = WindowPlan15.safeAxis(bytes.inputStream(), exif)
            assertTrue(allowed(sample(0x11)))
            assertFalse(allowed(sample(0x22)))
            assertEquals(exif <= 4, allowed(sample(0x21)))
            assertEquals(exif >= 5, allowed(sample(0x12)))
            assertFalse(allowed(sample(0x11, 0x11, 0)))
        }
    }

    @Test fun invalidOrLongHeadersFailClosedAndRemainRewindable() {
        val valid = sample(0x11)
        for (size in 0..valid.size - 3)
            assertFalse(WindowPlan15.safeAxis(valid.copyOf(size).inputStream(), 6))
        val oversized = byteArrayOf(-1, -40) + ByteArray(WindowPlan15.HEADER_LIMIT + 30) { -1 }
        for (bytes in listOf(oversized, valid)) {
            val stream = BufferedInputStream(bytes.inputStream())
            stream.mark(WindowPlan15.HEADER_LIMIT + 1)
            assertEquals(bytes === valid, WindowPlan15.safeAxis(stream, 1))
            stream.reset()
            assertArrayEquals(bytes, stream.readBytes())
        }
    }

    @Test fun refusalUnderPressureAndBoundedOnWideRotatedSources() {
        assertNull(WindowPlan15.plan(12500,8000,96,12L shl 20))
        assertNull(WindowPlan15.plan(65500,1240,128,24L shl 20))
        assertNull(WindowPlan15.plan(6400,96,96,Long.MAX_VALUE))
        for ((width,height) in listOf(6000 to 4000, 8256 to 5504, 10000 to 10000,
            12500 to 8000, 8000 to 12500, 6434 to 4021)) {
            for (n in listOf(24,48,64,96,128)) {
                val p=checkNotNull(WindowPlan15.plan(width,height,n,96L shl 20))
                assertTrue(p.reserve <= (17L shl 20))
                assertTrue(p.end(0,n,height) >= n*2)
                var top=0
                while (top<height) {
                    val end=p.end(top,minOf(height,top+n),height)
                    assertTrue(end in top+1..height)
                    assertTrue(4L*width*(end-top) <= p.reserve)
                    assertTrue(end==height || (end-top)%n==0)
                    top=end
                }
            }
        }
    }

    @Test fun nestedBandEqualsDirectRawRectangleForEveryOrientationAndTail() {
        val rawW=4021
        val rawH=6434
        for (orientation in 1..8) {
            val height=if (orientation in 5..8) rawW else rawH
            for (start in listOf(0,7,311,height-251)) {
                val end=minOf(start+481,height)
                val outer=JpegStreaming.sourceRows(rawW,rawH,start,end,orientation)
                for (top in start until end step 96) {
                    val bottom=minOf(top+96,end)
                    val child=JpegStreaming.sourceRows(outer[2]-outer[0],outer[3]-outer[1],top-start,bottom-start,orientation)
                    val absolute=IntArray(4){i->child[i]+outer[i%2]}
                    assertArrayEquals(JpegStreaming.sourceRows(rawW,rawH,top,bottom,orientation),absolute)
                }
            }
        }
    }
}
