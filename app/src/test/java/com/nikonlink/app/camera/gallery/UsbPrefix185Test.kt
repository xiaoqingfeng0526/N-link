package com.nikonlink.app.camera.gallery

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import com.nikonlink.app.device.usb.UsbPtpManager
import io.mockk.*
import java.io.ByteArrayOutputStream
import java.io.OutputStream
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
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowStatFs

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class UsbPrefix185Test {
    private fun data(parent:Int=123,stamp:String="20241212T120000.1"):ByteArray {
        val b=ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(1).putShort(0xb103.toShort()).putShort(0).putInt(16384)
        b.position(38)
        b.putInt(parent)
        b.position(52)
        for(s in listOf("DSC_0001.NEF",stamp)) {
            b.put((s.length+1).toByte())
            b.put(s.toByteArray(Charsets.UTF_16LE))
            b.putShort(0)
        }
        return b.array().copyOf(b.position())
    }
    // Fake USB object. Identical ObjectInfo and length but a different payload after remount.
    private suspend fun trial(kind:String) {
        val ctx=RuntimeEnvironment.getApplication()
        ShadowStatFs.registerStats(Environment.getExternalStorageDirectory().absolutePath,50000,40000,40000)
        val old=ByteArray(16384){(it*7+1).toByte()}
        val fresh=ByteArray(old.size){(it*3+92).toByte()}
        val insertUri=Uri.parse("content://media/external/images/media/198")
        val saved=ByteArrayOutputStream()
        var inserts=0
        var commits=0
        val provider=object:ContentProvider() {
            override fun onCreate()=true
            override fun getType(uri:Uri)="image/x-nikon-nef"
            override fun insert(arg:Uri,v:ContentValues?):Uri {
                inserts++
                return insertUri
            }
            override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int=error("no deletion")
            override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int {
                commits++
                return 1
            }
            override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor =
                MatrixCursor(requireNotNull(p)).apply {addRow(arrayOf<Any>(saved.size().toLong(),"DSC_0001.NEF",0))}
        }
        provider.attachInfo(ctx,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",provider)
        val resolver=org.robolectric.Shadows.shadowOf(ctx.contentResolver)
        resolver.registerOutputStream(insertUri,saved)
        resolver.registerInputStreamSupplier(insertUri){saved.toByteArray().inputStream()}
        val port=mockk<UsbPtpManager>()
        every { port.isConnected() } returns true
        var session=7
        val device=MutableStateFlow(com.nikonlink.app.device.usb.UsbCameraInfo("fake",1,2,"unit","60001"))
        every { port.sessionGeneration } answers { session }
        every { port.deviceInfo } returns device
        every { port.previewActive } returns false
        every { port.isFocusing } returns true
        var replay=false
        coEvery { port.getObjectInfo(42) } coAnswers { data(parent=if(replay && kind=="proof")124 else 123) }
        val offsets=mutableListOf<Int>()
        var duringWrite:(()->Unit)?=null
        val next=if(kind=="same")old else fresh
        coEvery { port.getPartialObject(42,any(),any(),any(),any()) } coAnswers {
            val off=arg<Int>(1)
            offsets+=off
            if(!replay && off!=0)throw kotlinx.coroutines.CancellationException("pause")
            val src=if(replay)next else old
            arg<OutputStream>(3).write(src,off,minOf(arg<Int>(2),if(replay)src.size-off else 8192))
            duringWrite?.invoke()
            byteArrayOf()
        }
        val manager=TransferManager(ctx,mockk { every { isConnected() } returns false },port,
            mockk(),mockk(relaxed=true),mockk(),mockk {every { wifiFrequencyMhz } returns MutableStateFlow(0)},
            mockk {every { usbIntakeOnly } returns true;every { usbChunkMiB } returns 1;every { downloadQuality } returns "original";every { usbIntakeEpoch45 } returns MutableStateFlow(0L) },
            mockk(relaxed=true),mockk(),mockk(relaxed=true),mockk(relaxed=true),mockk())
        val file=checkNotNull(manager.fetchPhotoByHandle(42))
        val id=captureFile(file,"usb:60001")
        val plan=AutoOutput(false,true,null,preserveOriginal=true,originalDestination="dcim",
            captureFingerprint=id.fingerprint,captureReceipt=checkNotNull(id.durableKey),captureEpoch=0,usbSession45=session)
        val directory=java.io.File(ctx.cacheDir,"n-link_transfer").apply{mkdirs()}
        val part=usbTicketFile46(directory,null)
        val task=TransferTask(file,TransferTaskStatus.DOWNLOADING,part,automatic=plan)
        val read=TransferManager::class.java.getDeclaredMethod("downloadOnce",TransferTask::class.java,
            kotlin.coroutines.Continuation::class.java).apply {isAccessible=true}
        suspend fun once():TransferResult=kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn { c ->
            read.invoke(manager,task,c)
        }
        val first=once()
        println("prefix185 first kind=$kind result=$first part="+part.length()+" offsets="+offsets)
        assertTrue(first is TransferResult.Cancelled)
        assertArrayEquals(old.copyOf(8192),part.readBytes())
        assertEquals(0,inserts)
        if(kind=="full")part.writeBytes(old)
        replay=true
        offsets.clear()
        if(kind=="body")device.value=device.value.copy(serialNumber="other")
        if(kind=="epoch" || kind=="card"){
            val key=if(kind=="epoch")"cameraEpoch" else "cardEvent55"
            (TransferManager::class.java.getDeclaredField(key).apply{isAccessible=true}.get(manager) as java.util.concurrent.atomic.AtomicLong).incrementAndGet()
        }else if(kind!="same")session++
        if(kind=="during"){
            duringWrite={
                (TransferManager::class.java.getDeclaredField("cardEvent55").apply{isAccessible=true}.get(manager) as java.util.concurrent.atomic.AtomicLong).incrementAndGet()
            }
        }
        val other=java.io.File(ctx.filesDir,"unrelated.nef").apply {writeBytes(old)}
        val resumed=when(kind){
            "restart"->task.copy()
            "foreign"->task.copy(tempFile=other)
            else->task
        }
        val result=if(resumed===task)once() else
            kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<TransferResult>{ c ->read.invoke(manager,resumed,c)}
        assertArrayEquals(old,other.readBytes())
        if(kind=="restart" || kind=="foreign")assertArrayEquals(old.copyOf(8192),part.readBytes())
        val output=saved.toByteArray()
        println("prefix185 resume kind=$kind result=$result writes=$inserts/$commits offsets=$offsets bytes="+output.size+
            " old="+output.contentEquals(old)+" next="+output.contentEquals(next)+
            " splice="+output.contentEquals(old.copyOfRange(0,8192)+fresh.copyOfRange(8192,16384)))
        if(kind in setOf("body","proof","during")){
            assertTrue(result is TransferResult.Failed)
            assertEquals(0,inserts)
            if(kind!="during")assertTrue(offsets.isEmpty())
        }else{
            assertTrue(result is TransferResult.Success)
            assertEquals(1,inserts);assertEquals(1,commits)
            assertArrayEquals(next,output)
            assertEquals(if(kind=="same")8192 else 0,offsets.first())
        }
    }
    @Test fun sameSession()=runBlocking {trial("same")}
    @Test fun otherCamera()=runBlocking {trial("body")}
    @Test fun changedSession()=runBlocking {trial("session")}
    @Test fun changedEpoch()=runBlocking {trial("epoch")}
    @Test fun changedCard()=runBlocking {trial("card")}
    @Test fun cardChangedDuringRead()=runBlocking {trial("during")}
    @Test fun proofChangedBeforeResume()=runBlocking {trial("proof")}
    @Test fun reconstructedQueueCannotAdoptOrDeleteAnotherPart()=runBlocking {trial("restart")}
    @Test fun foreignFileIsNotAPart()=runBlocking {trial("foreign")}
    @Test fun fullPart()=runBlocking {trial("full")}
}
