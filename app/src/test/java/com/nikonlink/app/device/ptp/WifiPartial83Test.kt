package com.nikonlink.app.device.ptp

import com.nikonlink.app.shared.common.AppEventLogger
import io.mockk.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class WifiPartial83Test {
    private val log=mockk<AppEventLogger>(relaxed=true)
    private val link=PtpSessionManager(mockk(relaxed=true),log,mockk(relaxed=true),mockk(relaxed=true))
    private fun field(n:String)=PtpSessionManager::class.java.getDeclaredField(n).apply{isAccessible=true}
    @Suppress("UNCHECKED_CAST")
    private val state=field("_sessionState").get(link) as MutableStateFlow<PtpSessionState>
    private fun ack(tx:Int,code:Int=PtpConstants.RESPONSE_OK)=ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).putInt(14)
        .putInt(PtpConstants.PACKET_TYPE_COMMAND_RESPONSE).putShort(code.toShort()).putInt(tx).array()
    private fun data(tx:Int,n:Int)=StartDataPacket(tx,1).toBytes()+EndDataPacket(tx,byteArrayOf(n.toByte())).toBytes()
    private fun connect(out:ByteArrayOutputStream,g:Int,bytes:ByteArray){
        field("commandInput").set(link,ByteArrayInputStream(bytes))
        field("commandOutput").set(link,out)
        field("connectGeneration").setInt(link,g)
        field("isStaSession").setBoolean(link,true)
        state.value=PtpSessionState.CONNECTED
    }
    private fun partial(swap:String?,broken:Boolean=false)=runBlocking {
        val old=ByteArrayOutputStream()
        val fresh=ByteArrayOutputStream()
        val sink=ByteArrayOutputStream()
        val denied=ack(1,PtpConstants.RESPONSE_ACCESS_DENIED)
        val prefix=if(broken)data(1,3) else byteArrayOf()
        connect(old,12,prefix+denied+data(2,42)+ack(2)+data(3,43)+ack(3))
        var moved=false
        every { log.event(any(), *anyVararg()) } answers {
            if(!moved && firstArg<String>()==swap){
                moved=true
                connect(fresh,13,data(2,99)+ack(2))
            }
            Unit
        }
        val ok=link.getPartialObject(300,0,1,sink)!=null
        println("phase=$swap moved=$moved broken=$broken old="+old.size()+" new="+fresh.size()+" bytes="+sink.toByteArray().contentToString()+" ok=$ok")
        assertEquals(swap!=null,moved)
        assertEquals(0,fresh.size())
        if(swap!=null || broken){
            assertFalse(ok)
            assertEquals(if(broken)1 else 0,sink.size())
        } else {
            assertTrue(ok)
            assertArrayEquals(byteArrayOf(42),sink.toByteArray())
            val before=old.size()
            assertNotNull(link.getPartialObject(300,1,1,sink))
            assertArrayEquals(byteArrayOf(42,43),sink.toByteArray())
            assertEquals(38,old.size()-before)
        }
    }
    @Test fun sameSessionFallbackAndSticky()=partial(null)
    @Test fun changedAtDenial()=partial("data_fail")
    @Test fun changedImmediatelyBeforeVendorRead()=partial("partial_ex_switch")
    @Test fun partialDeniedDoesNotAppendRetryToSink()=partial(null,true)
    @Test fun switchDuringFinalFlushCannotAcknowledgeOldHandle()=runBlocking {
        val old=ByteArrayOutputStream()
        val fresh=ByteArrayOutputStream()
        connect(old,12,data(1,42)+ack(1))
        val sink=object : ByteArrayOutputStream(){
            override fun flush(){ connect(fresh,13,data(2,99)+ack(2)) }
        }
        assertNull(link.getPartialObjectEx(300,0,1,sink))
        assertEquals(0,fresh.size())
        assertArrayEquals(byteArrayOf(42),sink.toByteArray())
    }
}
