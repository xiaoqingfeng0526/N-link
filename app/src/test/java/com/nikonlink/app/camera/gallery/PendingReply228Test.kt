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
class PendingReply228Test {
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
    // Interrupt the reply to the fourth publication, after prioritizing 46.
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
        val media=Files216().also { it.fault=kind }
        if(kind=="dual")media.failures=1
        if(kind!="rollback")media.published={throw java.io.IOException("provider reply lost after publish")}
        val pause228=kind.startsWith("pause")
        val entered=CompletableDeferred<Unit>()
        val releasePublish=java.util.concurrent.CountDownLatch(1)
        if(pause228)media.published={
            entered.complete(Unit)
            check(releasePublish.await(10,java.util.concurrent.TimeUnit.SECONDS))
            if(kind.startsWith("pauseTimeout"))throw java.io.IOException("response lost while paused")
            throw CancellationException("response lost while paused")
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
        val manager=fresh(ctx)
        val worker=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        fun field(n:String)=TransferManager::class.java.getDeclaredField(n).apply{isAccessible=true}
        field("scope").set(manager,worker)
        field("historyDao").set(manager,db.transferHistoryDao())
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
            if(kind=="dual"){
                val f=java.io.File(ctx.cacheDir,"DSC_0043.NEF")
                val d=ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN)
                d.putShort(0x4949).putShort(42).putInt(8).putShort(3)
                d.putShort(0x112).putShort(3).putInt(1).putInt(1)
                d.putShort(0x201).putShort(4).putInt(1).putInt(96)
                d.putShort(0x202).putShort(4).putInt(1).putInt(6)
                d.position(96)
                d.put(byteArrayOf(-1,-40,1,2,-1,-39))
                f.writeBytes(d.array())
                val file=CameraFile(43,f.name,f.length(),0xb103,17,CameraFileFormat.RAW,2048L)
                val result=manager.saveAutomatic(f,file,f.name,AutoOutput(true,true,null))
                println("DUAL228 result=$result writes="+media.attempts+" deletes="+media.requests)
                assertTrue(result is TransferManager.SaveOutcome.Failed && result.reason.contains("JPEG 已保存"))
                assertEquals(listOf("DSC_0043.JPG",f.name),media.attempts)
                assertEquals(1,media.completed.size)
                assertTrue(media.requests.isEmpty())
                return
            }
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
            if(pause228){
                withTimeout(6000){entered.await()}
                manager.pause()
                withTimeout(5000){manager.transferState.first{it is TransferState.Paused}}
                releasePublish.countDown()
                withTimeout(5000){while(manager.queue.value.any{it.status==TransferTaskStatus.DOWNLOADING})delay(30)}
                val expectedState=when {
                    kind=="pauseRollback" -> TransferTaskStatus.PENDING
                    kind.endsWith("Missing") -> TransferTaskStatus.FAILED
                    else -> TransferTaskStatus.COMPLETED
                }
                assertEquals(expectedState,manager.queue.value.single{it.file.handle==43}.status)
                manager.resume()
            }
            withTimeout(18000){while(manager.queue.value.any{it.waiting212()})delay(30)}
            fun heads()=media.completed.map{it.inputStream().use{file->file.read()}}
            val expected=listOf(41,46,42,43,44,45)
            val states=manager.queue.value.map{it.file.handle to it.status}
            val history=db.transferHistoryDao().getCompletedRecords().map{it.fileHandle}.sorted()
            println("COMMIT226 kind="+kind+" published="+heads()+" reads="+reads.size+" rows="+states+" db="+history+" files="+files())
            println("INSERTS226 "+kind+" "+media.attempts)
            println("AUDIT228 "+kind+" deletes="+media.requests+" attempts="+media.attempts.size+" raw="+reads.size+" completion="+heads())
            assertEquals(18,reads.size)
            val retry=kind=="rollback" || kind=="pauseRollback"
            val uncertain=kind.endsWith("Missing") || kind in listOf("owner","bytes","missing","moved","generation","ambiguous")
            assertEquals(if(retry)7 else 6,media.attempts.size)
            if(kind=="ambiguous" || retry || kind=="race"){
                assertEquals(1,media.requests.size)
                val request=media.requests.single()
                assertTrue(request.startsWith("visible=false"))
                for(key in listOf("is_pending","_id","owner_package_name","relative_path","_display_name","mime_type","generation_modified"))
                    assertTrue(key,request.contains("$key=?"))
            }else assertTrue(media.requests.isEmpty())
            if(uncertain){
                assertEquals(listOf(43),states.filter{it.second==TransferTaskStatus.FAILED}.map{it.first})
                assertTrue(manager.queue.value.single{it.file.handle==43}.failReason.orEmpty().contains("状态不明"))
                assertNull(db.transferHistoryDao().getByHandle(43))
                val key=checkNotNull(rows.single{it.file.handle==43}.automatic?.captureReceipt)
                assertFalse(ctx.getSharedPreferences("capture_intake_receipts",0).all.toString().contains(key))
                manager.retryFailed()
                delay(250)
                assertEquals(6,media.attempts.size)
                assertEquals(if(kind=="ambiguous")5 else 6,media.completed.size)
            }else{
                assertEquals(expected,heads())
                assertEquals((41..46).toList(),history)
                assertTrue(states.all{it.second==TransferTaskStatus.COMPLETED})
            }
        } finally {
            releasePublish.countDown()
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
        var fault=""
        val meta=linkedMapOf<Uri,ContentValues>()
        var queries=0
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
            meta[u]=ContentValues(v!!)
            files[u]=file
            names[u]=v!!.getAsString("_display_name")
            with(org.robolectric.Shadows.shadowOf(context!!.contentResolver)){
                registerOutputStream(u,file.outputStream())
                registerInputStreamSupplier(u){file.inputStream()}
            }
            return u
        }
        override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int {
            check(v!!.getAsInteger("is_pending")==0)
            val target=uri.lastPathSegment=="303"
            if(target && fault=="pauseRollback")published?.invoke()
            if(target && fault in listOf("rollback","ambiguous","race"))throw java.io.IOException("unpublished")
            completed.add(files.getValue(uri))
            if(target && fault=="bytes")files.getValue(uri).let{file->val b=file.readBytes();b[15]=4;file.writeBytes(b)}
            if(target && fault=="zero")return 0
            if(target)published?.invoke()
            return 1
        }
        override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor =
            MatrixCursor(requireNotNull(p)).apply {
                val target=uri.lastPathSegment=="303"
                if(target && (fault=="missing" || fault.endsWith("Missing")))throw SecurityException("denied")
                if(target)queries++
                files[uri]?.let{f->addRow(p.map {k-> when(k) {
                "_id"->uri.lastPathSegment!!.toLong()
                "owner_package_name"->if(target&&fault=="owner")"other" else context!!.packageName
                "relative_path"->if(target&&fault=="moved")"DCIM/Other/" else meta.getValue(uri).getAsString(k).trimEnd('/')+"/"
                "mime_type"->meta.getValue(uri).getAsString(k)
                "generation_modified"->if(target&&fault=="generation")queries.toLong() else 11L
                "_display_name"->names[uri]
                "_size"->f.length()
                "is_pending"->if(f in completed)0 else 1
                else->null
            }})} }
        val requests=java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int {
            requests.add("visible="+(files[uri] in completed)+" where="+s)
            if(fault=="race")completed.add(files.getValue(uri))
            return if((fault=="rollback" || fault=="pauseRollback") && files[uri] !in completed && s?.contains("is_pending=?")==true)1 else 0
        }
    }
    val size=2*1024*1024+137
    @Test fun pausePublished228()=runBlocking {trial("pauseOk")}
    @Test fun pauseUnknown228()=runBlocking {trial("pauseMissing")}
    @Test fun timeoutPublished228()=runBlocking {trial("pauseTimeoutOk")}
    @Test fun timeoutUnknown228()=runBlocking {trial("pauseTimeoutMissing")}
    @Test fun pauseRolledBack228()=runBlocking {trial("pauseRollback")}
    @Test fun dual228()=runBlocking {trial("dual")}
    @Test fun lostReply228()=runBlocking {trial("lostReply")}
    @Test fun zero228()=runBlocking {trial("zero")}
    @Test fun missing228()=runBlocking {trial("missing")}
    @Test fun owner228()=runBlocking {trial("owner")}
    @Test fun bytes228()=runBlocking {trial("bytes")}
    @Test fun moved228()=runBlocking {trial("moved")}
    @Test fun rollback228()=runBlocking {trial("rollback")}
    @Test fun ambiguous228()=runBlocking {trial("ambiguous")}
    @Test fun race228()=runBlocking {trial("race")}
    @Test fun generation228()=runBlocking {trial("generation")}
}
