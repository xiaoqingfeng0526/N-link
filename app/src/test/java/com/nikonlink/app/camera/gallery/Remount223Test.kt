package com.nikonlink.app.camera.gallery

import com.nikonlink.app.device.usb.*
import com.nikonlink.app.device.ptp.PtpConstants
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
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.ui.transfer.arriving212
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
@org.robolectric.annotation.SQLiteMode(org.robolectric.annotation.SQLiteMode.Mode.NATIVE)
class Remount223Test {
    private fun data(h:Int,parent:Int=123,stamp:String="20241212T1200$h.1"):ByteArray {
        val b=ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(1).putShort(0xb103.toShort()).putShort(0).putInt(size)
        b.position(38)
        b.putInt(parent)
        b.position(52)
        for(s in listOf("DSC_00$h.NEF",stamp)) {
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
        val port=mockk<UsbPtpManager>()
        val state=MutableStateFlow(UsbConnectionState.CONNECTED)
        val events=MutableSharedFlow<UsbPtpEvent>(extraBufferCapacity=100)
        every { port.isConnected() } answers { state.value==UsbConnectionState.CONNECTED }
        every { port.usbState } returns state
        every { port.events } returns events
        var session=7
        val device=MutableStateFlow(com.nikonlink.app.device.usb.UsbCameraInfo("fake",1,2,"unit","60001"))
        every { port.sessionGeneration } answers { session }
        every { port.deviceInfo } returns device
        every { port.previewActive } returns false
        every { port.isFocusing } returns (kind!="prefix")
        every { port.warmingUp } returns false
        every { port.lastFrameLatencyMs } returns 0L
        every { port.frameBudget } returns mockk { every{congested} returns false }
        val cards=java.util.concurrent.CopyOnWriteArrayList(listOf(40))
        val roster=java.util.concurrent.atomic.AtomicInteger()
        fun encode(keys:Collection<Int>)=ByteBuffer.allocate(4+4*keys.size).order(ByteOrder.LITTLE_ENDIAN).apply{
            putInt(keys.size);keys.forEach{putInt(it)}
        }.array()
        coEvery {port.sendCommandWithData(any(),any(),any(),any(),any(),any())} coAnswers {
            when(arg<Int>(0)){
                PtpConstants.OP_GET_STORAGE_IDS->encode(listOf(1))
                PtpConstants.OP_GET_OBJECT_HANDLES->{roster.incrementAndGet();encode(cards.toList())}
                else->error("expected roster")
            }
        }
        val studio=kind=="auto"
        val replaced=java.util.concurrent.atomic.AtomicBoolean()
        val late=java.util.concurrent.CopyOnWriteArrayList<Int>()
        val saved=CompletableDeferred<Unit>()
        val proceed=java.util.concurrent.CountDownLatch(1)
        val media=Files216().also{if(kind=="prefix")it.published={
            saved.complete(Unit)
            check(proceed.await(10L,java.util.concurrent.TimeUnit.SECONDS))
        }}
        media.attachInfo(ctx,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",media)
        val reads=java.util.concurrent.CopyOnWriteArrayList<String>()
        val begun=CompletableDeferred<Unit>()
        val release=CompletableDeferred<Unit>()
        coEvery { port.getObjectInfo(any()) } coAnswers { data(arg<Int>(0)) }
        coEvery { port.getPartialObject(any(),any(),any(),any(),any()) } coAnswers {
            val h=arg<Int>(0)
            val off=arg<Int>(1)
            val dest=arg<OutputStream>(3)
            val n=minOf(arg<Int>(2),size-off)
            val after=replaced.get()
            if(after)late.add(h)
            reads.add("$session/$h/$off/$n")
            if(h==41&&off==1048576){begun.complete(Unit);withTimeout(10_000L){release.await()}}
            var done=0
            while(done<n) {
                val block=ByteArray(minOf(n-done,65536)) { (h+(if(after)100 else 0)+((off+done+it) shr 16)).toByte() }
                dest.write(block);done+=block.size
            }
            byteArrayOf()
        }
        val db=androidx.room.Room.inMemoryDatabaseBuilder(ctx,com.nikonlink.app.shared.data.NLinkDatabase::class.java).allowMainThreadQueries().build()
        val store=FinishStore(ctx,com.nikonlink.app.shared.common.AppSettings(ctx)).also{it.database=db}
        store.configureAuto(AutoStudio(enabled=studio,source=StudioSource.ORIGINAL,delivery=AutoDelivery11.FULL))
        val generation=store.intakeState().first.generation
        check(store.intakeState().first.enabled==studio)
        val lock=FinishStore::class.java.getDeclaredField("exportMutex").apply{isAccessible=true}.get(store) as kotlinx.coroutines.sync.Mutex
        lock.lock()

        val manager=TransferManager(ctx,mockk { every { isConnected() } returns false },port,
            mockk {every{isConnected()} returns false},mockk(relaxed=true),mockk(),mockk {every { wifiFrequencyMhz } returns MutableStateFlow(0)},
            mockk {every { captureFormat } returns if(studio)"JPEG" else "NEF";every { savePath } returns "dcim"; every { usbIntakeOnly } returns true;every { usbChunkMiB } returns 1;every { downloadQuality } returns "original";every { usbIntakeEpoch45 } returns MutableStateFlow(0L) },
            mockk(relaxed=true),mockk(),mockk(relaxed=true),store,mockk{every{shootingState} returns MutableStateFlow(com.nikonlink.app.capture.ShootingState.IDLE)})
        val worker=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val history=java.util.concurrent.CopyOnWriteArrayList<String>()
        fun field(n:String)=TransferManager::class.java.getDeclaredField(n).apply{isAccessible=true}
        field("scope").set(manager,worker)

        val observer=worker.launch {
            kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Unit> { cont->
                TransferManager::class.java.getDeclaredMethod("observeUsbIntake45",kotlin.coroutines.Continuation::class.java)
                    .apply{isAccessible=true}.invoke(manager,cont)
            }
        }
        val statuses=java.util.concurrent.CopyOnWriteArrayList<String>()
        worker.launch {manager.usbIntakeStatus.collect { statuses.add(it.name);println("status="+it+" notice="+manager.usbIntakeNotice.value) }}
        suspend fun online()=withTimeout(6000L) {manager.usbIntakeStatus.first{it==UsbIntakeStatus.LISTENING}}
        suspend fun notify(ids:IntRange) {
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(3))
            for(i in ids) events.emit(UsbPtpEvent(PtpConstants.EVENT_OBJECT_ADDED,i,listOf(i)))
        }
        val parts=java.io.File(ctx.cacheDir,"n-link_transfer")
        fun files()=parts.listFiles().orEmpty().map{it.name to it.length()}
        try {
            online()
            cards.addAll(41..46)
            notify(41..46)
            withTimeout(12_000L){while(!begun.isCompleted){notify(40..40);delay(210)}}
            val rows=manager.queue.value
            check(rows.size==6)
            println("before "+kind+" rows="+rows.map{it.file.handle}+" parts="+files())
            val last=rows.single{it.file.handle==46}
            assertTrue(manager.prioritize218(last))
            val old=requireNotNull(manager.scope212())
            if(kind=="cancel"){
                state.value=UsbConnectionState.DISCONNECTED
                withTimeout(5000){manager.usbIntakeStatus.first{it==UsbIntakeStatus.WAITING}}
                manager.cancelAll()
                withTimeout(5000){while(manager.queue.value.isNotEmpty()||files().isNotEmpty())delay(30)}
                session++
                state.value=UsbConnectionState.CONNECTED
                online()
                notify(41..46)
                delay(620)
                println("cancel + reconnect files="+files()+" reads="+reads+" queue="+manager.queue.value.size)
                assertEquals(2,reads.size)
                assertTrue(manager.queue.value.isEmpty()&&media.completed.isEmpty())
                return
            }
            if(kind=="prefix"){
                release.complete(Unit)
                withTimeout(6000L){
                    saved.await()
                    while(files().count{it.first.startsWith("next_")&&it.second==size.toLong()}!=2) delay(30)
                }
                println("published 41, prefetched parts="+files())
            }
            val slot = when(kind) { "other" -> 2; "zero" -> 0; "unknown" -> -1; else -> 1 }
            replaced.set(kind!="other")
            for(code in listOf(CaptureAcquisition.STORE_REMOVED,CaptureAcquisition.STORE_ADDED))
                events.emit(UsbPtpEvent(code,1,if(kind=="missing")emptyList() else listOf(slot)))
            withTimeout(5000){while((manager.scope212()?.card?:0)<old.card+2)delay(30)}
            assertFalse(manager.prioritize218(last))
            proceed.countDown()
            release.complete(Unit)
            withTimeout(26000){while(manager.queue.value.any{it.waiting212()})delay(100)}
            val jobs=store.studio.pendingProgress47()
            val stored=if(studio)jobs.map{java.io.File(Uri.parse(it.source).path!!)} else media.completed.toList()
            val lead=stored.map{it.inputStream().use{stream->stream.read()}}
            println("REMOUNT223 "+kind+" old="+old+" current="+manager.scope212()+" heads="+lead+
                " jobs="+jobs.size+" media="+media.completed.size+" attempts="+late+" parts="+files())
            if(kind=="other") {
                assertEquals((41..46).toList(),lead)
                assertTrue(files().isEmpty())
                return
            }
            val wanted = if(kind=="prefix") listOf(41) else emptyList()
            assertEquals("new card bytes under old ticket "+lead,wanted,lead)
            assertTrue("no further calls on new card "+late,late.isEmpty())
            check(manager.queue.value.count{it.status==TransferTaskStatus.FAILED}==6-wanted.size)
            val n=reads.size
            manager.retryFailed()
            delay(550)
            withTimeout(8000L){while(manager.queue.value.any{it.waiting212()})delay(30)}
            check(manager.queue.value.count{it.status==TransferTaskStatus.FAILED}==6-wanted.size)
            assertEquals(n,reads.size)
            if(kind=="prefix")assertEquals(41,media.completed.single().inputStream().use{it.read()})
            if(kind=="only"||kind=="auto"){
                val tick=roster.get()
                withTimeout(10000L){while(roster.get()<=tick){notify(40..40);delay(150)}}
                delay(300)
                cards.add(47)
                notify(47..47)
                withTimeout(9000){while(!late.contains(47)){notify(40..40);delay(150)}}
                withTimeout(9000){while(manager.queue.value.any{it.waiting212()})delay(100)}
                val next=if(studio)store.studio.pendingProgress47().map{java.io.File(Uri.parse(it.source).path!!)} else media.completed.toList()
                val heads=next.map{it.inputStream().use{stream->stream.read()}}
                println("new ticket "+kind+" heads="+heads+" reads="+late)
                assertEquals(listOf(147),heads)
            }
            assertTrue(files().isEmpty())
        } finally {
            proceed.countDown()
            release.complete(Unit)
            println("$kind status="+statuses+" reads="+reads+" n="+roster.get()+" rows="+manager.queue.value.map{it.file.handle to it.status})
            observer.cancelAndJoin()
            worker.coroutineContext.job.cancelAndJoin()
            store.editorScope.coroutineContext.job.cancelAndJoin()
            lock.unlock();db.close();FinishProgress47.reconcile(emptyList(),true)
        }
    }
    class Files216:ContentProvider(){
        var published:(()->Unit)?=null
        val completed=java.util.concurrent.CopyOnWriteArrayList<java.io.File>()
        val files=linkedMapOf<Uri,java.io.File>()
        val names=linkedMapOf<Uri,String>()
        override fun onCreate()=true
        override fun getType(uri:Uri)="image/x-nikon-nef"
        override fun insert(arg:Uri,v:ContentValues?):Uri {
            val u=android.content.ContentUris.withAppendedId(arg,files.size.toLong()+300L)
            val file=java.io.File(context!!.filesDir,"test-"+files.size+".nef")
            files[u]=file
            names[u]=v!!.getAsString("_display_name")
            with(org.robolectric.Shadows.shadowOf(context!!.contentResolver)){
                registerOutputStream(u,file.outputStream())
                registerInputStreamSupplier(u){file.inputStream()}
            }
            return u
        }
        override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int {
            check(v!!.getAsInteger("is_pending")==0);completed.add(files.getValue(uri));published?.invoke();return 1
        }
        override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor =
            MatrixCursor(requireNotNull(p)).apply { files[uri]?.let{f->addRow(p.map {k-> when(k) {
                "_display_name"->names[uri]
                "_size"->f.length()
                "is_pending"->if(f in completed)0 else 1
                else->null
            }})} }
        override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int=error("unexpected delete")
    }
    val size=2*1024*1024+137
    @Test fun cancelDuringDisconnect()=runBlocking {trial("cancel")}
    @Test fun receiveOnly()=runBlocking {trial("only")}
    @Test fun zeroId()=runBlocking {trial("zero")}
    @Test fun missingId()=runBlocking {trial("missing")}
    @Test fun unknownId()=runBlocking {trial("unknown")}
    @Test fun otherSlot()=runBlocking {trial("other")}
    @Test fun prefetchedAndPublished()=runBlocking {trial("prefix")}
    @Test fun automated()=runBlocking {trial("auto")}
}
