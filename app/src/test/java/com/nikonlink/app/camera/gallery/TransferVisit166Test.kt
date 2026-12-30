package com.nikonlink.app.camera.gallery

import android.os.Looper
import androidx.lifecycle.viewModelScope
import com.nikonlink.app.shared.data.PhotoMarkEntity
import com.nikonlink.app.device.model.ConnectionState
import com.nikonlink.app.device.usb.UsbConnectionState
import com.nikonlink.app.capture.ShootingState
import io.mockk.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class TransferVisit166Test {
    private val j=CameraFile(42,"DSC_0042.JPG",567L,0x3801,1,CameraFileFormat.JPEG,1734000000000L,
        captureProof158="123:20241212T120000.1")
    private val r=j.copy(handle=41,format=CameraFileFormat.RAW,formatCode=0xb103,fileName="DSC_0042.NEF")
    private val extra=j.copy(handle=97,fileName="DSC_0097.JPG")
    private val card=listOf(r,j)
    private val old=IntakeWire(IntakeChannel.USB,3)
    private var link:IntakeWire?=old
    private val marks=MutableStateFlow(emptyList<PhotoMarkEntity>())
    private val calls=mutableListOf<Pair<Boolean,List<Int>>>()
    private var page:List<CameraFile>?=null
    private var wait:CompletableDeferred<Unit>?=null
    private var catalog=card
    private var event236=0L
    private fun load():TransferViewModel {
        val manager=mockk<TransferManager>(relaxed=true)
        every { manager.transferState } returns MutableStateFlow(TransferState.Idle)
        every { manager.queue } returns MutableStateFlow(emptyList())
        every { manager.removedFromCard } returns MutableSharedFlow()
        every { manager.thumbnailUpgrades } returns MutableSharedFlow()
        every { manager.hasActiveSession() } answers { link!=null }
        every { manager.albumUsbGeneration() } answers { link?.connection as? Int }
        every { manager.deletionWire47() } answers { link }
        every { manager.rawVisit236() } answers { link?.let { ManualEpoch186(it,4L,event236) } }
        every { manager.rawSlotCurrent236(any(),any()) } answers {
            val visit=secondArg<ManualEpoch186?>()
            visit!=null && visit.wire==link && visit.camera==4L && visit.card==event236
        }
        coEvery { manager.fetchPhotoListDetailed(any(),any()) } coAnswers {
            val emit=firstArg<((List<CameraFile>)->Unit)?>()
            page?.let { emit?.invoke(it) }
            wait?.await()
            TransferManager.PhotoListFetch(catalog,catalog.size,0,true)
        }
        coEvery { manager.queryDownloadedHandles(any()) } returns emptySet()
        coEvery { manager.deleteFiles(any(),any(),any(),any()) } coAnswers {
            calls+=thirdArg<Boolean>() to firstArg<List<CameraFile>>().map { it.handle }
            CardDeleteResult(emptyList(),"mock stop")
        }
        return TransferViewModel(RuntimeEnvironment.getApplication(),manager,
            mockk{every {events} returns MutableSharedFlow()},
            mockk(relaxed=true){every {connectionState} returns MutableStateFlow(ConnectionState.FULLY_CONNECTED)},
            mockk(relaxed=true){
                every {usbState} returns MutableStateFlow(UsbConnectionState.CONNECTED)
                every {events} returns MutableSharedFlow()
            },mockk(relaxed=true),mockk(relaxed=true),
            mockk(relaxed=true){every {observeAll()} returns marks},
            mockk {
                every {captureEvents} returns MutableSharedFlow()
                every {shootingState} returns MutableStateFlow(ShootingState.IDLE)
            },mockk(relaxed=true))
    }
    private fun awaitState(tag:String, expect:()->Boolean){
        repeat(240) {
            shadowOf(Looper.getMainLooper()).idle()
            if(expect())return
            Thread.sleep(10)
        }
        fail("state timeout: "+tag)
    }
    private fun handles(vm:TransferViewModel)=vm.cardDeletionTargets().map{it.handle}
    private fun raw(vm:TransferViewModel)=vm.rawDeleteTargets166().map{it.handle}
    private fun log(vm:TransferViewModel,name:String){
        println("VM166 "+name+" selected="+vm.selectedHandles.value+" broad="+handles(vm)+" raw="+raw(vm)+" mock="+calls)
    }
    private fun accept(vm:TransferViewModel,rawOnly:Boolean,expect:List<Int>){
        val plan=if(rawOnly)vm.rawDeleteTargets166() else vm.cardDeletionTargets()
        val n=calls.size
        assertEquals(expect,plan.map{it.handle})
        assertTrue(vm.deleteSelected(plan,rawOnly,old,vm.deletionVisit166))
        awaitState("confirmed"){calls.size>n}
        assertEquals(rawOnly to expect,calls.last())
    }

    @Test fun queryAndConfirmFollowTheSameSelection(){
        val vm=load()
        try {
            vm.setAlbumVisible(true)
            awaitState("merged"){vm.uiPhotos.value.singleOrNull()?.pairedJpegHandle==42 && vm.listingWire47()==old}
            vm.toggleSelection(41)
            accept(vm,false,listOf(41,42))
            accept(vm,true,listOf(41))
            val visit=vm.deletionVisit166
            val oldPlan=vm.cardDeletionTargets()
            val oldRaw=vm.rawDeleteTargets166()
            vm.setPhotoFilter(PhotoFilter.RAW)
            awaitState("rawOnly"){vm.uiPhotos.value==listOf(r)}
            log(vm,"filtered")
            assertTrue(handles(vm).isEmpty())
            assertFalse(vm.deleteSelected(oldPlan,false,old,visit))
            assertFalse(vm.deleteSelected(oldRaw,true,old,visit))
            vm.clearSelection()
            vm.selectAllFiltered()
            accept(vm,false,listOf(41))
            vm.setPhotoFilter(PhotoFilter.ALL)
            awaitState("all"){vm.uiPhotos.value.singleOrNull()?.pairedJpegHandle==42}
            assertTrue(handles(vm).isEmpty())
            log(vm,"raw to pair")
            vm.clearSelection()
            vm.toggleGroupSelection(listOf(41))
            accept(vm,false,listOf(41,42))
            link=null
            assertTrue(handles(vm).isEmpty())
            assertTrue(raw(vm).isEmpty())
            assertFalse(vm.deleteSelected(oldPlan,false,old,visit))
            link=old.copy(connection=4)
            assertFalse(vm.deleteSelected(oldRaw,true,old,visit))
            assertEquals(4,calls.size)
            vm.onCameraReadyChanged(false)
            assertTrue(vm.selectedHandles.value.isEmpty())
            log(vm,"reconnected")
        }finally{vm.viewModelScope.cancel()}
    }
    @Test fun pageAndRebuild(){
        for(changed in listOf(false,true)){
            val vm=load()
            try {
                page=card
                wait=CompletableDeferred()
                catalog=listOf(extra,if(changed)r.copy(captureProof158=null) else r,j)
                vm.setAlbumVisible(true)
                awaitState("page"){vm.uiPhotos.value.singleOrNull()?.pairedJpegHandle==42}
                assertTrue(vm.selectedHandles.value.isEmpty())
                vm.setDragSelection(setOf(41))
                assertTrue(vm.cardDeletionTargets().isEmpty())
                wait!!.complete(Unit)
                awaitState("page2"){vm.listingWire47()==old && vm.uiPhotos.value.size==2}
                assertEquals(if(changed)emptySet<Int>() else setOf(41),vm.selectedHandles.value)
                log(vm,"proofLost="+changed)
                if(changed){
                    assertTrue(vm.cardDeletionTargets().isEmpty())
                    assertTrue(vm.rawDeleteTargets166().isEmpty())
                    assertFalse(vm.deleteSelected(card,false,old,vm.deletionVisit166))
                }else accept(vm,false,listOf(41,42))
            }finally{vm.viewModelScope.cancel()}
        }
        assertEquals(1,calls.size)
    }
    @Test fun markedAndUnmarked(){
        val vm=load()
        try {
            vm.setAlbumVisible(true)
            awaitState("ready"){vm.listingWire47()==old && vm.uiPhotos.value.singleOrNull()?.pairedJpegHandle==42}
            marks.value=listOf(PhotoMarkEntity(storageId=j.storageId,objectHandle=j.handle,fileName=j.fileName,fileSize=j.size,captureTime=j.captureTimeMillis!!))
            vm.setAlbum(AlbumSource.MARKED)
            awaitState("marked"){vm.uiPhotos.value==listOf(j)}
            vm.selectAllMarked()
            accept(vm,false,listOf(42))
            accept(vm,true,listOf(41))
            val before=vm.rawDeleteTargets166()
            marks.value=emptyList()
            awaitState("unmarked"){vm.uiPhotos.value.isEmpty()}
            assertFalse(vm.deleteSelected(before,true,old,vm.deletionVisit166))
            assertEquals(2,calls.size)
            log(vm,"mark removed")
            vm.setAlbum(AlbumSource.CAMERA)
            awaitState("back"){vm.uiPhotos.value.singleOrNull()?.pairedJpegHandle==42}
            assertTrue(vm.selectedHandles.value.isEmpty())
            vm.toggleSelection(41)
            accept(vm,true,listOf(41))
            log(vm,"back to camera")
        }finally{vm.viewModelScope.cancel()}
    }

    @Test fun obsoleteConfirmation(){
        val vm=load()
        try {
            vm.setAlbumVisible(true)
            awaitState("ready"){vm.listingWire47()==old && vm.uiPhotos.value.singleOrNull()?.pairedJpegHandle==42}
            vm.toggleSelection(41)
            val plan=vm.cardDeletionTargets()
            val rawPlan=vm.rawDeleteTargets166()
            val visit=checkNotNull(vm.deletionVisit166)
            vm.setAlbumVisible(false)
            val a=vm.deleteSelected(plan,false,old,visit)
            val b=vm.deleteSelected(rawPlan,true,old,visit)
            shadowOf(Looper.getMainLooper()).idle()
            log(vm,"view gone confirmed="+a+"/"+b)
            assertTrue(calls.isEmpty())
            assertFalse(a || b)
            vm.setAlbumVisible(true)
            awaitState("returned"){vm.listingWire47()==old && vm.cardDeletionTargets()==plan}
            assertFalse(vm.deleteSelected(plan,false,old,visit))
            assertFalse(vm.deleteSelected(rawPlan,true,old,visit))
            val epoch=vm.deletionVisit166
            vm.clearSelection()
            vm.toggleSelection(41)
            assertFalse(vm.deleteSelected(plan,false,old,epoch))
            assertFalse(vm.deleteSelected(plan,false,old))
            assertTrue(calls.isEmpty())
            accept(vm,false,listOf(41,42))
            accept(vm,true,listOf(41))
            log(vm,"fresh visit")

        }finally{vm.viewModelScope.cancel()}
    }

    @Test fun sameConnectionCardChangeAfterPrompt238(){
        val vm=load()
        try {
            vm.setAlbumVisible(true)
            awaitState("pair"){ vm.listingWire47()==old && vm.uiPhotos.value.singleOrNull()?.pairedJpegHandle==42 }
            vm.toggleSelection(41)
            val both=vm.cardDeletionTargets()
            val only=vm.rawDeleteTargets166()
            assertEquals(2,both.size)
            assertEquals(1,only.size)
            val prompt=vm.deletionVisit166
            assertNotNull(prompt)
            event236++
            assertFalse(vm.deleteSelected(both,false,old,prompt))
            assertFalse(vm.deleteSelected(only,true,old,prompt))
            assertTrue(calls.isEmpty())
        } finally {vm.viewModelScope.cancel()}
    }
    @Test fun cardTapCannotRefreshAStalePick236(){
        val vm=load()
        fun visit()=vm.rawSelectionVisit236(vm.rawCardTargets47())
        try {
            vm.setAlbumVisible(true)
            awaitState("pair"){vm.listingWire47()==old && vm.uiPhotos.value.singleOrNull()?.pairedJpegHandle==42}
            vm.toggleSelection(41)
            assertEquals(listOf(r),vm.rawCardTargets47())
            assertEquals(0L,visit()?.card)
            event236=1L
            assertNull(visit())
            val update=vm.javaClass.getDeclaredMethod("loadPhotos",Boolean::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,Boolean::class.javaPrimitiveType).apply{isAccessible=true}
            update.invoke(vm,true,true,true)
            awaitState("silent"){vm.listingWire47()==old}
            assertEquals(setOf(41),vm.selectedHandles.value)
            assertNull(visit())
            vm.clearSelection()
            vm.setDragSelection(setOf(41))
            assertEquals(1L,visit()?.card)
            vm.clearSelection()
            marks.value=listOf(PhotoMarkEntity(storageId=j.storageId,objectHandle=j.handle,fileName=j.fileName,fileSize=j.size,captureTime=j.captureTimeMillis!!))
            vm.setAlbum(AlbumSource.MARKED)
            awaitState("marked"){vm.uiPhotos.value==listOf(j)}
            vm.selectAllMarked()
            assertEquals(listOf(r),vm.rawCardTargets47())
            assertEquals(1L,visit()?.card)
            event236=2L
            assertNull(visit())
            assertTrue(calls.isEmpty())
        }finally{vm.viewModelScope.cancel()}
    }
}
