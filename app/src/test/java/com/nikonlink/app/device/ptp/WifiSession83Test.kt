package com.nikonlink.app.device.ptp

import io.mockk.mockk
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test

/** In-memory transport only. No sockets, pairing data, handset or camera. */
class WifiSession83Test {
    private val link=PtpSessionManager(mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true))
    private fun field(n:String)=PtpSessionManager::class.java.getDeclaredField(n).apply{isAccessible=true}
    @Suppress("UNCHECKED_CAST")
    private val state=field("_sessionState").get(link) as MutableStateFlow<PtpSessionState>
    private fun connect(out:ByteArrayOutputStream,g:Int,ready:Boolean=true,ack:Int=1){
        val bytes=ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).putInt(14)
            .putInt(PtpConstants.PACKET_TYPE_COMMAND_RESPONSE).putShort(PtpConstants.RESPONSE_OK.toShort()).putInt(ack).array()
        field("commandInput").set(link,ByteArrayInputStream(bytes))
        field("commandOutput").set(link,out)
        field("connectGeneration").setInt(link,g)
        state.value=if(ready)PtpSessionState.CONNECTED else PtpSessionState.CONNECTING
    }
    private val payload=byteArrayOf(2,3,4,5)
    private suspend fun request(kind:String)=when(kind){
        "shutter" -> link.sendCommand(PtpConstants.OP_INITIATE_CAPTURE,listOf(0,0)).isOk
        "data-in" -> link.sendCommandWithData(PtpConstants.OP_GET_DEVICE_INFO) is PtpDataResult.Success
        "data-out" -> link.sendCommandWithDataOut(PtpConstants.OP_SET_DEVICE_PROP_VALUE,listOf(0x500D),payload).isOk
        "property" -> link.setDevicePropValue(0x500D,payload)
        else -> error(kind)
    }
    private fun delayed(kind:String,replace:Boolean=true,handshake:Boolean=false)=runBlocking {
        val old=ByteArrayOutputStream()
        val fresh=ByteArrayOutputStream()
        connect(old,12)
        val queue=field("commandMutex").get(link) as Mutex
        queue.lock()
        val pending=async(start=CoroutineStart.UNDISPATCHED){request(kind)}
        check(!pending.isCompleted && old.size()==0)
        if (replace) connect(fresh,if(handshake)12 else 13,!handshake)
        queue.unlock()
        val accepted=withTimeout(4000L){pending.await()}
        println("queue $kind replace=$replace handshaking=$handshake old="+old.size()+" other="+fresh.size()+" accepted=$accepted")
        assertEquals(0,fresh.size())
        assertEquals(!replace,accepted)
        assertEquals(!replace,old.size()>0)
    }
    @Test fun stable()=delayed("shutter",false)
    @Test fun shutterAtHandshake()=delayed("shutter",handshake=true)
    @Test fun shutter()=delayed("shutter")
    @Test fun download()=delayed("data-in")
    @Test fun dataOut()=delayed("data-out")
    @Test fun property()=delayed("property")
    @Test fun propertyOldAck()=runBlocking {
        connect(ByteArrayOutputStream(),12,ack=999)
        assertFalse(request("property"))
    }
    @Test fun replacingStreamBetweenCommandAndPayload()=runBlocking {
        val fresh=ByteArrayOutputStream()
        val old=object:ByteArrayOutputStream(){
            override fun write(bytes: ByteArray,off:Int,len:Int) {
                super.write(bytes,off,len)
                if(size()==len)connect(fresh,13)
            }
        }
        connect(old,12)
        val accepted=request("property")
        println("after header old="+old.size()+" other="+fresh.size()+" accepted=$accepted")
        assertEquals(0,fresh.size())
        assertFalse(accepted)
    }
    @Test fun sameConnectionHandshakeKeepsOpenSession()=runBlocking {
        val sink=ByteArrayOutputStream()
        connect(sink,12,ready=false)
        assertTrue(link.sendCommand(PtpConstants.OP_OPEN_SESSION,listOf(1)).isOk)
        assertTrue(sink.size()>0)
    }
    @Test fun stableDownload()=delayed("data-in",false)
    @Test fun stableDataOut()=delayed("data-out",false)
    @Test fun stableProperty()=delayed("property",false)
    @Test fun readCompletesOnRetiredConnection()=runBlocking {
        val fresh=ByteArrayOutputStream()
        connect(ByteArrayOutputStream(),12)
        val ack=ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).putInt(14)
            .putInt(PtpConstants.PACKET_TYPE_COMMAND_RESPONSE).putShort(PtpConstants.RESPONSE_OK.toShort()).putInt(1).array()
        field("commandInput").set(link, object:ByteArrayInputStream(ack){
            override fun read(bytes:ByteArray,off:Int,len:Int):Int {
                val got=super.read(bytes,off,len)
                if(available()==0)connect(fresh,13)
                return got
            }
        })
        assertFalse(request("shutter"))
        assertEquals(0,fresh.size())
    }
}
