package com.nikonlink.app.camera.liveview.video

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class MonitorWireTest {
    private val sync=byteArrayOf(0,0,0,1,0x67,42,0,0,1,0x68,4,0,0,1,0x65,11)
    private val p=byteArrayOf(0,0,0,1,0x41,2)
    private fun packet(seq:Int,time:Int,a:ByteArray,off:Int=0,len:Int=a.size,flag:Int=0,epoch:Int=1):ByteArray=
        ByteBuffer.allocate(36+len).order(ByteOrder.LITTLE_ENDIAN).apply {
            intArrayOf(0x31564c4e,9,epoch,seq,time,a.size,off,len,flag).forEach{putInt(it)}
            put(a,off,len)
        }.array()
    @Test fun arbitraryShortReadsCoalescingAndLowTimestampWrap(){
        val pts=mutableListOf<Long>();val stored=mutableListOf<ByteArray>()
        val parser=Nlv1(9,1,65536){b,n,t,_->stored+=b.copyOf(n);pts+=t;true}
        val all=packet(1,-2,sync,0,4,1)+packet(1,-2,sync,4,sync.size-4,1)+packet(2,9,p)
        all.forEach { parser.feed(byteArrayOf(it)) };parser.finish()
        assertEquals(listOf(4294967294L,4294967305L),pts)
        assertArrayEquals(sync,stored[0]);assertArrayEquals(p,stored[1])
    }
    @Test fun gapsRejectedOfferAndFalseIdrRequireNewValidSync(){
        var count=0
        val parser=Nlv1(9,1,65536){_,_,_,_->++count!=1}
        parser.feed(packet(1,32,sync,flag=1)+packet(2,33,p)+packet(4,34,p,flag=1)+packet(5,35,p)+packet(6,36,sync,flag=1))
        parser.finish()
        assertEquals(2,count);assertEquals(1,parser.droppedMissing)
        assertEquals(4,parser.dropped);assertEquals(1,parser.damaged)
    }
    @Test fun wrongGenerationAndIncompleteTransportReject(){
        assertThrows(IOException::class.java){ Nlv1(9,1,65536){_,_,_,_->true}.feed(packet(1,32,sync,flag=1,epoch=2)) }
        val n=Nlv1(9,1,65536){_,_,_,_->true}
        n.feed(packet(1,32,sync,flag=1).dropLast(1).toByteArray())
        assertThrows(IOException::class.java){n.finish()}
    }
    @Test fun yuvOddCropStridesAndBounds(){
        val c=MonitorColor(MonitorTransfer.HLG,MonitorPrimaries.BT2020,MonitorMatrix.BT2020_NCL,MonitorRange.LIMITED)
        val s=YuvSpec(13,7,YuvFormat.P010,Plane(7,36,2),Plane(270,40,4),VisibleCrop(1,1,11,5),430,c)
        assertEquals(11,s.crop.width)
        assertThrows(IllegalArgumentException::class.java){
            s.copy(uv=Plane(40,40,4))
        }
        assertThrows(IllegalArgumentException::class.java){s.copy(y=Plane(Int.MAX_VALUE-1,36,2))}
        assertThrows(IllegalArgumentException::class.java){s.copy(y=Plane(7,20,2))}
    }
}

