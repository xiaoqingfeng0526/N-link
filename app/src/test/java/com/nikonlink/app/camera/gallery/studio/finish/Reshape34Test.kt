package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.security.MessageDigest

class Reshape34Test {
    private val generous=256L shl 20

    @Test fun preservesLimitsAndOrientation(){
        for(o in -1..12)assertEquals(if(o in 5..8)768 else 192,
            ReshapeJpeg31.rows34(6434,4021,o,generous))
        for((w,h) in listOf(0 to 32,65501 to 500,65500 to 1,20000 to 10000,6434 to 192))
            assertEquals(192,ReshapeJpeg31.rows34(w,h,6,generous))
        for(b in listOf(Long.MIN_VALUE,0L,32L shl 20,48L shl 20))
            assertEquals(192,ReshapeJpeg31.rows34(6434,4021,6,b))
        val least=3L*((12L shl 20)+(256L shl 10)+4L*6434*192)
        assertEquals(192,ReshapeJpeg31.rows34(6434,4021,6,least-1))
        assertEquals(384,ReshapeJpeg31.rows34(6434,4021,6,least))
    }

    @Test fun allocationCapsEvenAtExtremeAspectRatios() {
        for(w in listOf(32,2048,4021,6434,8256,9999,12000,24000,65500)){
            val h=minOf(65500,100000000/w)
            var last=192
            for(m in 0L..160L) {
                val spare=m shl 20
                val rows=ReshapeJpeg31.rows34(w,h,8,spare)
                assertTrue(rows in last..768 && rows%192==0)
                val increase=12L*w*(rows-192)
                assertTrue(increase<=48L shl 20)
                if(rows>192)assertTrue(increase+3L*((12L shl 20)+(256L shl 10))<=spare)
                last=rows
            }
        }
    }

    @Test fun hashIndependentOfReadBoundariesAndOffsets() {
        val data=IntArray(540007){(it xor 177)*3599}
        val sha=MessageDigest.getInstance("SHA-256")
        val expected=ByteBuffer.allocate(data.size*4)
        data.forEach{expected.putInt(it)}
        val digest=sha.digest(expected.array()).joinToString(""){"%02x".format(it.toInt() and 255)}
        for(n in listOf(123,6434*64,6434*96,data.size)){
            val p=ReshapeJpeg31.Probe34(true)
            for(i in data.indices step n)p.update(data,i,minOf(n,data.size-i))
            assertEquals(digest,p.finish())
        }
    }
}
