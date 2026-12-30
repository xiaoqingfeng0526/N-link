package com.nikonlink.app.camera.gallery.studio.finish
import org.junit.Assert.*
import org.junit.Test
import java.nio.IntBuffer

class AesGuard79Test {
    @Test fun disabledByDefaultOrConflict(){
        assertNull(AesGuard79.request{false})
        assertNull(AesGuard79.request{true})
        assertNull(AesGuard79.request{it!="aes79-reference"})
        assertEquals(2,AesGuard79.request{it.endsWith("-shadow")}!!.mode)
        assertFalse(AesGuard79.enabled(1,false){error("should not probe")})
        assertFalse(AesGuard79.enabled(3,true){error("should not probe")})
    }
    @Test fun requireVersion(){
        assertFalse(AesGuard79.enabled(2,false){throw UnsatisfiedLinkError()})
        assertFalse(AesGuard79.enabled(3,false){78})
        assertTrue(AesGuard79.enabled(2,false){79})
    }
    @Test fun onlyValidMasks(){
        for(c in 0..255) assertEquals(c in 9..15, AesGuard79.isCandidate((c shl 24) or 123))
    }
    @Test fun fingerprintDistinguishesIndexColorAndOrigin(){
        fun digest(col:Int=3,idx:Int=1,origin:Int=20):String{
            val a=AesGuard79(2)
            a.observeBatch(IntBuffer.wrap(intArrayOf(idx)),1,origin,4,3,IntBuffer.wrap(intArrayOf(0x0bff0000)),1,0,false)
            a.observeBand(intArrayOf(8,col,9),1,1)
            return a.summary()
        }
        assertTrue(digest().contains("channels=2"))
        assertEquals(digest(),digest())
        assertNotEquals(digest(),digest(col=4))
        assertNotEquals(digest(),digest(idx=0))
        assertNotEquals(digest(),digest(origin=21))
    }
    @Test fun identicalCoordinatesSurviveArbitraryRowsAndNativeCapacity(){
        val a=AesGuard79(1)
        val b=AesGuard79(2)
        val n=8192
        val indexes=IntArray(n){it}
        a.observeBatch(IntBuffer.wrap(indexes),n,33,71,256,null,0,0,false)
        b.observeBatch(IntBuffer.wrap(indexes),17*256,33,71,256,null,0,0,false)
        b.observeBatch(IntBuffer.wrap(indexes),15*256,33,88,256,null,0,0,false)
        val original=a.summary()
        val split=b.summary()
        assertNotEquals(original.substringAfter(" partition=").substringBefore(" order="),
            split.substringAfter(" partition=").substringBefore(" order="))
        assertEquals(original.substringAfter(" order="),split.substringAfter(" order="))
    }
    @Test fun differentPixelAtSameRiskCountStillFails(){
        fun stamp(k:Int):String {
            val a=AesGuard79(1)
            a.observeBatch(IntBuffer.wrap(intArrayOf(0,k,9)),3,9,20,4,null,0,0,false)
            return a.summary().substringAfter(" order=").substringBefore(" pixels=")
        }
        assertNotEquals(stamp(4),stamp(5))
    }
    @Test fun bandsAndTailMatchContiguous(){
        val data=IntArray(17911){it}
        val a=AesGuard79(1)
        val b=AesGuard79(2)
        a.observeBand(data,0,data.size)
        b.observeBand(data,0,7000)
        b.observeBand(data,7000,data.size-7000)
        assertEquals(a.summary().substringAfter(" pixels="),b.summary().substringAfter(" pixels="))
    }
}
