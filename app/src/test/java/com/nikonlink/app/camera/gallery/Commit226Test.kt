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
class Commit226Test {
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
        val studio=kind=="auto"
        val saved=CompletableDeferred<Unit>()
        val proceed=java.util.concurrent.CountDownLatch(1)
        val media=Files216().also{it.failures=when(kind){"insert"->1;"twice"->2;else->0};if(kind=="pause")it.published={
            saved.complete(Unit)
            check(proceed.await(10L,java.util.concurrent.TimeUnit.SECONDS))
        }}
        // Fault only the first receipt after item 43 becomes visible. The cold
        // replay must not infer success from handle-only transfer history.
        val fail=java.util.concurrent.atomic.AtomicInteger()
        val commits=java.util.concurrent.atomic.AtomicInteger()
        if(kind=="receiptOnce" || kind=="receiptTwice") media.published={fail.set(1)}
        val prefs=ctx.getSharedPreferences("capture_intake_receipts",0)
        val context228=object:android.content.ContextWrapper(ctx) {
            val intercept=object:android.content.SharedPreferences by prefs {
                override fun edit():android.content.SharedPreferences.Editor {
                    if(fail.compareAndSet(1,2))throw IllegalStateException("first receipt unavailable")
                    val delegate=prefs.edit()
                    if(!fail.compareAndSet(2,3))return delegate
                    return object:android.content.SharedPreferences.Editor by delegate {
                        override fun putString(key:String?, value:String?):android.content.SharedPreferences.Editor {
                            delegate.putString(key,value)
                            return this
                        }
                        override fun commit():Boolean {
                            commits.incrementAndGet()
                            return kind!="receiptTwice" && delegate.commit()
                        }
                    }
                }
            }
            override fun getSharedPreferences(n:String,mode:Int):android.content.SharedPreferences =
                if(n=="capture_intake_receipts")intercept else super.getSharedPreferences(n,mode)
        }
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
        val manager=fresh(if(kind.startsWith("receipt"))context228 else ctx)
        val worker=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        fun field(n:String)=TransferManager::class.java.getDeclaredField(n).apply{isAccessible=true}
        field("scope").set(manager,worker)
        field("historyDao").set(manager,db.transferHistoryDao())
        if(kind=="history")db.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail226 BEFORE INSERT ON transfer_history WHEN NEW.file_handle=43 BEGIN SELECT RAISE(ABORT,'blocked history row 43'); END")

        val messages=java.util.concurrent.CopyOnWriteArrayList<String>()
        val notices=worker.launch(start=CoroutineStart.UNDISPATCHED){manager.message.collect { messages.add(it) }}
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
            if(kind=="pause"){
                withTimeout(6000){saved.await()}
                manager.pause()
                withTimeout(5000){manager.transferState.first{it is TransferState.Paused}}
                proceed.countDown()
                withTimeout(5000){while(manager.queue.value.any{it.status==TransferTaskStatus.DOWNLOADING})delay(30)}
                manager.resume()
            }
            withTimeout(18000){while(manager.queue.value.any{it.waiting212()})delay(30)}
            fun heads()=media.completed.map{it.inputStream().use{file->file.read()}}
            val expected=listOf(41,46,42,43,44,45)
            val states=manager.queue.value.map{it.file.handle to it.status}
            val history=db.transferHistoryDao().getCompletedRecords().map{it.fileHandle}.sorted()
            println("COMMIT226 kind="+kind+" published="+heads()+" reads="+reads.size+" rows="+states+" db="+history+" files="+files())
            println("INSERTS226 "+kind+" "+media.attempts)
            assertEquals(if(kind=="insert" || kind=="twice")7 else 6,media.attempts.size)
            assertEquals(18,reads.size) // save retry reuses the already complete private part
            if(kind=="twice"){
                assertEquals(expected.filterNot{it==43},heads())
                assertEquals(listOf(43),states.filter{it.second==TransferTaskStatus.FAILED}.map{it.first})
                assertNull(db.transferHistoryDao().getByHandle(43))
                val key=checkNotNull(rows.single{it.file.handle==43}.automatic?.captureReceipt)
                assertFalse(ctx.getSharedPreferences("capture_intake_receipts",0).all.toString().contains(key))
                assertTrue(files().isEmpty())
                manager.retryFailed()
                withTimeout(9000){while(manager.queue.value.any{it.status!=TransferTaskStatus.COMPLETED})delay(30)}
                assertEquals(expected.filterNot{it==43}+43,heads())
                assertEquals(21,reads.size)
                assertEquals(8,media.attempts.size)
                assertNotNull(db.transferHistoryDao().getByHandle(43))
                println("RETRY226 "+heads()+" attempts="+media.attempts.size+" reads="+reads.size)
                return
            }
            assertEquals(expected,heads())
            assertTrue(states.all{it.second==TransferTaskStatus.COMPLETED})
            assertTrue(files().isEmpty())
            assertEquals(if(kind=="history")expected.filterNot{it==43}.sorted() else expected.sorted(),history)
            manager.retryFailed()
            notify(41..46)
            delay(480)
            assertEquals(expected,heads())
            assertEquals(18,reads.size)
            if(kind.startsWith("receipt")){
                assertEquals(1,commits.get())
                val key=checkNotNull(rows.single{it.file.handle==43}.automatic?.captureReceipt)
                val durable=kind=="receiptOnce"
                assertEquals(durable,prefs.all.toString().contains(key))
                assertEquals(!durable,messages.any{"收片记录不完整" in it})
                println("RECEIPT228 "+kind+" durable="+durable+" warning="+messages.count{"收片记录不完整" in it})
            }
            if(kind=="history" || kind=="receiptOnce") {
                // New manager, fresh SharedPreferencesImpl read from the real XML file.
                // No queue rows, cached seen set or local copy of the old manager.
                observer.cancelAndJoin()
                val path=java.io.File(ctx.applicationInfo.dataDir,"shared_prefs/capture_intake_receipts.xml")
                assertTrue("no XML at "+path,path.isFile)
                val loaded=Class.forName("android.app.SharedPreferencesImpl")
                    .getDeclaredConstructor(java.io.File::class.java,Int::class.javaPrimitiveType)
                    .apply{isAccessible=true}.newInstance(path,0) as android.content.SharedPreferences
                val ctx2=object:android.content.ContextWrapper(ctx){
                    override fun getSharedPreferences(n:String,mode:Int)=if(n=="capture_intake_receipts")loaded else super.getSharedPreferences(n,mode)
                }
                val task=rows.single{it.file.handle==43}
                val key=checkNotNull(task.automatic?.captureReceipt)
                assertTrue(path.readText().contains(key))
                assertTrue(loaded.all.toString().contains(key))
                if(kind=="history")assertNull(db.transferHistoryDao().getByHandle(43))
                else assertNotNull(db.transferHistoryDao().getByHandle(43))
                session++
                val second=fresh(ctx2)
                field("scope").set(second,worker)
                field("historyDao").set(second,db.transferHistoryDao())
                second.enqueueCameraIntake(CameraIntakeOrigin.CAPTURE, listOf(task.file),captureDownload=true,usbSession45=session)
                delay(250L)
                println("COLD226 xml="+path.length()+" replay="+second.queue.value.size+" reads="+reads.size)
                assertTrue(second.queue.value.isEmpty())
                assertEquals(18,reads.size)
                // Same object metadata on another body cannot borrow this receipt.
                device.value=device.value.copy(serialNumber="60002")
                second.enqueueCameraIntake(CameraIntakeOrigin.CAPTURE,listOf(task.file),captureDownload=true,usbSession45=session)
                withTimeout(5000){while(second.queue.value.none{it.status==TransferTaskStatus.COMPLETED})delay(20)}
                assertEquals(21,reads.size)
                assertEquals(expected+43,heads())
                println("NEWBODY226 replay="+second.queue.value.map{it.status}+" reads="+reads.size)
            }
        } finally {
            proceed.countDown()
            release.complete(Unit)
            println("$kind status="+statuses+" reads="+reads+" n="+roster.get()+" rows="+manager.queue.value.map{it.file.handle to it.status})
            observer.cancelAndJoin()
            notices.cancelAndJoin()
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
    @Test fun failedIndexAfterPublishing()=runBlocking{trial("history")}
    @Test fun pauseAfterPublishing()=runBlocking{trial("pause")}
    @Test fun retryRealFailure()=runBlocking{trial("insert")}
    @Test fun genuineFailureWaitsForRetry()=runBlocking{trial("twice")}
    @Test fun recoverCaptureReceiptAfterPublish()=runBlocking{trial("receiptOnce")}
    @Test fun failedReceiptRetryWarnsWithoutPublishingTwice()=runBlocking{trial("receiptTwice")}
    @Test fun control()=runBlocking{trial("normal")}
}
