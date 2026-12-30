package com.nikonlink.app.camera.gallery
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.device.ptp.PtpConstants
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class Watch189Test {
    private class Sim: CaptureReadPort {
        override var wire:IntakeWire?=IntakeWire(IntakeChannel.USB,1)
        val files=linkedMapOf<Int,CameraFile>()
        var now=900L
        val posted=mutableListOf<CameraFile>()
        var flip:Int?=null
        val hints=mutableListOf<String>()
        val choice=UsbChoice45(1,CameraIntakeChoice11(FinishRecipe(),AutoDelivery11.LEGACY,
            AutoOutput.Mode.NEF,"dcim"))
        fun f(id:Int,p:String?="123:20241212T120000.100")=CameraFile(id,"DSC_0001.NEF",16384,
            0xb103,1,CameraFileFormat.RAW,1734004800000L,captureProof158=p)
        fun enc(ids:Collection<Int>):ByteArray {
            val b=ByteBuffer.allocate(4+ids.size*4).order(ByteOrder.LITTLE_ENDIAN).putInt(ids.size)
            ids.forEach{b.putInt(it)}
            return b.array()
        }
        override suspend fun storages()=enc(listOf(1))
        override suspend fun objects(storage:Int)=enc(files.keys)
        override suspend fun photo(handle:Int)=files[handle]
        val mon=UsbIntakeMonitor(wire!!,this,{now},{choice},{true},
            witnessRead={ if(it==flip)wire=IntakeWire(IntakeChannel.USB,2);photo(it)},
            notice={hints+=it}){items,_,valid->if(valid())posted+=items}
        suspend fun scan(){now+=500;mon.scan()}
        fun signal(id:Int=42,code:Int=PtpConstants.EVENT_OBJECT_ADDED){mon.signal(code,listOf(id))}
        suspend fun initial(prior:String?="123:20241212T120000.100"){
            files[42]=f(42,prior)
            files[19]=f(19)
            scan()
            assertTrue(posted.isEmpty())
        }
    }
    @Test fun newerSameSecondStrongProofRetainsOneShot()=runBlocking {
        val c=Sim();c.initial()
        c.files[42]=c.f(42,"123:20241212T120000.101")
        repeat(4){c.signal();c.scan()}
        println("WATCH189 newer="+c.posted.size)
        assertEquals(listOf(42),c.posted.map{it.handle})
    }
    @Test fun missingOrOlderOrUnwitnessedDoesNotReopen()=runBlocking {
        for(case in listOf("same","older","missing","date","folder","precision","slot","noevent","sdram","card","anchor","wire","expired")){
            val c=Sim()
            c.initial()
            var p:String?="123:20241212T120000.101"
            when(case){
                "same"->p="123:20241212T120000.100"
                "older"->p="123:20241212T120000.099"
                "missing"->p=null
                "date"->p="123:20241212T120001.101"
                "folder"->p="127:20241212T120000.101"
                "precision"->p="123:20241212T120000.11"
                "slot"->c.files.remove(19)
                "wire"->c.flip=19
                "card"->c.files[19]=c.f(19,"123:20241212T120000.102")
                "anchor"->c.files[19]=c.f(19,null)
            }
            c.files[42]=c.f(42,p)
            if(case!="noevent")c.signal(code=if(case=="sdram")PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM else PtpConstants.EVENT_OBJECT_ADDED)
            if(case=="expired")c.now+=31000
            repeat(6){c.scan()}
            assertTrue(case,c.posted.isEmpty())
        }
    }
    @Test fun changedSubsecondOnIndependentAnchorInvalidatesFreshAndMixedArrival()=runBlocking{
        for(mixed in listOf(false,true)){
            val c=Sim();c.initial()
            if(mixed)c.files.remove(42)
            c.files[19]=c.f(19,"123:20241212T120000.103")
            c.files[44]=c.f(44)
            c.signal(44)
            repeat(4){c.scan()}
            println("ANCHOR189 mixed=$mixed wrong="+c.posted.size)
            assertTrue(c.posted.isEmpty())
        }
    }
}
