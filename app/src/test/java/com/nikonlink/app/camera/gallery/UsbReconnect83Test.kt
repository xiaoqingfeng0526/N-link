package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11
import com.nikonlink.app.device.ptp.PtpConstants
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class UsbReconnect83Test {
    private class Fixture {
        var now=1_750_000_000_000L
        var body:String?="A"
        var generation=0
        var event=0L
        val records=mutableListOf<Int>()
        val helper=UsbReconnect83 { now }
        val photos=linkedMapOf<Int,CameraFile>()
        fun add(id:Int,size:Long=234L) {
            photos[id]=CameraFile(id,"DSC_$id.JPG",size,0x3801,1,CameraFileFormat.JPEG,now)
        }
        fun connect():Session {
            generation++
            helper.connection(1,true,true)
            return Session(generation)
        }
        inner class Session(private val id:Int):CaptureReadPort {
            override val wire=IntakeWire(IntakeChannel.USB,id)
            var broken=false
            var reads=0
            private fun encode(items:Collection<Int>):ByteArray {
                val b=ByteBuffer.allocate(4+4*items.size).order(ByteOrder.LITTLE_ENDIAN)
                b.putInt(items.size);items.forEach{b.putInt(it)}
                return b.array()
            }
            override suspend fun storages()=encode(listOf(1))
            override suspend fun objects(storage:Int)=if(broken)byteArrayOf(0) else encode(photos.keys)
            override suspend fun photo(handle:Int):CameraFile? {reads++; return photos[handle]}
            val obs=helper.open(wire,this,{body?.let{UsbBody47(id,it)}},{event},{id==generation})
            val monitor=UsbIntakeMonitor(wire,obs,{now},{
                UsbChoice45(null,CameraIntakeChoice11(null,AutoDelivery11.LEGACY,AutoOutput.Mode.JPEG,"DCIM"))
            },{id==generation},obs::photo,{obs.notice(it)}){ files,_,valid->
                if(valid())records+=files.map{it.handle}
            }
            suspend fun scan():String? {now+=1700;return obs.finish(monitor.scan())}
            fun hint(n:Int)=monitor.signal(PtpConstants.EVENT_OBJECT_ADDED,listOf(n))
        }
    }

    @Test fun oldTwoDisconnectedThreeReconnectedFourOnlyNewEventsDeliver()=runBlocking {
        val f=Fixture()
        assertNull(f.helper.connection(1,true,false))
        f.add(1)
        val first=f.connect()
        assertNull(first.scan())
        f.add(2); first.hint(2);first.scan();first.scan()
        assertEquals(listOf(2),f.records)
        val lost=f.helper.connection(1,true,false)!!
        assertTrue(lost.contains("中断") && lost.contains("图库") && lost.contains("相机卡"))
        assertEquals(lost,f.helper.connection(1,true,false))
        f.add(3)
        val second=f.connect()
        second.hint(3)
        second.broken=true;assertEquals(lost,second.scan())
        second.broken=false
        val ready=second.scan()!!
        assertTrue(ready.contains("已重连") && ready.contains("至") && ready.contains("选择下载"))
        assertFalse(ready.contains("目录多")) // only one matching witness
        assertFalse(first.hint(3))
        assertEquals(ready,first.obs.notice("stale"))
        assertEquals(ready,second.scan())
        f.add(4);second.hint(4);second.scan();second.scan()
        assertEquals(listOf(2,4),f.records)
        assertEquals(ready,second.obs.message())
        assertTrue(second.obs.notice("另一个警告")!!.contains(ready))
        assertNull(f.helper.connection(2,false,false))
        assertNull(f.helper.connection(3,true,true))
    }
    @Test fun sameNamedOtherCardOrBodyNeverGrantsAnImport()=runBlocking {
        for(kind in listOf("different-body","unknown","different-card","identical","large")) {
            val f=Fixture()
            f.add(1);f.add(2)
            val old=f.connect();assertNull(old.scan())
            val first=f.photos.getValue(2)
            // Preserve both old endpoints, place new item between them.
            f.photos.remove(2); f.add(3);f.photos[2]=first
            when(kind) {
                "different-body"->f.body="other"
                "unknown"->f.body=null
                "different-card"->f.add(2,size=467)
                "large"-> {f.photos.remove(2);for(i in 4..40)f.add(i); f.photos[2]=first}
            }
            val next=f.connect() // conflated state, no intermediate disconnect callback
            next.hint(3)
            val msg=next.scan()!!
            assertEquals(kind=="identical",msg.contains("目录多 1 个条目"))
            assertTrue(msg.contains("相机卡"))
            assertTrue(f.records.isEmpty())
            assertEquals(2,next.reads) // monitor's two seeds only
        }
    }
    @Test fun initialRetryAndRepeatedCollectionAreNotReconnects()=runBlocking {
        val f=Fixture();val a=f.connect()
        a.broken=true;assertNull(a.scan())
        a.broken=false;assertNull(a.scan())
        assertNull(f.helper.connection(1,true,true))
        assertNull(f.Session(1).scan())
        assertNull(f.helper.connection(2,true,false))
    }
}
