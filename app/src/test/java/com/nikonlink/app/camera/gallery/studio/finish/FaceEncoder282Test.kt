package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException
import kotlin.math.*

class FaceEncoder282Test {
    private val canonical = doubleArrayOf(38.2946,51.6963,73.5318,51.5014,56.0252,71.7366,41.5493,92.3655,70.7299,92.2041)

    @Test fun fivePointsRecoverRotatedScaledPhotoCoordinates() {
        val points = DoubleArray(10)
        for (i in 0..8 step 2) {
            points[i] = 1.7*canonical[i] - 0.5*canonical[i+1] + 30
            points[i+1] = 0.5*canonical[i] + 1.7*canonical[i+1] + 10
        }
        val m = requireNotNull(FaceEncoder282.align(points,240,256))
        assertEquals(30.0,m.x(0,0),1e-8)
        assertEquals(10.0,m.y(0,0),1e-8)
        assertEquals(163.0,m.x(90,40),1e-8)
        assertEquals(123.0,m.y(90,40),1e-8)
        val box = FaceEncoder282.region(points,240,256)
        assertTrue(box.left >= 0 && box.top >= 0 && box.right <= 240 && box.bottom <= 256)
    }

    @Test fun badPoseAndInvalidGeometryHaveNoVector() {
        assertNull(FaceEncoder282.align(canonical.copyOf(9),112,112))
        assertNull(FaceEncoder282.align(DoubleArray(10) { canonical[it]*0.1 },112,112))
        for (x in listOf(Double.NaN, -1.0, 200.0))
            assertNull(FaceEncoder282.align(canonical.clone().also { it[6] = x },112,112))
        assertNull(FaceEncoder282.align(canonical.clone().also { it[5] = 30.0 },112,112))
        assertNull(FaceEncoder282.align(canonical.clone().also { it[8] = 32.0 },112,112))
        assertNull(FaceEncoder282.align(canonical.clone().also { it[0] = 77.0 },112,112))
    }

    @Test fun alignedChipUsesRgbPlanesOpaqueCodeValuesAndZeroBorder() {
        val pixels = intArrayOf(0xffcc8822.toInt(),0xff123456.toInt(),0xff0000ff.toInt(),0xff00ff00.toInt())
        val m = requireNotNull(FaceEncoder282.align(canonical,112,112))
        val rgb = FaceEncoder282.sample(m,pixels,2,2){}
        val n = 112*112
        assertEquals(n*3,rgb.size)
        assertEquals(204f,rgb[0],0f);assertEquals(136f,rgb[n],0f);assertEquals(34f,rgb[n*2],0f)
        assertEquals(255f,rgb[n*2+112],0f);assertEquals(255f,rgb[n+113],0f)
        assertEquals(0f,rgb[2],0f);assertEquals(0f,rgb[n*3-1],0f)
        val between = FaceEncoder282.sample(FaceEncoder282.Warp(1.0,0.0,.5,0.0),pixels,2,2){}
        assertEquals(111f,between[0],0f)
        assertThrows(CancellationException::class.java) {
            FaceEncoder282.sample(m,pixels,2,2){throw CancellationException()}
        }
    }

    @Test fun normalizesOnlyFiniteNonzeroSfaceOutputs() {
        val v = FloatArray(128).also { it[0] = 3f; it[1] = -4f }
        assertSame(v,FaceEncoder282.normalize(v))
        assertEquals(.6f,v[0],1e-6f);assertEquals(-.8f,v[1],1e-6f)
        assertThrows(IllegalArgumentException::class.java){FaceEncoder282.normalize(FloatArray(64))}
        assertThrows(IllegalStateException::class.java){FaceEncoder282.normalize(FloatArray(128))}
        assertThrows(IllegalStateException::class.java){FaceEncoder282.normalize(FloatArray(128){Float.NaN})}
        assertThrows(IllegalStateException::class.java){FaceEncoder282.normalize(FloatArray(128){Float.POSITIVE_INFINITY})}
    }
}
