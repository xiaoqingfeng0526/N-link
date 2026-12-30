package com.nikonlink.app.camera.liveview.video

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class CodecBytePumpTest {
    @Test fun fifoWithPoolBoundAndNoEndBeforeBytes() {
        val payload = ByteArray(CodecBytePump.BLOCK * 12 + 7) { (it * 31 + it / 251).toByte() }
        CodecBytePump({ ByteArrayInputStream(payload) }).use { r ->
            val out = java.io.ByteArrayOutputStream()
            var sawEnd=false
            repeat(1000) {
                if(!sawEnd) sawEnd=r.pull(20){data,n->out.write(data,0,n)}==CodecBytePump.Pull.END
            }
            assertTrue(sawEnd)
            assertArrayEquals(payload,out.toByteArray())
            assertTrue(r.peakQueued in 1..CodecBytePump.SLOTS)
        }
    }

    @Test fun blockedSourceLeavesDrainOpportunityAndOwnerWaitsForActualRelease() {
        val entering=CountDownLatch(1)
        val released=CountDownLatch(1)
        val exit=CountDownLatch(1)
        val closes=AtomicInteger()
        val src=object:InputStream(){
            override fun read():Int=throw AssertionError()
            override fun read(b:ByteArray):Int {
                entering.countDown()
                try {
                    var done=false
                    while(!done) try { done=released.await(1,TimeUnit.SECONDS) } catch (_:InterruptedException){}
                    return -1
                }finally{exit.countDown()}
            }
            override fun close(){closes.incrementAndGet();released.countDown()}
        }
        CodecBytePump({src}).use { r ->
            assertTrue(entering.await(1,TimeUnit.SECONDS))
            assertEquals(CodecBytePump.Pull.IDLE,r.pull(4){_,_->fail("no bytes")})
            assertEquals(1L,exit.count)
        }
        assertEquals(0L,exit.count)
        assertEquals(1,closes.get())
    }

    @Test fun readerFailureFollowsPreviouslyQueuedData() {
        var call=0
        val err=IOException("controlled source failure")
        val src=object:InputStream(){
            override fun read():Int=throw AssertionError()
            override fun read(b:ByteArray):Int {
                if(call++!=0)throw err
                b[0]=83;return 1
            }
        }
        CodecBytePump({src}).use { r ->
            var actual=0;var end:Exception?=null
            repeat(100) {
                if(end==null)try{
                    r.pull(10){b,n->assertEquals(1,n);actual=b[0].toInt()}
                }catch(ex:Exception){end=ex}
            }
            assertEquals(83,actual)
            assertSame(err,end)
        }
    }
}
