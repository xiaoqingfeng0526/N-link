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
class ManualReceipt166Test {
    private fun data(parent:Int=123,stamp:String="20241212T120000.1"):ByteArray {
        val b=ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(1).putShort(0x3801).putShort(0).putInt(567)
        b.position(38)
        b.putInt(parent)
        b.position(52)
        for(s in listOf("DSC_0001.JPG",stamp)) {
            b.put((s.length+1).toByte())
            b.put(s.toByteArray(Charsets.UTF_16LE))
            b.putShort(0)
        }
        return b.array().copyOf(b.position())
    }
    private suspend fun trial(label:String,current:ByteArray?,weakRequest:Boolean=false,connectedWifi:Boolean=false,queue:Boolean=false) {
        val ctx=RuntimeEnvironment.getApplication()
        ShadowStatFs.registerStats(Environment.getExternalStorageDirectory().absolutePath,50000,40000,40000)
        val bytes=byteArrayOf(-1,-40,-1)+ByteArray(564)
        val uri=Uri.parse("content://media/external/images/media/139")
        val saved=ByteArrayOutputStream()
        var inserts=0
        var commits=0
        val provider=object:ContentProvider() {
            override fun onCreate()=true
            override fun getType(uri:Uri)="image/jpeg"
            override fun insert(arg:Uri,v:ContentValues?):Uri {
                inserts++
                return uri
            }
            override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int=error("no deletion")
            override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int {
                commits++
                return 1
            }
            override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor =
                MatrixCursor(requireNotNull(p)).apply {addRow(arrayOf<Any>(saved.size().toLong(),"DSC_0001.JPG",0))}
        }
        provider.attachInfo(ctx,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",provider)
        val resolver=org.robolectric.Shadows.shadowOf(ctx.contentResolver)
        resolver.registerOutputStream(uri,saved)
        resolver.registerInputStreamSupplier(uri){saved.toByteArray().inputStream()}
        val port=mockk<UsbPtpManager>()
        every { port.isConnected() } returns true
        every { port.sessionGeneration } returns 7
        every { port.previewActive } returns false
        var calls=0
        coEvery { port.getObjectInfo(42) } coAnswers { if(calls++==0)data() else current }
        var transfers=0
        coEvery { port.getPartialObject(42,0,any(),any(),any()) } coAnswers {
            transfers++
            arg<OutputStream>(3).write(bytes)
            byteArrayOf()
        }
        val alternative=mockk<com.nikonlink.app.device.ptp.PtpSessionManager> { every { isConnected() } returns connectedWifi }
        val manager=spyk(TransferManager(ctx,alternative,port,
            mockk(),mockk(relaxed=true),mockk(),mockk {every { wifiFrequencyMhz } returns MutableStateFlow(0)},
            mockk { every { usbIntakeOnly } returns true;every { usbChunkMiB } returns 1;every { downloadQuality } returns "original" },
            mockk(relaxed=true),mockk(),mockk(relaxed=true),mockk(relaxed=true),mockk()))
        every { manager.usbBody47() } returns UsbBody47(7,rawHash47("test"))
        val observed=checkNotNull(manager.fetchPhotoByHandle(42))
        val req=if(weakRequest)observed.copy(captureProof158=null) else observed
        val result:Any=if(!queue)manager.downloadPhoto(req,destination62="dcim") else {
            val task=TransferTask(req,TransferTaskStatus.DOWNLOADING,destination62="dcim")
            val method=TransferManager::class.java.getDeclaredMethod("runTask",TransferTask::class.java,
                kotlin.coroutines.Continuation::class.java).apply{isAccessible=true}
            kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Unit>{ continuation ->
                method.invoke(manager,task,continuation)
            }
            assertEquals(TransferTaskStatus.FAILED,task.status)
            assertTrue(task.failReason.orEmpty().contains("来源已变化"))
            verify(exactly=0) { alternative.isConnected() }
            task.status
        }
        val receipt=manager.rawPairs47.source(uri)
        println("usb166 $label source=${req.captureProof158} received=${receipt?.source?.jpeg?.captureProof158} transfers=$transfers inserts=$inserts commits=$commits bytes=${saved.size()} result=$result")
        assertEquals(1,transfers)
        if(label.startsWith("accept")) {
            assertTrue(result is TransferResult.Success)
            assertArrayEquals(bytes,saved.toByteArray())
            assertEquals(1,inserts)
            assertEquals(1,commits)
            if(current==null || label.contains("no link"))assertNull(receipt) else assertEquals("123:20241212T120000.1",receipt?.source?.jpeg?.captureProof158)
        } else {
            assertNull(receipt)
            assertEquals(0,inserts)
            assertEquals(0,commits)
            if(!queue){
                assertTrue(result is TransferResult.Failed)
                assertTrue((result as TransferResult.Failed).reason.contains("来源已变化"))
            }
        }
    }
    @Test fun unchanged()=runBlocking {trial("accept stable",data())}
    @Test fun weakRequestFreshEvidence()=runBlocking {trial("accept weak roster",data(),true)}
    @Test fun distinctDirectory()=runBlocking {trial("directory",data(parent=124))}
    @Test fun differentFraction()=runBlocking {trial("fraction",data(stamp="20241212T120000.9"))}
    @Test fun unknownReadStillSavesWithoutTicket()=runBlocking {trial("accept no proof",null)}
    @Test fun noFallbackOrAutomaticRetry()=runBlocking {trial("queued",data(parent=124),connectedWifi=true,queue=true)}
    @Test fun lostOptionalEvidenceStillSavesWithoutTicket()=runBlocking {trial("accept no link",data(parent=0))}
    @Test fun differentSecond()=runBlocking {trial("second",data(stamp="20241212T120001.1"))}
}
