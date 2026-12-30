package com.nikonlink.app.camera.gallery

import com.nikonlink.app.capture.ShootingState
import com.nikonlink.app.device.usb.UsbPtpManager
import io.mockk.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class CardDelete164Test {
    private data class Entry(val id:Int,val parent:Int=123,val fraction:Int=1,
                             val protected:Int=0,val raw:Boolean=false,val missing:Boolean=false,val length:Int=567) {
        fun data():ByteArray {
            val b=ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
            b.putInt(1).putShort((if(raw)0xb103 else 0x3801).toShort()).putShort(protected.toShort()).putInt(length)
            b.position(38)
            b.putInt(parent)
            b.position(52)
            for(s in listOf("DSC_1234."+(if(raw)"NEF" else "JPG"),if(missing) "" else "20241212T120000.$fraction")) {
                b.put((s.length+1).toByte())
                b.put(s.toByteArray(Charsets.UTF_16LE))
                b.putShort(0)
            }
            return b.array().copyOf(b.position())
        }
    }
    private class Rig {
        val port=mockk<UsbPtpManager>()
        val catalog=mutableMapOf<Int,Entry>()
        val sent=mutableListOf<Int>()
        val checked=mutableListOf<Int>()
        val rejected=mutableSetOf<Int>()
        var onCheck:(Int)->Unit={}
        var session=3
        init {
            every { port.isConnected() } returns true
            every { port.sessionGeneration } answers { session }
            every { port.previewActive } returns false
            coEvery { port.getObjectInfo(any()) } coAnswers {
                val handle=firstArg<Int>()
                checked+=handle
                onCheck(handle)
                catalog[handle]?.data()
            }
            coEvery { port.deleteResult(any(),any()) } coAnswers {
                val handle=firstArg<Int>()
                sent+=handle
                if(handle in rejected)0x2019 else 0x2001
            }
        }
        val manager=TransferManager(RuntimeEnvironment.getApplication(),mockk(),port,mockk(),mockk(),
            mockk(relaxed=true),mockk(),mockk { every { usbIntakeOnly } returns true },
            mockk(),mockk(),mockk(),mockk(),mockk { every { shootingState } returns MutableStateFlow(ShootingState.IDLE) })
        val wire=checkNotNull(manager.deletionWire47())
        val visit=manager.rawVisit236()
        fun changed(slot:Int) {
            manager.javaClass.getDeclaredMethod("noteSwap223",Int::class.javaObjectType)
                .apply{isAccessible=true}.invoke(manager,slot)
        }
        suspend fun selected(vararg rows:Entry):List<CameraFile> = rows.map {
            catalog[it.id]=it
            checkNotNull(manager.fetchPhotoByHandle(it.id))
        }.also { checked.clear() }
        suspend fun trial(label:String,target:List<CameraFile>,strict:Boolean=false):CardDeleteResult {
            sent.clear();checked.clear()
            val result=manager.deleteFiles(target,wire,strictRaw47=strict,confirmedVisit238=visit)
            println("guard164 $label info=$checked fakeRequests=$sent accepted=${result.deleted} error=${result.failure}")
            return result
        }
    }
    @Test fun sameSecondNewExposureNeverGetsDeleteCommand()=runBlocking {
        val rig=Rig()
        val mistakes=mutableListOf<String>()
        for(raw in listOf(false,true)) {
            val a=Entry(44,raw=raw)
            val target=rig.selected(a)
            check(target.single().captureProof158=="123:20241212T120000.1")
            for(b in listOf(a.copy(parent=124),a.copy(fraction=2),a.copy(parent=0))) {
                val label=(if(raw)"RAW" else "JPEG")+"-"+b.parent+"-"+b.fraction
                rig.catalog[44]=b
                val r=rig.trial(label,target)
                if(r.failure==null||r.deleted.isNotEmpty()||rig.sent.isNotEmpty())mistakes+=label
            }
        }
        assertTrue(mistakes.toString(),mistakes.isEmpty())
    }
    @Test fun sameSlotChangedBeforeOrDuringReadBlocksTheOperation238()=runBlocking {
        for(strict in listOf(false,true))for(early in listOf(false,true)){
            val rig=Rig()
            val target=rig.selected(Entry(41,raw=strict))
            if(early) rig.changed(1) else rig.onCheck={rig.changed(1)}
            assertNotNull(rig.trial("stale card",target,strict).failure)
            assertTrue(rig.sent.isEmpty())
            if(early)assertTrue(rig.checked.isEmpty())
        }
    }
    @Test fun unrelatedSlotDoesNotInvalidateThePickedCard238()=runBlocking {
        val rig=Rig()
        val target=rig.selected(Entry(41))
        rig.changed(2)
        assertNull(rig.trial("other slot",target).failure)
        assertEquals(listOf(41),rig.sent)
    }
    @Test fun reviewScopeUsesOnlyTheOriginalListing238()=runBlocking {
        val rig=Rig()
        val row=rig.selected(Entry(41)).single()
        val token=CardScope47.open(rig.wire,listOf(row),rig.visit)
        assertNotNull(CardScope47.visit238(token,row))
        rig.changed(1)
        assertFalse(rig.manager.rawSlotCurrent236(row.storageId,CardScope47.visit238(token,row)))
        val next=CardScope47.open(rig.wire,listOf(row),rig.manager.rawVisit236())
        assertNull(CardScope47.visit238(token,row))
        assertTrue(rig.manager.rawSlotCurrent236(row.storageId,CardScope47.visit238(next,row)))
    }
    @Test fun currentProtectionAndWireAreStillChecked()=runBlocking {
        val rig=Rig()
        val target=rig.selected(Entry(41))
        assertNull(rig.trial("stable",target).failure)
        assertEquals(listOf(41),rig.sent)
        rig.catalog[41]=Entry(41,protected=1)
        assertNotNull(rig.trial("protected",target).failure)
        assertTrue(rig.sent.isEmpty())
        assertNotNull(CardDeletion.check(target.single(),target.single().copy(protectionStatus=null)))
        rig.catalog.clear()
        assertNotNull(rig.trial("missing",target).failure)
        assertTrue(rig.sent.isEmpty())
        rig.session++
        assertNotNull(rig.trial("new session",target).failure)
        assertTrue(rig.sent.isEmpty())
        assertTrue(rig.checked.isEmpty())
    }
    @Test fun verifyBothThenRecheckEach()=runBlocking {
        val rig=Rig()
        val j=Entry(42)
        val r=Entry(41,raw=true)
        val originals=rig.selected(r,j)
        check(!RawJpegPairing.plan(originals).isEmpty)
        rig.catalog[j.id]=j.copy(protected=1)
        assertNotNull(rig.trial("paired protected",originals).failure)
        assertTrue(rig.sent.isEmpty())
        rig.catalog[j.id]=j.copy(fraction=2)
        assertNotNull(rig.trial("paired changed",originals).failure)
        assertTrue(rig.sent.isEmpty())
        val weak=originals.map { it.copy(captureProof158=null) }
        assertNotNull(rig.trial("weak roster conflict in observed pair",weak).failure)
        assertTrue(rig.sent.isEmpty())
        rig.catalog[j.id]=j
        rig.onCheck={ h->if(rig.checked.size==3)rig.catalog[h]=r.copy(parent=124) }
        assertNotNull(rig.trial("weak roster change after preflight",weak).failure)
        assertTrue(rig.sent.isEmpty())
        rig.onCheck={}
        rig.catalog[r.id]=r
        val single=rig.trial("explicit raw only",listOf(originals.first()),strict=true)
        assertEquals(listOf(r.id),single.deleted)
        assertEquals(listOf(r.id),rig.checked)
        assertEquals(listOf(r.id,j.id),rig.trial("pair stable",originals).deleted)
        assertEquals(listOf(r.id,j.id,r.id,j.id),rig.checked)
        rig.onCheck={ h->if(rig.checked.size==3)rig.catalog[h]=r.copy(parent=124) }
        assertNotNull(rig.trial("change after preflight",originals).failure)
        assertTrue(rig.sent.isEmpty())
        rig.catalog[r.id]=r
        rig.onCheck={ h->if(rig.checked.size==4)rig.catalog[h]=j.copy(parent=124) }
        assertEquals(listOf(r.id),rig.trial("change after first irreversible response",originals).deleted)
        assertEquals(listOf(r.id),rig.sent)
    }
    @Test fun failStopOnSecondItem()=runBlocking {
        val rig=Rig()
        val target=rig.selected(Entry(41),Entry(42),Entry(43))
        rig.rejected+=42
        assertEquals(listOf(41),rig.trial("device busy",target).deleted)
        assertEquals(listOf(41,42),rig.sent)
        rig.rejected.clear()
        rig.catalog[42]=Entry(42,parent=20)
        assertEquals(listOf(41),rig.trial("second replaced",target).deleted)
        assertEquals(listOf(41),rig.sent)
        assertEquals(listOf(41,42),rig.checked)
    }

    @Test fun evidenceDisappears()=runBlocking {
        val rig=Rig()
        val raw=Entry(41,parent=0,raw=true)
        val j=Entry(42,parent=0)
        val mistakes=mutableListOf<String>()
        val list=rig.selected(raw,j)
        check(list.all{it.captureTimeMillis!=null && it.captureProof158==null && it.size==567L})
        check(!RawJpegPairing.plan(list).isEmpty)
        for(b in listOf(j.copy(missing=true),j.copy(length=0),j.copy(missing=true,length=0))) {
            val less=rig.selected(raw,b)
            println("observed newJpegTime="+less[1].captureTimeMillis+" size="+less[1].size+" pair="+RawJpegPairing.plan(less).jpegOfRaw)
            for(t in listOf(list.drop(1),list)) {
                val label="missing="+b.missing+" length="+b.length+" pair="+(t.size==2)
                val result=rig.trial(label,t)
                if(rig.sent.isNotEmpty() || result.deleted.isNotEmpty() ||
                    result.failure?.contains("刷新")!=true) mistakes+=label
            }
        }
        assertTrue(mistakes.toString(),mistakes.isEmpty())
    }

    @Test fun originallyUndatedPhotoIsStillSupported()=runBlocking {
        val rig=Rig()
        val entry=Entry(45,parent=0,missing=true)
        val list=rig.selected(entry)
        assertNull(list.single().captureTimeMillis)
        assertNull(list.single().captureProof158)
        assertEquals(listOf(entry.id),rig.trial("no timestamp throughout",list).deleted)
        assertEquals(listOf(entry.id),rig.sent)
        rig.catalog[45]=entry.copy(missing=false)
        assertEquals(listOf(entry.id),rig.trial("timestamp later available",list).deleted)
        assertEquals(listOf(entry.id),rig.sent)
        rig.catalog[45]=entry.copy(length=0)
        assertNotNull(rig.trial("undated photo lost known size",list).failure)
        assertTrue(rig.sent.isEmpty())
    }
}
