package com.nikonlink.app.device.ptp

import io.mockk.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test

class WifiOuter83Test {
    private val flags=mockk<com.nikonlink.app.device.connect.ConnFlags>(relaxed=true){
        every { isEnabled(com.nikonlink.app.device.connect.ConnFlags.TRANSFER_THUMB_YIELD) } returns true
    }
    private val link=PtpSessionManager(mockk(relaxed=true),mockk(relaxed=true),flags,mockk(relaxed=true))
    private fun field(n:String)=PtpSessionManager::class.java.getDeclaredField(n).apply{isAccessible=true}
    @Suppress("UNCHECKED_CAST")
    private val state=field("_sessionState").get(link) as MutableStateFlow<PtpSessionState>
    private fun ack(tx:Int)=ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).putInt(14)
        .putInt(PtpConstants.PACKET_TYPE_COMMAND_RESPONSE).putShort(PtpConstants.RESPONSE_OK.toShort()).putInt(tx).array()
    private fun connect(out:ByteArrayOutputStream,g:Int,bytes:ByteArray){
        field("commandInput").set(link,ByteArrayInputStream(bytes))
        field("commandOutput").set(link,out)
        field("connectGeneration").setInt(link,g)
        state.value=PtpSessionState.CONNECTED
    }
    private fun thumb(large:Boolean,replace:Boolean)=runBlocking {
        val old=ByteArrayOutputStream()
        val fresh=ByteArrayOutputStream()
        connect(old,12,ack(1))
        val lane=field("thumbLane").get(link) as Mutex
        lane.lock()
        val pending=async(start=CoroutineStart.UNDISPATCHED){
            if(large) link.getLargeThumbnail(9) else link.getThumbnail(9)
        }
        check(!pending.isCompleted && old.size()==0)
        if(replace) connect(fresh,13,ack(1))
        lane.unlock()
        val accepted=withTimeout(4000L){pending.await()!=null}
        println("thumb large=$large replace=$replace old="+old.size()+" new="+fresh.size()+" accepted=$accepted")
        assertEquals(0,fresh.size())
        assertEquals(!replace,accepted)
        assertEquals(!replace,old.size()>0)
    }
    @Test fun oldThumbnail()=thumb(false,true)
    @Test fun oldLargeThumbnail()=thumb(true,true)
    @Test fun sameThumbnail()=thumb(false,false)

    @Test fun registrationBoundToOneConnection()=runBlocking {
        suspend fun run(swap:Boolean){
            val old=ByteArrayOutputStream()
            val fresh=ByteArrayOutputStream()
            val owner=WifiOuter83Test()
            owner.connect(old,12,owner.ack(1)+owner.ack(2))
            var n=0
            val result=owner.link.registerHost { _ ->
                if(++n==2 && swap)owner.connect(fresh,13,owner.ack(2))
            }
            println("host swap=$swap old="+old.size()+" new="+fresh.size()+" success="+(result===HostRegistrationResult.Success))
            assertTrue(old.size()>0)
            assertEquals(0,fresh.size())
            assertEquals(!swap,result===HostRegistrationResult.Success)
        }
        val a=async{run(false)}
        val b=async{run(true)}
        a.await(); b.await()
    }
}
