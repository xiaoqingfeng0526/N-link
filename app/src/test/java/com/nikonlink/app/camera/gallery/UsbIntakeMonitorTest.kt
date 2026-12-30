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

class UsbIntakeMonitorTest {
    private class Camera : CaptureReadPort {
        override var wire:IntakeWire?=IntakeWire(IntakeChannel.USB,1)
        var on=true
        var now=1L
        var cards=linkedMapOf(1 to (1..80).toMutableList())
        val files=mutableMapOf<Int,CameraFile>()
        val reads=mutableListOf<Int>()
        val received=mutableListOf<CameraIntakeBatch>()
        val choices=mutableListOf<UsbChoice45>()
        var failCard:Int?=null
        var cancelRead=false
        var beforePhoto:(Int)->Unit={}
        var beforeCommit:()->Unit={}
        var selection=UsbChoice45(1,CameraIntakeChoice11(FinishRecipe(),AutoDelivery11.BOTH,AutoOutput.Mode.BOTH,"DCIM"))
        val monitor=UsbIntakeMonitor(requireNotNull(wire),this,{now},{selection},{on}){batch,choice,valid->
            beforeCommit()
            if(valid()) {
                choices+=choice
                received+=planCameraIntake(CameraIntakeOrigin.CAPTURE,batch,true,choice.generation!=null,
                    choice.output.mode,choice.output.recipe,choice.output.destination,"usb:test",
                    delivery=choice.output.delivery,observedBinding="camera-test")
            }
        }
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
        suspend fun step(elapsed:Long=1700):UsbIntakeStatus {
            now+=elapsed
            return monitor.scan()
        }
        fun notify(id:Int)=monitor.signal(PtpConstants.EVENT_OBJECT_ADDED,listOf(id))
    }
    @Test fun firstRosterAndReplaysNeverFetchOldObjects()=runBlocking {
        val c=Camera()
        assertEquals(UsbIntakeStatus.LISTENING,c.step())
        c.notify(8)
        assertTrue(c.monitor.signal(PtpConstants.EVENT_CAPTURE_COMPLETE,emptyList()))
        c.step();c.step()
        assertTrue(c.reads.isEmpty())
        c.add(81);repeat(4){c.notify(81)}
        c.step();c.step();c.notify(81);c.step()
        assertEquals(listOf(81),c.reads)
        assertEquals(listOf(81),c.handles)
    }
    @Test fun noInterruptOrCompletionOnlyBurstAndSecondCard()=runBlocking {
        val c=Camera()
        c.cards[2]=mutableListOf()
        c.step()
        repeat(61){c.add(81+it)}
        c.add(600,2)
        c.monitor.signal(PtpConstants.EVENT_CAPTURE_COMPLETE,emptyList())
        repeat(4){c.step()}
        assertEquals((81..141).toList()+600,c.handles.sorted())
        assertEquals(62,c.reads.size)
        c.add(601,2)
        c.step();c.step()
        assertEquals(601,c.handles.last())
    }
    @Test fun incompleteBaselineAndMissingObjectAreNotEmptyRosters()=runBlocking {
        val c=Camera()
        c.failCard=1
        assertEquals(UsbIntakeStatus.RETRYING,c.step())
        c.add(99);c.failCard=null
        c.step();c.step()
        assertTrue(c.reads.isEmpty())
        c.add(100,size=0)
        assertEquals(UsbIntakeStatus.RETRYING,c.step())
        val saved=c.files.remove(100)!!
        c.step()
        assertTrue(c.handles.isEmpty())
        c.files[100]=saved.copy(size=8000L)
        c.step()
        assertEquals(listOf(100),c.handles)
        assertEquals(listOf(100,100,100),c.reads)
    }
    @Test fun oneSignalAndDelayedPeerFreezeWithoutFakeProof()=runBlocking {
        val c=Camera();c.step()
        c.add(101,name="DSC_0101.JPG")
        c.notify(101)
        c.step(100)
        assertTrue(c.handles.isEmpty())
        c.add(102,name="DSC_0101.NEF",size=0)
        c.step(280)
        c.files[102]=c.files.getValue(102).copy(size=3012L)
        c.step(470)
        assertEquals(listOf(101,102),c.handles)
        val out=c.received.single().outputs
        assertEquals(AutoDelivery11.QUICK,out.getValue(101).delivery)
        assertEquals(AutoDelivery11.FULL,out.getValue(102).delivery)
        assertNotNull(out.getValue(101).pairedDeliveryGroup)
        assertEquals(out.getValue(101).pairedDeliveryGroup,out.getValue(102).pairedDeliveryGroup)
        assertEquals(captureFile(c.files.getValue(102),"usb:test").fingerprint,out.getValue(102).captureFingerprint)
        c.notify(102);c.step()
        assertEquals(1,c.received.size)
    }
    @Test fun choiceFrozenOnSignalWhenStudioIsOffNextFileRetainsOriginalPolicy()=runBlocking {
        val c=Camera();c.step()
        val previous=c.selection
        c.add(81);c.notify(81)
        c.selection=UsbChoice45(null,CameraIntakeChoice11(null,AutoDelivery11.LEGACY,AutoOutput.Mode.NEF,"ARCHIVE"))
        c.step();c.step()
        c.add(82,name="IMG.NEF");c.step();c.step()
        assertEquals(listOf(previous,c.selection),c.choices)
        val saved=c.received.last().outputs.getValue(82)
        assertTrue(saved.nef && !saved.jpeg && !saved.studioQueue && saved.recipe==null)
    }
    @Test fun cardTopologyAndPartialReadsNeverReleaseOldHandles()=runBlocking {
        val c=Camera();c.step()
        c.add(81);c.step()
        c.monitor.signal(CaptureAcquisition.STORE_REMOVED,listOf(1))
        c.cards[1]=(1..200).toMutableList()
        c.monitor.signal(CaptureAcquisition.STORE_ADDED,listOf(1));c.step()
        c.cards[1]=mutableListOf()
        c.step()
        c.cards[1]=(1..200).toMutableList()
        c.step();c.step()
        assertTrue(c.handles.isEmpty())
        assertEquals(listOf(81),c.reads)
        c.add(201);c.step();c.step()
        assertEquals(listOf(201),c.handles)
    }
    @Test fun staleConnectionOrModeDuringMetadataAndCommitIsRejected()=runBlocking {
        for(atCommit in listOf(false,true)) {
            val c=Camera();c.step();c.add(81)
            if(atCommit)c.beforeCommit={c.on=false}
            else c.beforePhoto={c.wire=IntakeWire(IntakeChannel.USB,2)}
            c.step();c.step()
            assertTrue(c.handles.isEmpty())
        }
    }
    @Test fun wrongStorageNonPhotoAndCancellation()=runBlocking {
        val c=Camera();c.step();c.add(81);c.add(82)
        c.files[81]=c.files.getValue(81).copy(storageId=2)
        c.files[82]=c.files.getValue(82).copy(format=CameraFileFormat.OTHER)
        c.step();c.step()
        assertTrue(c.handles.isEmpty())
        c.add(83);c.cancelRead=true
        val cancelled=runCatching{c.step()}.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
    }

    @Test fun sameCardConfirmedPairUsesOneChoiceDespiteDelayedExposureInfo()=runBlocking {
        for(placeholder in listOf(false,true)){
            val c=Camera();c.step()
            c.add(101,name="DSC_4.JPG");c.notify(101)
            val first=c.selection
            c.selection=first.copy(output=first.output.copy(delivery=AutoDelivery11.FULL))
            if(placeholder)c.add(102,name="DSC_4.NEF",size=0)
            repeat(if(placeholder)16 else 4){c.step(320)}
            assertTrue(c.handles.isEmpty())
            if(placeholder)c.files[102]=c.files.getValue(102).copy(size=8400)
            else c.add(102,name="DSC_4.NEF")
            c.notify(102);repeat(18){c.step(320)}
            val pair=c.received.single()
            assertEquals(listOf(first),c.choices)
            assertEquals(setOf(101,102),pair.outputs.keys)
            assertNotNull(pair.outputs.getValue(101).pairedDeliveryGroup)
            assertEquals(pair.outputs.getValue(101).pairedDeliveryGroup,pair.outputs.getValue(102).pairedDeliveryGroup)
        }
    }
    @Test fun temporaryBlankOtherObjectIsRetried()=runBlocking {
        val c=Camera();c.step();c.add(81)
        val valid=c.files.getValue(81)
        c.files[81]=valid.copy(fileName="",size=0,format=CameraFileFormat.OTHER)
        c.step();c.files[81]=valid;c.step()
        assertEquals(listOf(81,81),c.reads)
        assertEquals(listOf(81),c.handles)
    }
    @Test fun reconnectRequiresMatchingCameraAndCurrentObject() {
        val c=Camera()
        c.add(97,name="DSC_8.NEF")
        val src=c.files.getValue(97)
        val id=captureFile(src,"usb:AA")
        val p=AutoOutput(true,true,null,captureFingerprint=id.fingerprint,captureReceipt=id.durableKey,
            captureEpoch=1,usbSession45=1)
        assertEquals(p.copy(captureEpoch=5,usbSession45=2),p.rebindUsbIntake45(2,5,id))
        assertNull(p.rebindUsbIntake45(2,5,captureFile(src,"usb:BB")))
        assertNull(p.rebindUsbIntake45(2,5,captureFile(src.copy(size=801),"usb:AA")))
        assertNull(p.rebindUsbIntake45(2,5,null))
        val weak=p.copy(captureReceipt=null)
        assertNull(weak.rebindUsbIntake45(2,5,captureFile(src,null)))
        assertNotNull(weak.rebindUsbIntake45(1,5,captureFile(src,null)))
    }
    @Test fun originalNefNeverUsesEmbeddedPreviewEarlyStop(){
        val c=Camera()
        c.add(112,name="DSC.NEF")
        val file=c.files.getValue(112)
        val p=planCameraIntake(CameraIntakeOrigin.CAPTURE,listOf(file),true,true,
            AutoOutput.Mode.JPEG,null,"DCIM","usb:A").outputs.getValue(112)
        assertTrue(p.preserveOriginal)
        assertFalse(p.mayExtractNef45(file,true))
        assertTrue(p.copy(preserveOriginal=false).mayExtractNef45(file,true))
        assertFalse(p.copy(preserveOriginal=false,studioQueue=true).mayExtractNef45(file,true))
        assertFalse(p.copy(preserveOriginal=false).mayExtractNef45(file,false))
    }

    @Test fun earlyJpegSkipsWaitAndLateProvenNefDoesNotTriggerTwice()=runBlocking {
        for(delivery in listOf(AutoDelivery11.LEGACY,AutoDelivery11.QUICK,AutoDelivery11.BOTH))
            for(mode in listOf(AutoOutput.Mode.BOTH,AutoOutput.Mode.JPEG)){
                val c=Camera()
                c.selection=c.selection.copy(output=c.selection.output.copy(delivery=delivery,mode=mode))
                c.step();c.add(81,name="ONE.JPG");c.step(1)
                if(delivery==AutoDelivery11.BOTH){
                    assertTrue(c.received.isEmpty())
                    c.step(2000)
                }
                assertEquals(listOf(81),c.handles)
                c.add(82,name="ONE.NEF");c.step(3000);c.step(3000)
                assertEquals(1,c.received.flatMap{it.outputs.values}.count{it.studioQueue})
                if(mode==AutoOutput.Mode.BOTH) {
                    val nef=c.received.last().outputs.getValue(82)
                    assertTrue(nef.nef && !nef.jpeg && !nef.studioQueue)
                } else assertEquals(listOf(81),c.handles)
            }
    }
    @Test fun earlyJpegNeverSuppressesUnprovenNef()=runBlocking {
        val c=Camera()
        c.selection=c.selection.copy(output=c.selection.output.copy(delivery=AutoDelivery11.QUICK))
        c.step();c.add(81,name="ONE.JPG");c.step(1)
        c.add(82,name="ONE.NEF")
        c.files[82]=c.files.getValue(82).copy(captureTimeMillis=null)
        c.step();c.step()
        assertEquals(listOf(81,82),c.handles)
        assertEquals(2,c.received.flatMap{it.outputs.values}.count{it.studioQueue})
    }

    @Test fun rawFirstRetainsLateJpegWithoutAnotherStudioJob()=runBlocking {
        for(mode in AutoOutput.Mode.entries)for(delivery in AutoDelivery11.entries) {
            val c=Camera()
            c.selection=c.selection.copy(output=c.selection.output.copy(mode=mode,delivery=delivery))
            c.step();c.add(81,name="ONE.NEF");c.step(1);c.step(2000)
            val submitted=c.received.flatMap{it.outputs.values}.count{it.studioQueue}
            assertEquals(listOf(81),c.handles)
            c.add(82,name="ONE.JPG");c.step(5000);c.step(2000)
            assertEquals(submitted,c.received.flatMap{it.outputs.values}.count{it.studioQueue})
            if(mode==AutoOutput.Mode.NEF)assertEquals(listOf(81),c.handles)
            else {
                val jpeg=c.received.last().outputs.getValue(82)
                assertTrue(jpeg.jpeg && !jpeg.nef && !jpeg.studioQueue)
            }
        }
    }
    @Test fun nefOnlyLegacyIgnoresJpegWithoutCreatingAnEmptyTicket()=runBlocking {
        val c=Camera()
        c.selection=c.selection.copy(output=c.selection.output.copy(mode=AutoOutput.Mode.NEF,delivery=AutoDelivery11.LEGACY))
        val old=c.selection
        c.step();c.add(81,name="ONE.JPG");c.step();c.step()
        assertTrue(c.received.isEmpty())
        c.selection=c.selection.copy(output=c.selection.output.copy(mode=AutoOutput.Mode.JPEG))
        c.add(82,name="ONE.NEF");c.step()
        assertEquals(listOf(old),c.choices)
        val raw=c.received.single().outputs.getValue(82)
        assertTrue(raw.nef && !raw.jpeg && !raw.studioQueue)
    }
    @Test fun lateCompanionRegistrationCanBeMatchedOnlyOnce()=runBlocking {
        val c=Camera()
        c.selection=c.selection.copy(output=c.selection.output.copy(mode=AutoOutput.Mode.JPEG,delivery=AutoDelivery11.QUICK))
        c.step();c.add(81,name="ONE.JPG");c.step()
        c.add(82,name="ONE.NEF");c.step()
        c.add(83,name="ONE.NEF");c.step();c.step()
        assertEquals(listOf(81,83),c.handles)
    }

    private fun Camera.ticketCount54():Int = received.flatMap{it.outputs.values}.map {
        if(!it.studioQueue)0 else if(it.delivery==AutoDelivery11.BOTH)2 else 1
    }.sum()

    @Test fun veryLateCompanionMustNotRequeueAlreadyIssuedVersions54()=runBlocking {
        for (rawFirst in listOf(false,true)) for (delivery in listOf(AutoDelivery11.BOTH,AutoDelivery11.FULL,AutoDelivery11.QUICK)) {
            val c=Camera()
            c.selection=c.selection.copy(output=c.selection.output.copy(delivery=delivery))
            c.step()
            c.add(81,name=if(rawFirst)"SHOT.NEF" else "SHOT.JPG")
            c.step(1);c.step(2000)
            val initial=if(delivery==AutoDelivery11.BOTH)2 else 1
            assertEquals(initial,c.ticketCount54())
            c.step(61_000)
            c.add(82,name=if(rawFirst)"SHOT.JPG" else "SHOT.NEF")
            c.step(1);c.step(2000)
            assertEquals(listOf(81,82),c.handles)
            assertEquals("rawFirst=$rawFirst, delivery=$delivery",initial,c.ticketCount54())
            val retained=c.received.last().outputs.getValue(82)
            assertTrue(!retained.studioQueue && retained.recipe==null)
            assertEquals(rawFirst,retained.jpeg)
            assertEquals(!rawFirst,retained.nef)
        }
    }

    @Test fun veryLateZeroSizeNefKeepsEarlierJpegDecision54()=runBlocking {
        val c=Camera();c.step()
        c.add(81,name="ONE.JPG");c.add(82,name="ONE.NEF",size=0)
        c.step(1);c.step(32_000);assertEquals(2,c.ticketCount54())
        c.selection=c.selection.copy(output=c.selection.output.copy(delivery=AutoDelivery11.FULL))
        c.step(63_000)
        c.files[82]=c.files.getValue(82).copy(size=12345L)
        c.step(5000);c.step(2000)
        assertEquals(listOf(81,82),c.handles)
        assertEquals(2,c.ticketCount54())
        assertNull(c.received.last().outputs.getValue(82).recipe)
    }


    @Test fun veryLateCheckMustNeverTrustReusedOrUnreadablePriorHandle54()=runBlocking {
        for(mode in listOf("temporarily missing","changed","permanently missing","disconnect")) {
            val c=Camera();c.step()
            c.add(81,name="ONE.JPG");c.step();c.step()
            c.step(65_000)
            val original=c.files.remove(81)!!
            if(mode=="changed")c.files[81]=original.copy(size=original.size+1)
            if(mode=="disconnect")c.beforePhoto={if(it==81)c.on=false}
            c.add(82,name="ONE.NEF")
            val first=c.step(1)
            assertEquals(listOf(81),c.handles)
            if(mode=="temporarily missing") {
                assertEquals(UsbIntakeStatus.RETRYING,first)
                c.files[81]=original
                c.step(1)
                assertEquals(listOf(81),c.handles)
                c.step(1200)
                assertEquals(listOf(81,82),c.handles)
                assertNull(c.received.last().outputs.getValue(82).recipe)
            } else {
                c.step(2000);c.step(2000);c.step(2000)
                assertEquals(listOf(81),c.handles)
            }
            assertEquals(2,c.ticketCount54())
            assertTrue(c.reads.count{it==81}<=4)
        }
    }

    @Test fun oldSameBasenameMustNotBlockFreshProvenPair54()=runBlocking {
        val c=Camera();c.step()
        c.add(81,name="ONE.JPG");c.step();c.step();c.step(65_000)
        c.add(82,name="ONE.JPG");c.add(83,name="ONE.NEF")
        for(id in 82..83)c.files[id]=c.files.getValue(id).copy(captureTimeMillis=1734000070000L)
        c.step(10);c.step()
        val pair=c.received.last().outputs
        assertEquals(setOf(82,83),pair.keys)
        assertNotNull(pair.getValue(82).pairedDeliveryGroup)
        assertEquals(pair.getValue(82).pairedDeliveryGroup,pair.getValue(83).pairedDeliveryGroup)
        assertEquals(listOf(81,82,83),c.reads)
    }

    @Test fun lateNefAfterJpegWithNefOnlyRetentionStillSavesOriginal54()=runBlocking {
        val c=Camera()
        c.selection=c.selection.copy(output=c.selection.output.copy(mode=AutoOutput.Mode.NEF))
        c.step()
        c.add(81,name="ONE.JPG");c.step();c.step()
        c.step(65_000);c.add(82,name="ONE.NEF")
        c.step();c.step()
        val raw=c.received.last().outputs.getValue(82)
        assertTrue(raw.nef && !raw.jpeg && !raw.studioQueue && raw.recipe==null)
        assertEquals(2,c.ticketCount54())
    }

    @Test fun veryLateBurstDefersChecksWithoutHoldingNewUnrelatedShots54()=runBlocking {
        val c=Camera();c.step()
        for(i in 1..12)c.add(80+i,name="BURST_$i.JPG")
        c.step();c.step();c.step(65_000)
        assertEquals(24,c.ticketCount54())
        c.reads.clear()
        for(i in 1..12)c.add(100+i,name="BURST_$i.NEF")
        c.add(130,name="OTHER.JPG");c.add(131,name="OTHER.NEF")
        c.step(10)
        assertEquals(4,c.reads.count{it in 81..92})
        assertTrue(c.handles.containsAll(listOf(130,131)))
        repeat(2){c.step(10)}
        assertEquals(12,c.reads.count{it in 81..92})
        assertEquals(26,c.ticketCount54())
        assertEquals(26,c.handles.distinct().size)
    }

    @Test fun unprovenTimeAndCameraResetRemainIndependent54()=runBlocking {
        for(scenario in listOf("unknown time","different time","new card")) {
            val c=Camera();c.step()
            c.add(81,name="ONE.JPG");c.step();c.step();c.step(65_000)
            if(scenario=="new card") {
                c.monitor.signal(CaptureAcquisition.STORE_REMOVED,listOf(1))
                c.monitor.signal(CaptureAcquisition.STORE_ADDED,listOf(1))
                c.step()
            }
            c.add(82,name="ONE.NEF")
            if(scenario!="new card")c.files[82]=c.files.getValue(82).copy(
                captureTimeMillis=if(scenario=="unknown time")null else 1734000000001L)
            c.step(1);c.step(2000)
            assertEquals(4,c.ticketCount54())
            assertEquals(listOf(81,82),c.reads)
        }
    }
    @Test fun dualCardBurstKeepsSameCardPairsAndDoesNotMultiplyAutomaticJobs60()=runBlocking {
        for (policy in listOf(AutoDelivery11.BOTH, AutoDelivery11.QUICK, AutoDelivery11.FULL, AutoDelivery11.LEGACY)) {
            val c=Camera()
            c.cards[2]=mutableListOf(700)
            c.selection=c.selection.copy(output=c.selection.output.copy(delivery=policy))
            c.step()
            val late=linkedMapOf<Int, Int>()
            for (i in 0..9) {
                val storage=1+i%2
                val h=100+2*i
                val base="SAME_"+i/2
                c.add(h,storage,"$base.JPG",900L+i)
                repeat(3) { c.notify(h) }
                if (i<8) {
                    c.add(h+1,storage,"$base.NEF",12000L+i)
                    repeat(2) { c.notify(h+1) }
                } else late[h+1]=storage
            }
            c.step(40);c.step(1700)
            c.step(61_000)
            for ((h,storage) in late) {
                c.add(h,storage,"SAME_4.NEF",12345L+h)
                c.notify(h)
            }
            c.step(20)
            repeat(2) { for (id in 100..119) c.notify(id);c.step() }
            assertEquals((100..119).toList(),c.handles.sorted())
            val plans=c.received.flatMap{it.outputs.entries}.associate{it.key to it.value}
            assertEquals("delivery=$policy",if(policy==AutoDelivery11.BOTH)20 else 10,c.ticketCount54())
            for (i in 0..7) {
                val j=plans.getValue(100+2*i)
                val r=plans.getValue(101+2*i)
                if (policy==AutoDelivery11.BOTH) {
                    assertNotNull(j.pairedDeliveryGroup)
                    assertEquals(j.pairedDeliveryGroup,r.pairedDeliveryGroup)
                    assertEquals(AutoDelivery11.QUICK,j.delivery)
                    assertEquals(AutoDelivery11.FULL,r.delivery)
                } else {
                    assertEquals(policy!=AutoDelivery11.FULL,j.studioQueue)
                    assertEquals(policy==AutoDelivery11.FULL,r.studioQueue)
                }
            }
            if (policy==AutoDelivery11.BOTH)
                assertEquals(8,plans.values.mapNotNull{it.pairedDeliveryGroup}.distinct().size)
            for (h in late.keys) assertFalse(plans.getValue(h).studioQueue)
            val reconnect=Camera()
            reconnect.cards=c.cards
            reconnect.files.putAll(c.files)
            reconnect.step()
            for (id in 100..119) reconnect.notify(id)
            reconnect.step();reconnect.step()
            assertTrue(reconnect.handles.isEmpty())
        }
    }

    @Test fun sameNameAloneStillDoesNotCombineStorageOrResolveAmbiguity60()=runBlocking {
        val c=Camera()
        c.cards[2]=mutableListOf()
        c.step()
        c.add(101,1,"CROSS.JPG");c.add(102,2,"CROSS.NEF")
        c.add(103,2,"AMB.JPG");c.add(104,2,"AMB.NEF");c.add(105,2,"AMB.NEF")
        c.step();c.step()
        assertEquals(10,c.ticketCount54())
        assertTrue(c.received.flatMap{it.outputs.values}.all{it.pairedDeliveryGroup==null})
    }

    // Complete the batch in under a minute so a re-read cannot accidentally
    // depend on the 60 s time check rather than the evicted decision.
    private suspend fun singleBurst83(n:Int, rawFirst:Boolean): Camera {
        val c=Camera()
        c.cards[1]=mutableListOf()
        c.step()
        val ext=if(rawFirst)"NEF" else "JPG"
        for(id in 1..n)c.add(id,name="P_$id.$ext")
        repeat(n/48+9){c.step(320)}
        assertEquals(n,c.handles.size)
        assertEquals(n*2,c.ticketCount54())
        return c
    }

    @Test fun evictedSinglesRetainOnlyTheirProvenMateInBothDirections83()=runBlocking {
        for(n in listOf(256,257,769))for(rawFirst in listOf(false,true)) {
            val c=singleBurst83(n,rawFirst)
            val ext=if(rawFirst)"JPG" else "NEF"
            c.selection=c.selection.copy(output=c.selection.output.copy(
                mode=if(rawFirst)AutoOutput.Mode.NEF else AutoOutput.Mode.JPEG,destination="NEW"))
            c.add(900,name="p_1.$ext")
            c.step();c.step()
            assertEquals(n*2,c.ticketCount54())
            val retained=c.received.last().outputs.getValue(900)
            assertFalse(retained.studioQueue)
            assertEquals(rawFirst,retained.jpeg)
            assertEquals(!rawFirst,retained.nef)
            assertEquals("DCIM",retained.originalDestination)
            assertEquals(if(n>256)2 else 1,c.reads.count{it==1})
            // One history entry must never mask two newly observed objects.
            c.add(901,name="p_1.$ext")
            c.step();c.step()
            assertEquals(n*2+2,c.ticketCount54())
        }
    }

    @Test fun evictedSinglesDoNotSuppressUnprovenOrAmbiguousObjects83()=runBlocking {
        for(reason in listOf("time","missing","otherCard","ambiguous","changed","reset")) {
            val c=singleBurst83(257,false)
            if(reason=="otherCard"){c.cards[2]=mutableListOf();c.step()}
            if(reason=="reset"){c.monitor.signal(CaptureAcquisition.STORE_REMOVED,listOf(1));c.step()}
            if(reason=="changed")c.files[1]=c.files.getValue(1).copy(size=1024L)
            c.add(901,if(reason=="otherCard")2 else 1,"P_1.NEF")
            when(reason) {
                "time" -> c.files[901]=c.files.getValue(901).copy(captureTimeMillis=1734000001000L)
                "missing" -> c.files[901]=c.files.getValue(901).copy(captureTimeMillis=null)
                "ambiguous" -> c.add(902,name="P_1.NEF")
                else -> Unit
            }
            repeat(3){c.step()}
            val expected=when(reason) { "changed"->0; "ambiguous"->4; else->2 }
            assertEquals(reason,514+expected,c.ticketCount54())
            assertEquals(reason,if(reason=="changed")2 else 1,c.reads.count{it==1})
        }
    }

    @Test fun rosterObserverSeesOnlyCompleteReadOnlyInventories83()=runBlocking {
        val c=Camera()
        val seen=mutableListOf<Set<Int>>()
        val port=object:CaptureReadPort by c,UsbIntakeRoster83 {
            override fun card83(storage:Int,handles:Set<Int>){
                assertEquals(1,storage)
                assertThrows(UnsupportedOperationException::class.java){(handles as MutableSet).add(777)}
                seen+=handles
            }
        }
        val monitor=UsbIntakeMonitor(requireNotNull(c.wire),port,{c.now},{c.selection},{c.on}){_,_,_->}
        c.failCard=1
        monitor.scan()
        assertTrue(seen.isEmpty())
        c.cards[1]=mutableListOf()
        c.failCard=null
        monitor.scan()
        c.add(2)
        monitor.scan()
        c.wire=null
        monitor.scan()
        assertEquals(listOf(emptySet<Int>(),setOf(2)),seen)
    }

    @Test fun twoCompleteTimestampsPreservePreviousDecision158()=runBlocking {
        for(n in listOf(255,256,257,258))for(raw in listOf(false,true)) {
            val c=Camera()
            c.cards[1]=mutableListOf()
            c.step()
            val ext=if(raw)"NEF" else "JPG"
            val late=if(raw)"JPG" else "NEF"
            for(id in 1..n)c.add(id,name="P_$id.$ext")
            c.files[1]=c.files.getValue(1).copy(captureProof158="100:20241212T120000")
            repeat(n/48+9){c.step(320)}
            assertEquals(n*2,c.ticketCount54())
            c.add(907,name="P_1.$late")
            c.add(908,name="P_1.NEF")
            c.add(909,name="P_1.JPG")
            c.files[907]=c.files.getValue(907).copy(captureProof158="100:20241212T120000")
            for(id in 908..909)c.files[id]=c.files.getValue(id).copy(
                captureTimeMillis=1734000070000L,captureProof158="200:20241212T120110")
            repeat(4){c.step()}
            val recent=c.received.flatMap{it.outputs.entries}.filter{it.key>900}.associate{it.key to it.value}
            assertEquals(setOf(907,908,909),recent.keys)
            assertFalse(recent.getValue(907).studioQueue)
            assertEquals(AutoDelivery11.FULL,recent.getValue(908).delivery)
            assertEquals(AutoDelivery11.QUICK,recent.getValue(909).delivery)
            assertNotNull(recent.getValue(908).pairedDeliveryGroup)
            assertEquals(recent.getValue(908).pairedDeliveryGroup,recent.getValue(909).pairedDeliveryGroup)
            assertEquals(n*2+2,c.ticketCount54())
            assertEquals(2,c.reads.count{it==1})
        }
    }

    @Test fun onlyProvenOneToOnePairsAreSplit158()=runBlocking {
        for(mode in listOf("good","same-folder","no-date","no-folder","path","same-time","mixed-parent","other-card","fraction","nrw","no-pair")){
            val c=Camera()
            c.cards[2]=mutableListOf()
            c.step()
            for(i in 0..3) {
                val name=when {
                    mode=="path" -> if(i%2==0)"d/A.NEF" else "d/A.JPG"
                    mode=="nrw" && i==0 -> "A.NRW"
                    i%2==0 -> "A.NEF"
                    else -> "A.JPG"
                }
                c.add(100+i,storage=if(mode=="other-card" && i%2==1)2 else 1,name=name)
                val parent=when {
                    mode=="mixed-parent" && i==1 -> "999:20241212T120000"
                    mode=="no-folder" && i==1 -> null
                    mode=="fraction" && i==1 -> "100:20241212T120000.1"
                    mode=="no-pair" && i==1 -> ""
                    mode=="same-folder" -> "100:"+if(i<2)"20241212T120000" else "20241212T120110"
                    else -> if(i<2)"100:20241212T120000" else "101:20241212T120110"
                }
                val stamp=when {
                    mode=="no-date" && i==1 -> null
                    mode=="same-time" -> 1734000000000L
                    else -> 1734000000000L+70_000L*(i/2)
                }
                c.files[100+i]=c.files.getValue(100+i).copy(captureTimeMillis=stamp,captureProof158=parent,
                    format=if(i%2==0)CameraFileFormat.RAW else CameraFileFormat.JPEG)
            }
            repeat(4){c.step()}
            assertEquals(mode,if(mode=="nrw")(101..103).toSet() else (100..103).toSet(),c.handles.toSet())
            assertEquals(mode,if(mode=="good"||mode=="same-folder")4 else if(mode=="nrw")6 else 8,c.ticketCount54())
        }
    }
    @Test fun singleContradictionSeparatesBothOutputs159()=runBlocking {
        for(late in listOf(false,true))for(proof in listOf("200:20241212T120000.1","100:20241212T120000.2")){
            val c=Camera()
            c.step()
            c.add(81,name="A.JPG")
            c.files[81]=c.files.getValue(81).copy(captureProof158="100:20241212T120000.1")
            if(late) repeat(3){c.step()}
            c.add(82,name="A.NEF")
            c.files[82]=c.files.getValue(82).copy(captureProof158=proof)
            repeat(4){c.step()}
            val all=c.received.flatMap{it.outputs.values}
            println("late=$late proof=$proof jobs="+all.map{it.delivery to it.studioQueue})
            assertEquals(2,all.size)
            assertTrue(all.all{it.pairedDeliveryGroup==null && it.studioQueue && it.delivery==AutoDelivery11.BOTH})
        }
    }
    private fun Camera.change164(q:Int) {
        selection=selection.copy(output=selection.output.copy(recipe=FinishRecipe(export=com.nikonlink.app.camera.gallery.studio.finish.ExportLayer(jpegQuality=q))))
    }
    private fun Camera.incoming164(handle:Int,code:Int,tx:Int=0) {
        val frame=ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(16).putShort(4).putShort(code.toShort()).putInt(tx).putInt(handle).array()
        val event=checkNotNull(com.nikonlink.app.device.usb.UsbPtpProtocol.parseEventContainer(frame))
        check(event.transactionId==tx && event.parameters==listOf(handle))
        check(monitor.signal(event.eventCode,event.parameters))
    }
    private val card164=PtpConstants.EVENT_OBJECT_ADDED
    private val sd164=PtpConstants.EVENT_NIKON_OBJECT_ADDED_IN_SDRAM
    private fun Camera.shot164(id:Int, raw:Boolean=false, base:String="DSC_"+id, parent:Int=17, frac:String="1") {
        add(id,name=base+if(raw)".NEF" else ".JPG")
        files[id]=files.getValue(id).copy(captureTimeMillis=1734000000000L,captureProof158="$parent:20241212T120000.$frac")
    }
    private fun Camera.scores164() = received.flatMap{it.outputs.entries}.associate{it.key to it.value.recipe?.export?.jpegQuality}
    @Test fun eventIdentity164()=runBlocking {
        for(kind in listOf("same-transaction","new-transaction","zero-transaction","weak-only","confirmed-at-79","directory-at-79","card-before-sd","new-slot","link-swapped")){
            val c=Camera();c.step()
            c.change164(79)
            c.incoming164(940,if(kind=="card-before-sd")card164 else sd164,if(kind=="zero-transaction")0 else 13)
            assertTrue(c.reads.isEmpty())
            if(kind=="confirmed-at-79")c.incoming164(940,card164,13)
            if(kind=="directory-at-79"){c.shot164(940);c.step(160)}
            if(kind=="new-slot"){c.monitor.signal(CaptureAcquisition.STORE_REMOVED,listOf(1));c.step(160)}
            c.change164(97)
            if(kind!="directory-at-79")c.shot164(940)
            if(kind!="weak-only")c.incoming164(940,if(kind=="card-before-sd")sd164 else card164,when(kind){"zero-transaction"->0;"new-transaction"->14;else->13})
            c.shot164(941,frac="2");c.incoming164(941,card164,15)
            if(kind=="link-swapped")c.wire=IntakeWire(IntakeChannel.USB,2)
            repeat(4){c.step()}
            val score=c.scores164()
            println("signal kind=$kind quality=$score read="+c.reads)
            if(kind=="link-swapped")assertEquals(emptyList<Int>(),c.handles)
            else {
                assertEquals(if(kind in listOf("weak-only","confirmed-at-79","directory-at-79","card-before-sd"))79 else 97,score[940])
                assertEquals(97,score[941])
            }
        }
    }
    @Test fun pairedEvidence164()=runBlocking {
        for(kind in listOf("agree","weak-then-strong-peer","conflict-parent","conflict-time","both-confirmed-after")){
            val c=Camera();c.step()
            c.change164(79)
            c.incoming164(940,if(kind in listOf("agree","conflict-parent","conflict-time"))card164 else sd164)
            c.change164(97)
            c.shot164(941,true,"PAIR",if(kind=="conflict-parent")22 else 17,if(kind=="conflict-time")"2" else "1")
            c.shot164(940,false,"PAIR")
            c.incoming164(941,card164)
            if(kind=="both-confirmed-after")c.incoming164(940,card164)
            repeat(4){c.step()}
            val score=c.scores164()
            val roles=c.received.flatMap{it.outputs.entries}.map{it.key to it.value.delivery}
            println("paired kind=$kind quality=$score roles=$roles")
            val conflicting=kind.startsWith("conflict-")
            assertEquals(if(kind=="both-confirmed-after")97 else 79,score[940])
            assertEquals(if(conflicting||kind=="both-confirmed-after")97 else 79,score[941])
            assertEquals(2,roles.size)
        }
    }
    @Test fun actualBurstOrder164()=runBlocking {
        for(order in listOf("ABC","CBA","BAC"))for(scheme in listOf("ABA","AAA","ABC")) {
            val c=Camera();c.step()
            for(i in 0..2) {
                c.change164(79+(scheme[i]-'A')*9)
                c.incoming164(941+i,card164,51+i)
            }
            for(ch in order) c.shot164(941+(ch-'A'),frac=(ch-'A'+1).toString())
            repeat(4){c.step()}
            println("burst roster=$order policy=$scheme delivered="+c.handles+" quality="+c.scores164())
            for(i in 0..2)assertEquals(79+(scheme[i]-'A')*9,c.scores164()[941+i])
            assertEquals(listOf(941,942,943),c.handles)
        }
    }
    @Test fun mixedPairBurst164()=runBlocking {
        val c=Camera();c.step()
        for((seq,q) in listOf(79,88,79).withIndex()){
            c.change164(q)
            c.incoming164(940+2*seq,card164,50+seq)
        }
        c.change164(97)
        // Reverse roster, reversed NEF notifications, paired choices frozen on JPEG signals.
        for(i in 2 downTo 0){
            val id=940+i*2
            c.shot164(id+1,true,"P_$i",frac="0$i")
            c.shot164(id,false,"P_$i",frac="0$i")
            c.incoming164(id+1,card164,50+i)
        }
        repeat(4){c.step()}
        println("pair-burst delivered="+c.handles+" choices="+c.scores164())
        for(i in 0..2) {
            val jpg=940+i*2
            val role=c.received.flatMap{it.outputs.entries}.associate{it.key to it.value}
            val a=role.getValue(jpg)
            val b=role.getValue(jpg+1)
            assertEquals(AutoDelivery11.QUICK,a.delivery)
            assertEquals(AutoDelivery11.FULL,b.delivery)
            assertNotNull(a.pairedDeliveryGroup)
            assertEquals(a.pairedDeliveryGroup,b.pairedDeliveryGroup)
            for(id in jpg..jpg+1) assertEquals(if(i==1)88 else 79,c.scores164()[id])
        }
        assertEquals((940..945).toList(),c.handles)
    }
    @Test fun contiguousChoicesStillOneBatch164()=runBlocking {
        val c=Camera();c.step()
        for(id in 90..94){c.change164(if(id==92)97 else 79);c.notify(id)}
        for(id in 94 downTo 90)c.shot164(id)
        repeat(4){c.step()}
        println("AABAA delivered="+c.received.map{it.files.map{f->f.handle}})
        assertEquals(listOf(listOf(90,91),listOf(92),listOf(93,94)),c.received.map{it.files.map{f->f.handle}})
    }
    @Test fun cardsAndNamesCannotJoin164()=runBlocking {
        val c=Camera();c.cards[2]=mutableListOf();c.step()
        c.notify(91);c.notify(92);c.notify(93)
        c.shot164(93,base="P_3")
        c.shot164(92,base="P")
        c.add(91,storage=2,name="P.NEF")
        c.files[91]=c.files.getValue(91).copy(captureProof158="17:20241212T120000.1")
        repeat(5){c.step()}
        println("slot delivered="+c.handles+" sizes="+c.received.map{it.files.size})
        assertTrue(c.received.all{batch->batch.files.map{it.storageId}.distinct().size==1})
        assertTrue(c.received.all{batch->batch.outputs.values.all{it.pairedDeliveryGroup==null}})
        assertEquals(listOf(91,92,93),c.handles)
    }
    @Test fun noSignalFallsBackToInventory164()=runBlocking {
        val c=Camera();c.step()
        for(id in listOf(91,90,93)) c.shot164(id)
        c.change164(88);c.step()
        c.change164(97);repeat(3){c.step()}
        assertEquals(listOf(91,90,93),c.handles)
        assertTrue(c.scores164().values.all{it==88})
    }
    @Test fun noHeadOfLineBlock164()=runBlocking {
        val c=Camera();c.step()
        c.change164(79);c.notify(90);c.add(90,name="BROKEN.JPG",size=0)
        c.change164(97);c.notify(91);c.add(91,name="GOOD.JPG")
        repeat(4){c.step()}
        assertEquals(listOf(91),c.handles)
        c.files[90]=c.files.getValue(90).copy(size=12345L)
        repeat(4){c.step()}
        assertEquals(listOf(91,90),c.handles)
        assertEquals(mapOf(90 to 79,91 to 97),c.scores164())
    }
    @Test fun replugDuringSeparatedDispatchMustNotLeak164()=runBlocking {
        val c=Camera();c.step()
        for(id in 90..92) {c.change164(if(id==91)97 else 79);c.notify(id);c.shot164(id)}
        var n=0
        c.beforeCommit={if(++n==2)c.wire=IntakeWire(IntakeChannel.USB,2)}
        repeat(4){c.step()}
        println("reconnect during delivery accepted="+c.handles)
        assertEquals(listOf(90),c.handles)
    }
    @Test fun priorAmbiguityIsNeverResolvedByGrouping164()=runBlocking {
        val c=Camera();c.step()
        for(id in 90..93) {c.change164(if(id==91)97 else 79);c.notify(id);c.shot164(id,id==92,if(id==91)"OTHER" else "SAME")}
        repeat(5){c.step()}
        assertEquals((90..93).toSet(),c.handles.toSet())
        assertTrue(c.received.all{batch->batch.outputs.values.all{it.pairedDeliveryGroup==null}})
    }
    @Test fun fullBurstPairsStillDispatchQuickFirst164()=runBlocking {
        val c=Camera();c.step()
        c.change164(79)
        for(id in 90..95) c.notify(id)
        for(id in 95 downTo 90) c.shot164(id,id%2==1,"P"+id/2)
        repeat(5){c.step()}
        println("quick/full same recipe delivered="+c.handles+" batches="+c.received.size)
        assertEquals(1,c.received.size)
        assertEquals(listOf(90,92,94,91,93,95),c.handles)
    }
    @Test fun longReverseBurst164()=runBlocking {
        val c=Camera();c.step()
        for(id in 1001..1061)c.notify(id)
        for(id in 1061 downTo 1001)c.shot164(id)
        repeat(5){c.step()}
        println("long61 readFirst="+c.reads.first()+" received="+c.handles+" batchSize="+c.received.map{it.files.size})
        assertEquals((1001..1061).toList(),c.handles)
    }
    @Test fun singlePlaceholderLongBurst164()=runBlocking {
        val c=Camera();c.step()
        for(id in 1001..1061)c.notify(id)
        for(id in 1061 downTo 1001)c.add(id,size=if(id==1001)0L else 127L)
        repeat(5){c.step()}
        assertEquals((1002..1061).toList(),c.handles)
        c.files[1001]=c.files.getValue(1001).copy(size=33L)
        repeat(3){c.step()}
        assertEquals((1002..1061).toList()+1001,c.handles)
    }
    @Test fun longReverseQuickBurst164()=runBlocking {
        val c=Camera();c.step();c.selection=c.selection.copy(output=c.selection.output.copy(delivery=AutoDelivery11.QUICK))
        for(id in 1001..1061)c.notify(id)
        for(id in 1061 downTo 1001)c.shot164(id)
        repeat(5){c.step()}
        println("quick61 readFirst="+c.reads.first()+" received="+c.handles+" batchSize="+c.received.map{it.files.size})
        assertEquals((1001..1061).toList(),c.handles)
    }
    @Test fun singlePlaceholderLongQuickBurst164()=runBlocking {
        val c=Camera();c.step();c.selection=c.selection.copy(output=c.selection.output.copy(delivery=AutoDelivery11.QUICK))
        for(id in 1001..1061)c.notify(id)
        for(id in 1061 downTo 1001)c.add(id,size=if(id==1001)0L else 127L)
        repeat(5){c.step()}
        assertEquals((1002..1061).toList(),c.handles)
        c.files[1001]=c.files.getValue(1001).copy(size=33L)
        repeat(3){c.step()}
        assertEquals((1002..1061).toList()+1001,c.handles)
    }
    @Test fun fullBudgetOfPlaceholdersMustYield164()=runBlocking {
        val c=Camera();c.step()
        c.selection=c.selection.copy(output=c.selection.output.copy(delivery=AutoDelivery11.QUICK))
        for(id in 1001..1049)c.notify(id)
        for(id in 1049 downTo 1001)c.add(id,size=if(id==1049)127L else 0L)
        c.step(320)
        assertEquals(48,c.reads.size)
        c.step(320)
        println("budget-starved reads="+c.reads.size+" delivered="+c.handles)
        assertEquals(listOf(1049),c.handles)
        for(id in 1001..1048)c.files[id]=c.files.getValue(id).copy(size=200L)
        repeat(5){c.step(320)}
        assertEquals(listOf(1049)+(1001..1048).toList(),c.handles)
    }
    @Test fun overduePlaceholderMustEventuallyRunEvenIfFrontStaysBroken164()=runBlocking {
        for(total in listOf(49,97,145)) {
            val c=Camera();c.step()
            c.selection=c.selection.copy(output=c.selection.output.copy(delivery=AutoDelivery11.QUICK))
            val ids=(1001..(1000+total)).toList()
            for(id in ids)c.notify(id)
            for(id in ids.reversed())c.add(id,size=0L)
            val rounds=(total+47)/48
            repeat(rounds) { c.step(5501) }
            val tail=ids.last()
            assertTrue(c.reads.containsAll(ids))
            assertEquals(1,c.reads.count{it==tail})
            c.files[tail]=c.files.getValue(tail).copy(size=130L)
            repeat(15){c.step(5501)}
            println("all-overdue count=$total readHead="+c.reads.count{it==ids.first()}+" readTail="+c.reads.count{it==tail}+" delivered="+c.handles)
            assertEquals(listOf(tail),c.handles)
            assertEquals(2,c.reads.count{it==tail})
        }
    }
    private fun Camera.quick166() {
        selection=selection.copy(output=selection.output.copy(delivery=AutoDelivery11.QUICK))
    }
    private suspend fun Camera.wave166(start:Int,count:Int,elapsed:Long=320L):Int {
        val before=reads.size
        for(id in start until start+count)notify(id)
        for(id in start+count-1 downTo start)add(id)
        step(elapsed)
        return (reads.size-before).also { assertTrue("read $it",it<=48) }
    }
    @Test fun sustainedFreshObjectsCannotStarveRecovered166()=runBlocking {
        val starved=mutableListOf<Int>()
        for(n in listOf(48,49,64)) {
            val c=Camera();c.step();c.quick166();c.change164(79)
            c.notify(1001);c.add(1001,size=0L);c.step(320)
            c.files[1001]=c.files.getValue(1001).copy(size=80L)
            c.change164(92)
            var first=0
            for(i in 0 until 12){
                assertEquals(48,c.wave166(1002+i*n,n))
                if(first==0 && 1001 in c.handles)first=i+1
            }
            println("burst166 fresh=$n rounds=12 recovered=$first reads="+c.reads.count{it==1001}+" delivered="+c.handles.size)
            if(first!=1)starved+=n
            if(first>0) {
                assertEquals((1001..1576).toList(),c.handles)
                assertEquals(79,c.scores164()[1001])
                assertEquals(92,c.scores164()[1002])
            }
            repeat(6){c.step(320)}
            assertEquals((1001 until 1002+12*n).toList(),c.handles.sorted())
            assertEquals(12*n+2,c.reads.size)
        }
        assertEquals(emptyList<Int>(),starved)
    }
    @Test fun ordinaryCleanBurstsUseAllSlots166()=runBlocking {
        val c=Camera();c.step();c.quick166()
        repeat(6) { assertEquals(48,c.wave166(1001+it*48,48)) }
        assertEquals((1001..1288).toList(),c.handles)
        assertEquals(c.handles,c.reads.sorted())
    }
    @Test fun retryFairnessRespectsDeadlineAndCycles166()=runBlocking {
        val c=Camera();c.step();c.quick166()
        for(i in 1001..1005){c.notify(i);c.add(i,size=0L)}
        c.step(320)
        c.files[1005]=c.files.getValue(1005).copy(size=99L)
        c.wave166(1006,48,259L)
        assertEquals(5,c.reads.count{it<=1005})
        repeat(5){i->assertEquals(48,c.wave166(1054+48*i,48,5501L))}
        val retried=c.reads.drop(5).filter{it<=1005}
        println("burst166 retryOrder=$retried delivered="+c.handles.size)
        assertEquals((1001..1005).toList(),retried)
        assertEquals(1,c.handles.count{it==1005})
        assertEquals((1006..1288).toList(),c.handles.filter{it>1005})
    }

    @Test fun brokenFirstCannotKeepRecoveredSecondFromSlot166()=runBlocking {
        val c=Camera();c.step();c.quick166()
        for(id in 1001..1002)c.notify(id)
        for(id in 1002 downTo 1001)c.add(id,size=0L)
        c.step(320)
        c.files[1002]=c.files.getValue(1002).copy(size=68L)
        val retries=mutableListOf<Int>()
        val elapsed=mutableListOf<Int>()
        repeat(8) {i->
            val start=1003+48*i
            val readStart=c.reads.size;val end=c.handles.size
            val n=c.wave166(start,48,5501L)
            val got=c.handles.drop(end)
            val old=c.reads.drop(readStart).filter{it<1003}
            retries+=old
            val fresh=got.filter{it>=1003}
            val backlog=start+47-c.handles.maxOrNull()!!
            val maxLag=fresh.maxOf{i-(it-1003)/48}
            elapsed+=maxLag
            println("burst166 competing round="+(i+1)+" read=$n old=$old new="+fresh.size+" oldDelivered="+got.filter{it<1003}+" backlog=$backlog maxFreshLag=$maxLag")
            assertEquals(48,n)
            assertTrue("old metadata in last seat",old.isEmpty() || c.reads.last()==old.single())
        }
        assertEquals(listOf(1001,1002)+List(6){1001},retries)
        assertEquals(listOf(0)+List(7){1},elapsed)
        assertEquals(1,c.handles.count{it==1002})
        assertFalse(1001 in c.handles)
        assertEquals((1003 until 1003+8*47).toList(),c.handles.filter{it>1002})
        c.step(320)
        assertEquals((1003 until 1003+8*48).toList(),c.handles.filter{it>1002})
    }
    @Test fun lateConfirmedNefStillPairsByFirstSignal166()=runBlocking {
        val c=Camera();c.step()
        c.change164(79);c.notify(1001)
        c.shot164(1001,true,"A");c.files[1001]=c.files.getValue(1001).copy(size=0L)
        c.step(320)
        c.files[1001]=c.files.getValue(1001).copy(size=100L)
        c.change164(89);c.notify(1002);c.shot164(1002,false,"A")
        c.wave166(1003,48)
        repeat(4){c.step(1700)}
        val roles=c.received.flatMap{it.outputs.entries}.associate{it.key to it.value}
        val raw=roles.getValue(1001)
        val jpeg=roles.getValue(1002)
        assertNotNull(jpeg.pairedDeliveryGroup)
        assertEquals(jpeg.pairedDeliveryGroup,raw.pairedDeliveryGroup)
        assertEquals(AutoDelivery11.QUICK,jpeg.delivery)
        assertEquals(AutoDelivery11.FULL,raw.delivery)
        assertEquals(79,c.scores164()[1001])
        assertEquals(79,c.scores164()[1002])
        assertEquals((1001..1050).toList(),c.handles.sorted())
        assertEquals(51,c.reads.size)
    }
}
