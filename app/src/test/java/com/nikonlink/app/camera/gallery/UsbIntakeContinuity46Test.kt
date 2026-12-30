package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11
import com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe
import com.nikonlink.app.device.ptp.PtpConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class UsbIntakeContinuity46Test {
    private class Camera : CaptureReadPort {
        override var wire:IntakeWire?=IntakeWire(IntakeChannel.USB,1)
        var on=true
        var now=1L
        var cards=linkedMapOf(1 to mutableListOf<Int>())
        val files=mutableMapOf<Int,CameraFile>()
        val reads=mutableListOf<Int>()
        val witnesses=mutableListOf<Int>()
        val notices=mutableListOf<String>()
        var failAnchor=false
        var onWitness:()->Unit={}
        val jpgChoice=UsbChoice45(null,CameraIntakeChoice11(null,AutoDelivery11.LEGACY,AutoOutput.Mode.BOTH,"DCIM"))
        val received=mutableListOf<CameraIntakeBatch>()
        val choices=mutableListOf<UsbChoice45>()
        var failCard:Int?=null
        var cancelRead=false
        var beforePhoto:(Int)->Unit={}
        var beforeCommit:()->Unit={}
        var selection=UsbChoice45(1,CameraIntakeChoice11(FinishRecipe(),AutoDelivery11.BOTH,AutoOutput.Mode.BOTH,"DCIM"))
        val monitor=UsbIntakeMonitor(requireNotNull(wire),this,{now},{selection},{on},witnessRead={
            witnesses+=it
            onWitness()
            if(failAnchor)null else files[it]
        },notice={notices+=it}){batch,choice,valid->
            beforeCommit()
            if(valid()) {
                choices+=choice
                received+=planCameraIntake(CameraIntakeOrigin.CAPTURE,batch,true,choice.generation!=null,
                    choice.output.mode,choice.output.recipe,choice.output.destination,"usb:test",
                    delivery=choice.output.delivery,observedBinding="camera-test")
            }
        }
        init { selection=jpgChoice; add(1);add(2);add(3) }
        fun removeAdd(id:Int=4) { cards.getValue(1).remove(1);add(id) }
        val handles get()=received.flatMap{batch->batch.files.map{it.handle}}
        private fun encode(keys:Collection<Int>):ByteArray {
            val b=ByteBuffer.allocate(4+4*keys.size).order(ByteOrder.LITTLE_ENDIAN).putInt(keys.size)
            keys.forEach{b.putInt(it)}
            return b.array()
        }
        override suspend fun storages()=encode(cards.keys)
        override suspend fun objects(storage:Int)=if(failCard==storage)byteArrayOf(0,1) else encode(cards.getValue(storage))
        override suspend fun photo(handle:Int):CameraFile? {
            if(cancelRead)throw CancellationException()
            reads.add(handle)
            beforePhoto(handle)
            return files[handle]
        }
        fun add(id:Int,storage:Int=1,name:String="DSC_$id.JPG",size:Long=127L) {
            cards.getValue(storage).add(id)
            files[id]=CameraFile(id,name,size,0x3801,storage,
                if(name.endsWith(".NEF"))CameraFileFormat.RAW else CameraFileFormat.JPEG,1734000000000L)
        }
        suspend fun step(elapsed:Long=400):UsbIntakeStatus {
            now+=elapsed
            return monitor.scan()
        }
        fun notify(id:Int)=monitor.signal(PtpConstants.EVENT_OBJECT_ADDED,listOf(id))
    }

    @Test fun mixedDeltaOnlyAdmitsProvenObjectOnSurvivingCard()=runBlocking {
        val c=Camera()
        c.step()
        assertTrue(c.reads.isEmpty())
        c.removeAdd();c.add(5);c.notify(4)
        c.step();repeat(3){c.step()}
        assertEquals(listOf(4),c.reads)
        assertEquals(listOf(4),c.handles)
        assertTrue(c.notices.any{it.contains("图库")})
        assertTrue(c.witnesses.count{it==3}>=2)
    }
    @Test fun simultaneousDeleteWithNoProofDoesNotBackfill()=runBlocking {
        for(kind in listOf("first","expired","none","sdram","complete","missingTime","wrongCard","allGone","swapped","foreign","newSession")){
            val c=Camera()
            if(kind=="first")c.notify(4)
            if(kind=="foreign"){c.cards[2]=mutableListOf();c.add(4,2)}
            c.step()
            c.removeAdd()
            when(kind){
                "none","first" -> Unit
                "sdram"->c.monitor.signal(PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM,listOf(4))
                "complete"->c.monitor.signal(PtpConstants.EVENT_CAPTURE_COMPLETE,emptyList())
                else->c.notify(4)
            }
            when(kind){
                "expired"->c.now+=30_001
                "missingTime"->c.files[4]=c.files.getValue(4).copy(captureTimeMillis=null)
                "wrongCard"->c.files[4]=c.files.getValue(4).copy(storageId=2)
                "allGone"->c.cards[1]=mutableListOf(4)
                "swapped"->c.files[3]=c.files.getValue(3).copy(size=12)
                "newSession"->c.wire=IntakeWire(IntakeChannel.USB,2)
            }
            repeat(4){c.step()}
            assertTrue(kind,c.handles.isEmpty())
            if(kind!="newSession")assertTrue(kind,c.notices.isNotEmpty())
        }
    }
    @Test fun topologyInterruptDuringEvidenceInvalidatesEverything()=runBlocking{
        val c=Camera()
        c.step();c.removeAdd();c.notify(4)
        c.onWitness={c.monitor.signal(CaptureAcquisition.STORE_REMOVED,listOf(1))}
        assertEquals(UsbIntakeStatus.INDEXING,c.step())
        c.onWitness={}
        c.monitor.signal(CaptureAcquisition.STORE_ADDED,listOf(1));c.notify(4)
        c.step();c.step()
        assertTrue(c.handles.isEmpty())
        assertTrue(c.reads.isEmpty())
    }
    @Test fun shortRosterIsNeverAnEmptyBaseForTheNextScan()=runBlocking{
        for(signal in listOf(false,true)){
            val c=Camera();c.step()
            c.failCard=1;c.add(4)
            assertEquals(UsbIntakeStatus.RETRYING,c.step())
            if(signal)c.notify(4)
            c.failCard=null
            c.step();c.step()
            if(signal)assertEquals(listOf(4),c.handles)
            else {assertTrue(c.handles.isEmpty());assertTrue(c.notices.isNotEmpty())}
            assertTrue(c.reads.none{it in 1..3})
        }
    }
    @Test fun transientAnchorFailureRetriesWithoutEatingTrustedEvent()=runBlocking{
        val c=Camera();c.step();c.failAnchor=true
        c.notify(4);c.removeAdd()
        repeat(3){ assertEquals(UsbIntakeStatus.RETRYING,c.step()) }
        assertTrue(c.reads.isEmpty())
        c.failAnchor=false;c.step()
        assertEquals(listOf(4),c.handles)
    }
    @Test fun changedAnchorOnSilentSupersetTriggersNewBaseline()=runBlocking{
        val c=Camera();c.step()
        c.files[3]=c.files.getValue(3).copy(fileName="OTHER.JPG")
        c.add(4);c.add(5);c.notify(4)
        repeat(3){c.step()}
        assertTrue(c.reads.isEmpty());assertTrue(c.notices.isNotEmpty())
        c.add(6);c.notify(6)
        c.step();c.step()
        assertEquals(listOf(6),c.handles)
    }
    @Test fun reappearingPartialRosterCannotAuthorizeOldHandle()=runBlocking{
        val c=Camera();c.step()
        c.cards[1]=mutableListOf(3)
        c.step();c.notify(1);c.notify(2)
        c.cards[1]=mutableListOf(1,2,3)
        c.step();c.step()
        assertTrue(c.handles.isEmpty())
    }
    @Test fun lateRawNoticeAndOnlyOneStudioTicketSet()=runBlocking{
        val c=Camera()
        c.selection=UsbChoice45(1,CameraIntakeChoice11(FinishRecipe(),AutoDelivery11.BOTH,AutoOutput.Mode.BOTH,"DCIM"))
        c.step();c.add(4,name="A.JPG");c.step();c.step(2000)
        c.removeAdd(5)
        c.files[5]=c.files.getValue(5).copy(fileName="A.NEF",format=CameraFileFormat.RAW)
        c.notify(5);c.step(5200);c.step()
        assertEquals(listOf(4,5),c.handles)
        assertEquals(1,c.received.flatMap{it.outputs.values}.count{it.studioQueue})
        assertTrue(c.notices.any{it.contains("NEF") && it.contains("JPEG")})
    }
    @Test fun commitGuardRejectsIdentityOrSizeChangeInFlight(){
        val c=Camera();val f=c.files.getValue(1)
        fun ok(actual:CameraFile?,bytes:Long=f.size,session:Int?=1,quick:Boolean=false)=
            acceptsUsbDownload46(f,actual,bytes,quick,1,session)
        assertTrue(ok(f))
        assertFalse(ok(null));assertFalse(ok(f,session=2));assertFalse(ok(f,session=null))
        assertFalse(ok(f,bytes=0));assertFalse(ok(f,bytes=f.size+1));assertFalse(ok(f,bytes=2,quick=true))
        listOf(f.copy(fileName="new.JPG"),f.copy(handle=2),f.copy(size=109),f.copy(storageId=2),
            f.copy(captureTimeMillis=0L),f.copy(formatCode=0x3802)).forEach{assertFalse(ok(it))}
        val nef=f.copy(fileName="NEW.NEF",format=CameraFileFormat.RAW)
        assertTrue(acceptsUsbDownload46(nef,nef,3,true,1,1))
        assertFalse(acceptsUsbDownload46(nef,nef,3,false,1,1))
    }

    @Test fun changedSecondAnchorCannotBeMaskedByMatchingFirstAnchor()=runBlocking{
        val c=Camera();c.step()
        assertEquals(listOf(3,1),c.witnesses)
        c.files[1]=c.files.getValue(1).copy(fileName="OTHER.JPG")
        c.notify(4);c.add(4);c.step();c.step()
        assertTrue(c.handles.isEmpty())
        assertTrue(c.notices.isNotEmpty())
    }
    @Test fun ejectDuringPendingMetadataShowsManualReviewNotice()=runBlocking{
        val c=Camera();c.step();c.add(4,size=0);c.notify(4);c.step()
        c.monitor.signal(CaptureAcquisition.STORE_REMOVED,listOf(1))
        c.step()
        assertTrue(c.handles.isEmpty())
        assertTrue(c.notices.any{it.contains("图库")})
    }
    @Test fun unverifiedFirstReadAndUnknownAnchorNeverImportOldCard()=runBlocking{
        val c=Camera()
        c.failCard=1;c.notify(4);c.removeAdd();c.step()
        c.failCard=null;c.failAnchor=true;c.step()
        assertTrue(c.handles.isEmpty())
        c.notify(5);c.cards.getValue(1).remove(3);c.add(5)
        repeat(5){c.step()}
        assertTrue(c.handles.isEmpty())
        assertTrue(c.notices.any{it.contains("图库")})
    }

    @Test fun freshUsbTicketNeverResumesSameFilenameFromAnotherTicket() {
        val a=usbTicketFile46(java.io.File("test"),null)
        val b=usbTicketFile46(java.io.File("test"),null)
        assertNotEquals(a,b)
        assertEquals(a,usbTicketFile46(java.io.File("test"),a))
    }
    @Test fun queueUsesDurableCameraOrSessionScopeInsteadOfHandleAndFilename(){
        val c=Camera()
        val f=c.files.getValue(2)
        fun key(serial:String?,session:Int,epoch:Long):String {
            val id=captureFile(f,serial)
            return captureQueueKey46(f,AutoOutput(true,false,null,captureFingerprint=id.fingerprint,
                captureReceipt=id.durableKey,usbSession45=session,captureEpoch=epoch))
        }
        assertEquals(key("A",1,1),key("A",9,5))
        assertNotEquals(key("A",1,1),key("B",2,2))
        assertNotEquals(key(null,1,1),key(null,2,2))
        assertNotEquals(key(null,2,2),key(null,2,3))
        assertNotEquals(key(null,1,1),captureQueueKey46(f,null))
    }
    @Test fun handleReuseWithOrWithoutRecordedDeletionNeedsNewerObject()=runBlocking {
        for(removed in listOf(false,true)) {
            val c=Camera()
            c.step();c.add(4);c.notify(4);c.step()
            val f=c.files.getValue(4)
            if(removed){c.cards.getValue(1).remove(4);c.step();c.cards.getValue(1).add(4)}
            c.files[4]=f.copy(size=9876L,captureTimeMillis=1734000300000L)
            c.notify(4);c.step();c.step();c.notify(4);c.step()
            assertEquals(listOf(127L,9876L),c.received.flatMap{it.files.map{it.size}})
        }
    }
    @Test fun staleOrUnprovenReuseNeverEmitsAnotherTicket()=runBlocking {
        for(kind in listOf("old","sameTime","wrongCard","missingTime","newCard","missingProof","eventless")) {
            val c=Camera()
            c.step();c.add(4);c.notify(4);c.step()
            c.cards.getValue(1).remove(4);c.step();c.cards.getValue(1).add(4)
            val f=c.files.getValue(4)
            c.files[4]=f.copy(size=654L,storageId=if(kind=="wrongCard")2 else 1,
                captureTimeMillis=when(kind){
                    "old"->1733000000000L
                    "sameTime"->f.captureTimeMillis
                    "missingTime"->null
                    else->1735000000000L
                })
            if(kind=="missingProof")c.cards[1]=mutableListOf(4)
            if(kind=="newCard")c.monitor.signal(CaptureAcquisition.STORE_ADDED,listOf(1))
            if(kind!="eventless")c.notify(4)
            c.step();c.step()
            assertEquals(kind,listOf(4),c.handles)
            if(kind!="newCard" && kind!="eventless")assertTrue(kind,c.notices.isNotEmpty())
        }
    }
    @Test fun sameNameAndSameHandleWithChangedIdentityNeverUsesPriorMateProof()=runBlocking {
        val c=Camera();c.step()
        c.selection=UsbChoice45(1,CameraIntakeChoice11(FinishRecipe(),AutoDelivery11.QUICK,AutoOutput.Mode.BOTH,"DCIM"))
        c.add(4,name="P.JPG");c.notify(4);c.step()
        c.files[4]=c.files.getValue(4).copy(captureTimeMillis=1734000100000L)
        c.add(5,name="P.NEF")
        c.files[5]=c.files.getValue(5).copy(captureTimeMillis=1734000100000L)
        c.notify(4);c.notify(5);c.step()
        assertEquals(listOf(4,4,5),c.handles)
        assertEquals(2,c.received.flatMap{it.outputs.values}.count{it.studioQueue})
    }
}
