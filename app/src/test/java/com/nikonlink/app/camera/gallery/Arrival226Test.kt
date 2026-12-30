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
class Arrival226Test {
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
    // Fourth publication after promoting 46 must survive a later history write failure.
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
        val studio=kind.startsWith("auto")
        val media=Files216()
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
            reads.add("$session/$h/$off/$n")
            if(h==41&&off==1048576){begun.complete(Unit);withTimeout(10_000L){release.await()}}
            var done=0
            while(done<n) {
                val block=ByteArray(minOf(n-done,65536)) { (h+((off+done+it) shr 16)).toByte() }
                dest.write(block);done+=block.size
            }
            byteArrayOf()
        }
        val db=androidx.room.Room.inMemoryDatabaseBuilder(ctx,com.nikonlink.app.shared.data.NLinkDatabase::class.java).allowMainThreadQueries().build()
        val store=FinishStore(ctx,com.nikonlink.app.shared.common.AppSettings(ctx)).also{it.database=db}
        store.configureAuto(AutoStudio(enabled=studio,source=StudioSource.ORIGINAL,delivery=AutoDelivery11.FULL))
        check(store.intakeState().first.enabled==studio)
        val lock=FinishStore::class.java.getDeclaredField("exportMutex").apply{isAccessible=true}.get(store) as kotlinx.coroutines.sync.Mutex
        lock.lock()

        fun fresh(context:android.content.Context)=TransferManager(context,mockk { every { isConnected() } returns false },port,
            mockk {every{isConnected()} returns false},com.nikonlink.app.camera.data.TransferRepository(db.transferHistoryDao()),mockk(),mockk {every { wifiFrequencyMhz } returns MutableStateFlow(0)},
            mockk {every { captureFormat } returns if(studio)"JPEG" else "NEF";every { savePath } returns "dcim"; every { usbIntakeOnly } returns true;every { usbChunkMiB } returns 1;every { downloadQuality } returns "original";every { usbIntakeEpoch45 } returns MutableStateFlow(0L) },
            mockk(relaxed=true),mockk(),mockk(relaxed=true),store,mockk{every{shootingState} returns MutableStateFlow(com.nikonlink.app.capture.ShootingState.IDLE)})
        val manager=fresh(ctx)
        val worker=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        fun field(n:String)=TransferManager::class.java.getDeclaredField(n).apply{isAccessible=true}
        field("scope").set(manager,worker)
        field("historyDao").set(manager,db.transferHistoryDao())
        val failures=java.util.concurrent.atomic.AtomicInteger()
        val sourceMap=object:java.util.concurrent.ConcurrentHashMap<String,StudioPhoto>() {
            override fun put(key:String,value:StudioPhoto):StudioPhoto? {
                if(value.name=="DSC_0043.NEF"&&kind!="autoDb"&&
                    Thread.currentThread().stackTrace.any{it.className==FinishStore::class.java.name&&it.methodName.startsWith("arrive")}){
                    failures.incrementAndGet()
                    if(kind.endsWith("Cancel")) throw CancellationException("display cancelled")
                    error("only test failed film delivery")
                }
                return super.put(key,value)
            }
        }
        FinishStore::class.java.getDeclaredField("filmSources").apply{isAccessible=true}.set(store,sourceMap)
        if(kind=="autoDb")db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail226 BEFORE INSERT ON studio_jobs WHEN NEW.name='DSC_0043.NEF' BEGIN SELECT RAISE(ABORT,'auto ticket rejected 43'); END")
        val messages=java.util.concurrent.CopyOnWriteArrayList<String>()
        worker.launch(start=CoroutineStart.UNDISPATCHED) {manager.message.collect{messages.add(it)}}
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
            release.complete(Unit)
            withTimeout(18000){while(manager.queue.value.any{it.waiting212()})delay(30)}
            val jobs=store.studio.pendingProgress47()
            val published=if(studio)jobs.map{java.io.File(Uri.parse(it.source).path!!)}else media.completed.toList()
            val heads=published.map{it.inputStream().use{stream->stream.read()}}
            val expected=(41..46).toList()
            val states=manager.queue.value.map{it.file.handle to it.status}
            val failed=states.filter{it.second==TransferTaskStatus.FAILED}.map{it.first}
            println("ARRIVE226 "+kind+" published="+heads+" failed="+failed+" reads="+reads.size+" thrown="+failures.get()+" jobs="+jobs.size+" film="+store.film.value.film.size+" parts="+files())
            if(kind=="autoDb"){
                assertTrue(messages.none{it.contains("未能刷新胶片列表")})
                assertEquals(listOf(43),failed)
                assertEquals(expected-43,heads.sorted())
                assertTrue(manager.queue.value.single{it.file.handle==43}.failReason.orEmpty().isNotEmpty())
                val key=checkNotNull(rows.single{it.file.handle==43}.automatic?.captureReceipt)
                assertFalse(ctx.getSharedPreferences("capture_intake_receipts",0).all.toString().contains(key))
                db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail226")
                manager.retryFailed()
                withTimeout(9000){while(manager.queue.value.any{it.status!=TransferTaskStatus.COMPLETED})delay(30)}
                val restored=store.studio.pendingProgress47()
                println("ARRIVE226 autoDb restored="+restored.map{it.name}+" reads="+reads.size)
                assertEquals(6,restored.distinctBy{it.source}.size)
                assertEquals(6,restored.size)
            }else{
                assertEquals(expected,heads.sorted())
                assertEquals(1,failures.get())
                assertEquals(18,reads.size)
                assertTrue(states.all{it.second==TransferTaskStatus.COMPLETED})
                assertEquals(if(studio)6 else 0,jobs.size)
                assertEquals(5,store.film.value.film.size)
                withTimeout(2000L){while(messages.none{it.contains("未能刷新胶片列表")})delay(10)}
                assertEquals(1,messages.count{it.contains("DSC_0043.NEF")&&it.contains("未能刷新胶片列表")})
            }
            assertTrue(files().isEmpty())
        } finally {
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
        var failures=0
        val attempts=java.util.concurrent.CopyOnWriteArrayList<String>()
        val completed=java.util.concurrent.CopyOnWriteArrayList<java.io.File>()
        val files=linkedMapOf<Uri,java.io.File>()
        val names=linkedMapOf<Uri,String>()
        override fun onCreate()=true
        override fun getType(uri:Uri)="image/x-nikon-nef"
        override fun insert(arg:Uri,v:ContentValues?):Uri? {
            val name=checkNotNull(v).getAsString("_display_name")
            attempts.add(name)
            if(failures>0&&name=="DSC_0043.NEF"){failures--;return null}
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
            check(v!!.getAsInteger("is_pending")==0);completed.add(files.getValue(uri));if(completed.size==4)published?.invoke();return 1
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
    @Test fun displayError()=runBlocking{trial("receive")}
    @Test fun displayCancel()=runBlocking{trial("receiveCancel")}
    @Test fun autoAfterCommit()=runBlocking{trial("auto")}
    @Test fun autoAfterCommitCancel()=runBlocking{trial("autoCancel")}
    @Test fun autoTicketDenied()=runBlocking{trial("autoDb")}
}
