package com.nikonlink.app.camera.gallery.studio.finish
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ReadOnlyBufferException
import org.junit.Assert.*
import org.junit.Test
class Raw18DirectBandTest {
    private fun native(n:Int)=ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
    @Test fun oddTailAndNonzeroSourcePositionStayExact(){
        val data=native(4*58+32)
        val w=29;val h=2
        for(i in 0 until 58)data.putInt(16+4*i,0xff000000.toInt() or (i*162377 and 0xffffff))
        data.position(16);data.limit(16+4*58)
        val src=Raw12PrefixBand18.fromOwnedNativeArgb(w,h,data)
        val tail=src.chunk(29,29)
        val left=src.chunk(0,29)
        assertTrue(tail.isDirect&&tail.isReadOnly)
        assertTrue(left.isDirect&&left.isReadOnly)
        for(i in 0..28){
            assertEquals(data.getInt(16+4*i),left.getInt(i*4))
            assertEquals(data.getInt(16+4*(i+29)),tail.getInt(i*4))
        }
        assertEquals(16,data.position())
        assertEquals(29*4,tail.remaining())
        try{tail.putInt(0,0);fail("read-only violated")}catch(_:ReadOnlyBufferException){}
    }
    @Test fun wrongOrderHeapTrailingBytesAndBadSlicesReject(){
        val o=if(ByteOrder.nativeOrder()==ByteOrder.BIG_ENDIAN)ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val good=Raw12PrefixBand18.fromOwnedNativeArgb(2,1,native(8))
        val bad=listOf<()->Unit>(
            {Raw12PrefixBand18.fromOwnedNativeArgb(2,1,native(8).order(o))},
            {Raw12PrefixBand18.fromOwnedNativeArgb(2,1,ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()))},
            {Raw12PrefixBand18.fromOwnedNativeArgb(2,1,native(9))},
            {Raw12PrefixBand18.fromOwnedNativeArgb(2,129,native(8))},
            {good.chunk(-1,1)},{good.chunk(1,2)},{good.chunk(0,0)}
        )
        for(t in bad)try{t();fail("ineligible") }catch(_:IllegalArgumentException){}
    }
}
