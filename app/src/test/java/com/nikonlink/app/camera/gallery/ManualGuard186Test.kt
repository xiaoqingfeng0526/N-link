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
class ManualGuard186Test {
    private var jpeg=false
    private fun data(parent:Int=123,stamp:String="20241212T120000.1"):ByteArray {
        val b=ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(1).putShort((if(jpeg)0x3801 else 0xb103).toShort()).putShort(0).putInt(16384)
        b.position(38)
        b.putInt(parent)
        b.position(52)
        for(s in listOf((if(jpeg)"DSC_0001.JPG" else "DSC_0001.NEF"),stamp)) {
            b.put((s.length+1).toByte())
            b.put(s.toByteArray(Charsets.UTF_16LE))
            b.putShort(0)
        }
        return b.array().copyOf(b.position())
    }
    // Fake USB object. Identical ObjectInfo and length but a different payload after remount.
    private suspend fun trial(kind:String) {
        jpeg=kind.startsWith("jpg")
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
            override fun getType(uri:Uri)=if(jpeg)"image/jpeg" else "image/x-nikon-nef"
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
                MatrixCursor(requireNotNull(p)).apply {addRow(arrayOf<Any>(saved.size().toLong(),(if(jpeg)"DSC_0001.JPG" else "DSC_0001.NEF"),0))}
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
        val next=if(kind.endsWith("same"))old else fresh
        coEvery { port.getPartialObject(42,any(),any(),any(),any()) } coAnswers {
            val off=arg<Int>(1)
            offsets+=off
            if(replay && kind.endsWith("wifi"))throw java.io.IOException("simulated primary failure")
            if(!replay && off!=0)throw kotlinx.coroutines.CancellationException("pause")
            val src=if(replay)next else old
            arg<OutputStream>(3).write(src,off,minOf(arg<Int>(2),if(replay)src.size-off else 8192))
            duringWrite?.invoke()
            byteArrayOf()
        }
        val alternative=mockk<com.nikonlink.app.device.ptp.PtpSessionManager>{
            every{isConnected()} returns kind.endsWith("wifi")
        }
        val manager=spyk(TransferManager(ctx,alternative,port,
            mockk(),mockk(relaxed=true),mockk(),mockk {every { wifiFrequencyMhz } returns MutableStateFlow(0)},
            mockk {every { usbIntakeOnly } returns true;every { usbChunkMiB } returns 1;every { downloadQuality } returns "original";every { usbIntakeEpoch45 } returns MutableStateFlow(0L) },
            mockk(relaxed=true),mockk(),mockk(relaxed=true),mockk(relaxed=true),mockk()))
        every { manager.usbBody47() } answers {UsbBody47(session,rawHash47("test"))}
        val file=checkNotNull(manager.fetchPhotoByHandle(42))
        val id=captureFile(file,"usb:60001")
        val plan=AutoOutput(false,true,null,preserveOriginal=true,originalDestination="dcim",
            captureFingerprint=id.fingerprint,captureReceipt=checkNotNull(id.durableKey),captureEpoch=0,usbSession45=session)
        val directory=java.io.File(ctx.cacheDir,"n-link_transfer").apply{mkdirs()}
        val bootstrap=java.io.File(directory,"tmp_42.bin").apply { writeBytes(old) }
        var task=TransferTask(file,TransferTaskStatus.DOWNLOADING,bootstrap,automatic=null,destination62="dcim")
        val read=TransferManager::class.java.getDeclaredMethod("downloadOnce",TransferTask::class.java,
            kotlin.coroutines.Continuation::class.java).apply {isAccessible=true}
        suspend fun once():TransferResult=kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn { c ->
            read.invoke(manager,task,c)
        }

        val first=once()
        check(first is TransferResult.Cancelled) { "$kind first $first $offsets" }
        val part=checkNotNull(task.tempFile)
        check(part!=bootstrap && bootstrap.readBytes().contentEquals(old))
        check(part.readBytes().contentEquals(old.copyOf(8192))&&inserts==0)
        replay=true
        offsets.clear()
        if(kind.endsWith("wifi")){
            clearMocks(alternative,answers=false)
        }else if(kind.endsWith("inflight")){
            duringWrite={session++}
        }else if(kind.endsWith("restart")){
            task=task.copy()
        }else if(!kind.endsWith("same")){
           if(kind.endsWith("card")){
               val key="cardEvent55"
               (TransferManager::class.java.getDeclaredField(key).apply{isAccessible=true}.get(manager) as java.util.concurrent.atomic.AtomicLong).incrementAndGet()
           }else session++
        }
        if(kind.endsWith("full"))part.writeBytes(old)
        val result=once()
        val out=saved.toByteArray()
        val splice=out.contentEquals(old.copyOf(8192)+fresh.copyOfRange(8192,fresh.size))
        println("REAL186 $kind $result resumed=$offsets insert=$inserts commit=$commits length="+out.size+" splice=$splice exact="+out.contentEquals(next)+" fullOld="+out.contentEquals(old))
        if(kind.endsWith("same")){
            check(result is TransferResult.Success&&commits==1&&inserts==1)
            check(out.contentEquals(old)&&offsets.first()==8192)
        }else if(kind.endsWith("restart")){
            check(result is TransferResult.Success&&commits==1&&inserts==1)
            check(out.contentEquals(fresh)&&offsets.first()==0)
            check(part.readBytes().contentEquals(old.copyOf(8192)))
        }else{
            check(result is TransferResult.Failed && result.sourceChanged166 && inserts==0 && commits==0 && out.isEmpty())
            if(kind.endsWith("wifi")){
                check(result.reason.contains("跨连接") && part.readBytes().contentEquals(old.copyOf(8192)))
                verify(exactly=1){ alternative.isConnected() }
                confirmVerified(alternative)
            }else if(!kind.endsWith("inflight"))check(offsets.isEmpty())
        }
        check(bootstrap.readBytes().contentEquals(old))
    }
    @Test fun alternateOnlineIsNotProof()=runBlocking{ trial("jpg-wifi") }
    @Test fun prefetchSurvivesPauseOnlyForSameOwner(){
        val dir=java.io.File(RuntimeEnvironment.getApplication().cacheDir,"parts186").apply{mkdirs()}
        val f=CameraFile(77,"n.nef",123L,0xb103,1)
        val task=TransferTask(f,TransferTaskStatus.PENDING)
        val part=task.reserveManual186(dir).apply{writeText("prefix")}
        val next=task.copy()
        check(next.bindManual186(dir)!=part && task.bindManual186(dir)===part)
        val other=checkNotNull(next.tempFile).apply{writeText("other")}
        discardParts132(dir,listOf(task),emptyList())
        check(!part.exists() && other.readText()=="other")
    }
    @Test fun inFlight()=runBlocking{ trial("nef-inflight") }
    @Test fun newTask()=runBlocking{ trial("jpg-restart") }
    @Test fun sameTicket()=runBlocking{ trial("jpg-same") }
    @Test fun jpgChange()=runBlocking{ trial("jpg-session") }
    @Test fun jpgCard()=runBlocking{ trial("jpg-card") }
    @Test fun nefChange()=runBlocking{ trial("nef-session") }
    @Test fun nefCard()=runBlocking{ trial("nef-card") }
    @Test fun nefComplete()=runBlocking{ trial("nef-full") }
}
