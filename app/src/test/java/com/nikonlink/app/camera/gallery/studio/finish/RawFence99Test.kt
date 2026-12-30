package com.nikonlink.app.camera.gallery.studio.finish

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class RawFence99Test {
    private fun direct(n:Int=RawFence99.STORAGE_BYTES)=ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
    @Test fun bounded(){
        assertEquals(0,RawFence99.tail(8280,31,65,false))
        assertEquals(0,RawFence99.tail(8280,31,0,true))
        assertEquals(0,RawFence99.tail(8280,1,65,true))
        assertEquals(0,RawFence99.tail(8280,31,1,true))
        assertEquals(9,RawFence99.tail(8280,31,65,true))
        assertEquals(7,RawFence99.tail(8280,8,7,true))
        for(w in listOf(1,257,8280,8288,65536))for(rows in 1..128){
            val n=RawFence99.tail(w,rows,64,true)
            assertTrue(n in 0..minOf(rows,64))
            assertTrue(n*w<=RawFence99.MAX_PIXELS)
        }
    }
    @Test fun immutableSnapshotAndOwnership(){
        val w=8280
        val owner=RawFence99(w,96,direct())
        val input=direct(w*31*4).asIntBuffer()
        for(i in 0 until w*31)input.put(i,0xff17980b.toInt() xor i)
        input.position(10)
        owner.keep(input,7,31,9)
        assertTrue(owner.pending)
        assertEquals(10,input.position())
        assertTrue(runCatching {owner.keep(input,7,31,9)}.isFailure)
        for(i in 0 until w*31)input.put(i,0)
        assertTrue(runCatching {owner.drain(37){_,_,_,_->0L}}.isFailure)
        assertEquals(791L,owner.drain(38){bytes,words,start,height->
            assertTrue(bytes.isDirect)
            assertEquals(29,start)
            assertEquals(9,height)
            val b=bytes.asIntBuffer()
            for(i in 0 until w*9){
                val expected=0xff17980b.toInt() xor (22*w+i)
                assertEquals(expected,words[i])
                assertEquals(expected,b[i])
            }
            791L
        })
        assertEquals(9L*w,owner.lastPixels)
        assertFalse(owner.pending)
        assertTrue(runCatching {owner.drain(38){_,_,_,_->0L}}.isFailure)
    }
    @Test fun rejectInvalidAndOverBudget(){
        assertTrue(runCatching{RawFence99(8280,96,direct(31))}.isFailure)
        assertTrue(runCatching{RawFence99(8280,96,ByteBuffer.allocate(RawFence99.STORAGE_BYTES))}.isFailure)
        assertTrue(runCatching{RawFence99(8280,96,direct().asReadOnlyBuffer())}.isFailure)
        assertTrue(runCatching{RawFence99(8280,Int.MAX_VALUE,direct())}.isFailure)
        val owner=RawFence99(8280,96,direct())
        val input=direct(4*8280*11).asIntBuffer()
        assertTrue(runCatching{owner.keep(input,85,11,5)}.isFailure)
        assertTrue(runCatching{owner.keep(input,1,11,11)}.isFailure)
        assertTrue(runCatching{owner.keep(input,1,12,4)}.isFailure)
        assertFalse(owner.pending)
    }
    @Test fun cancelledBandAndRetry(){
        val storage=direct()
        val original=direct().asIntBuffer()
        original.put(0,123)
        val owner=RawFence99(1024,48,storage)
        owner.keep(original,0,16,16)
        assertTrue(runCatching{owner.drain(16){_,_,_,_->throw CancellationException()}}.exceptionOrNull() is CancellationException)
        val next=RawFence99(1024,48,storage)
        assertFalse(next.pending)
        original.put(0,456)
        next.keep(original,0,16,16)
        assertEquals(0L,next.drain(16){_,words,_,_->assertEquals(456,words[0]);0L})
        next.keep(original,16,16,16)
        assertTrue(runCatching{next.drain(32){_,_,_,_->16385L}}.isFailure)
    }
}
