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
class WeakReceipt234Test {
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
        var changedCard=false
        val device=MutableStateFlow(com.nikonlink.app.device.usb.UsbCameraInfo("fake",1,2,"unit",when(kind){
            "empty"->""; "zero"->"00000"; "unknown"->"unknown"; "nil"->"null"; "auto","seed","legacy","slot"->"00000"; else->"60001"
        }))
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
        val media=Files216()

        media.attachInfo(ctx,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",media)
        val reads=java.util.concurrent.CopyOnWriteArrayList<String>()
        val begun=CompletableDeferred<Unit>()
        val release=CompletableDeferred<Unit>()
        coEvery { port.getObjectInfo(any()) } coAnswers { data(arg<Int>(0), if(kind=="weak")0 else 123) }
        coEvery { port.getPartialObject(any(),any(),any(),any(),any()) } coAnswers {
            val h=arg<Int>(0)
            val off=arg<Int>(1)
            val dest=arg<OutputStream>(3)
            val n=minOf(arg<Int>(2),size-off)
            reads.add("$session/$h/$off/$n")
            if(h==41&&off==1048576){begun.complete(Unit);withTimeout(10_000L){release.await()}}
            var done=0
            while(done<n) {
                val block=ByteArray(minOf(n-done,65536)) { (h+((off+done+it) shr 16)+(if((session>7||changedCard)&&kind!="valid")1 else 0)).toByte() }
                dest.write(block);done+=block.size
            }
            byteArrayOf()
        }
        fun open()=androidx.room.Room.databaseBuilder(ctx,com.nikonlink.app.shared.data.NLinkDatabase::class.java,"normal234.db").allowMainThreadQueries().build()
        var db=open()
        var store=FinishStore(ctx,com.nikonlink.app.shared.common.AppSettings(ctx)).also{it.database=db}
        store.configureAuto(AutoStudio(enabled=studio,source=StudioSource.ORIGINAL,delivery=AutoDelivery11.FULL))
        check(store.intakeState().first.enabled==studio)
        val lock=FinishStore::class.java.getDeclaredField("exportMutex").apply{isAccessible=true}.get(store) as kotlinx.coroutines.sync.Mutex
        lock.lock()

        fun fresh(context:android.content.Context)=TransferManager(context,mockk { every { isConnected() } returns false },port,
            mockk {every{isConnected()} returns false},com.nikonlink.app.camera.data.TransferRepository(db.transferHistoryDao()),mockk(),mockk {every { wifiFrequencyMhz } returns MutableStateFlow(0)},
            mockk {every { captureFormat } returns if(studio)"JPEG" else "NEF";every { savePath } returns "dcim"; every { usbIntakeOnly } returns true;every { usbChunkMiB } returns 1;every { downloadQuality } returns "original";every { usbIntakeEpoch45 } returns MutableStateFlow(0L) },
            mockk(relaxed=true),mockk(),mockk(relaxed=true),store,mockk{every{shootingState} returns MutableStateFlow(com.nikonlink.app.capture.ShootingState.IDLE)})
        val manager=fresh(ctx)
        val cut=CompletableDeferred<Throwable>()
        var worker=CoroutineScope(SupervisorJob()+Dispatchers.Default+CoroutineExceptionHandler{_,e->cut.complete(e)})
        fun field(n:String)=TransferManager::class.java.getDeclaredField(n).apply{isAccessible=true}
        field("scope").set(manager,worker)
        field("historyDao").set(manager,db.transferHistoryDao())
        val prefs=ctx.getSharedPreferences("capture_intake_receipts",0)
        if(kind=="seed") {
            val original=TransferManager::class.java.getDeclaredMethod("parseObjectInfo",Int::class.javaPrimitiveType,ByteArray::class.java).apply{isAccessible=true}.invoke(manager,43,data(43)) as CameraFile
            val prior=captureFile(original,"usb:00000")
            manager.markCaptureReceipt(checkNotNull(prior.durableKey),prior.legacy188,original)
        }
        val oldIndex=if(kind=="legacy"){
            val original=TransferManager::class.java.getDeclaredMethod("parseObjectInfo",Int::class.javaPrimitiveType,ByteArray::class.java).apply{isAccessible=true}.invoke(manager,43,data(43)) as CameraFile
            val prior=captureFile(original,"usb:00000")
            val old=AutoOutput(false,true,null,captureFingerprint=prior.fingerprint,captureReceipt=prior.durableKey,
                legacyReceipt188=checkNotNull(prior.legacy188),usbSession45=5)
            val file=java.io.File(ctx.filesDir,"old.nef").apply{writeBytes(ByteArray(size){12})}
            val uri=Uri.parse("content://media/external/images/media/399")
            val pin=checkNotNull(PendingMedia230.open(ctx,old,original,file,null){false})
            pin.reserve(uri,file,original.fileName,"image/x-nikon-nef","DCIM/", "a".repeat(64)){}
            java.io.File(ctx.noBackupFilesDir,"intake-publish230").listFiles()!!.single().let{it to it.readBytes()}
        }else null
        val persisted=prefs.all.toMap()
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
            cards.add(43)
            if(oldIndex!=null) {
                withTimeout(10000L){while(manager.queue.value.singleOrNull()?.status !in
                    listOf(TransferTaskStatus.COMPLETED,TransferTaskStatus.FAILED)){
                    notify(43..43);delay(240)
                }}
                val fresh=manager.queue.value.single()
                println("BLOCK234 prior="+oldIndex.first.name+" received="+fresh.status+" attempts="+media.attempts+" reads="+reads.size+" issue="+fresh.failReason)
                assertEquals(3,reads.size)
                assertEquals(TransferTaskStatus.FAILED,fresh.status)
                assertTrue(fresh.failReason.orEmpty().contains("核对"))
                assertTrue(media.attempts.isEmpty())
                assertTrue(media.requests.isEmpty())
                assertEquals(persisted,prefs.all)
                assertArrayEquals(oldIndex.second,oldIndex.first.readBytes())
                return
            }
            withTimeout(10000L){while(manager.queue.value.singleOrNull()?.status!=TransferTaskStatus.COMPLETED){
                notify(43..43);delay(240)
            }}
            val task=manager.queue.value.single()
            assertEquals(3,reads.size)
            val old=task.automatic
            checkNotNull(old)
            fun outputs()=if(studio)store.studio.pendingProgress47().map { java.io.File(Uri.parse(it.source).path!!) } else media.completed.toList()
            fun bytes()=outputs().map{it.inputStream().use{it.read()}}.sorted()
            assertEquals(listOf(43),bytes())
            suspend fun receive234(person:TransferManager){
                person.enqueueCameraIntake(CameraIntakeOrigin.CAPTURE,listOf(task.file),captureDownload=true,usbSession45=session,
                    studioGeneration=if(studio)store.intakeState().first.generation else null)
                delay(260)
                withTimeout(8000L){while(person.queue.value.any{it.waiting212()})delay(30)}
            }
            suspend fun replay234(person:TransferManager){
                val count=reads.size
                receive234(person)
                println("SAME234 kind=$kind session=$session reads="+reads.size+" old="+count+" bytes="+bytes())
                assertEquals(count,reads.size)
            }
            replay234(manager)
            observer.cancelAndJoin()
            if(kind=="slot"){
                val swap=TransferManager::class.java.getDeclaredMethod("noteSwap223",java.lang.Integer::class.java).apply{isAccessible=true}
                swap.invoke(manager,2)
                replay234(manager)
                swap.invoke(manager,1)
                changedCard=true
            }else session++
            if(kind=="other")device.value=device.value.copy(serialNumber="60002")
            receive234(manager)
            val same=kind=="valid"
            println("NEW234 kind=$kind session=$session reads="+reads.size+" receipt="+old.captureReceipt?.take(8)+" bytes="+bytes())
            assertEquals(if(same)listOf(43) else listOf(43,44),bytes())
            assertEquals(if(same)3 else 6,reads.size)
            assertTrue(media.requests.isEmpty())
            replay234(manager)
            if(kind!="valid" && kind!="other")assertEquals(persisted,prefs.all)
            if(studio)assertTrue(manager.queue.value.single().automatic!!.studioQueue)
            if(!same && old.captureReceipt!=null){
                val fresh=manager.queue.value.single().automatic!!
                assertNotEquals(old.captureReceipt,fresh.captureReceipt)
                assertNotEquals(old.sourceReceipt("f".repeat(64)),fresh.sourceReceipt("f".repeat(64)))
                assertNull(old.rebindUsbIntake45(session,0L,captureFile(task.file,"usb:"+device.value.serialNumber)))
            }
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
            val target=uri.lastPathSegment=="300"
            if(target && fault in listOf("rollback","ambiguous","race"))throw java.io.IOException("unpublished")
            completed.add(files.getValue(uri))
            if(target && fault=="bytes")files.getValue(uri).let{file->val b=file.readBytes();b[15]=4;file.writeBytes(b)}
            if(target && fault=="zero")return 0
            if(target)published?.invoke()
            return 1
        }
        override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor =
            MatrixCursor(requireNotNull(p)).apply {
                val target=uri.lastPathSegment=="300"
                if(target && fault=="missing")throw SecurityException("denied")
                if(target)queries++
                files[uri]?.let{f->addRow(p.map {k-> when(k) {
                "_id"->uri.lastPathSegment!!.toLong()
                "owner_package_name"->if(target&&fault=="owner")"other" else context!!.packageName
                "relative_path"->if(target&&fault=="moved")"DCIM/Other/" else meta.getValue(uri).getAsString(k).trimEnd('/')+"/"
                "mime_type"->meta.getValue(uri).getAsString(k)
                "generation_added"->if(target&&fault=="replaced")18L else 11L
                "generation_modified"->if(target&&fault=="generation")queries.toLong() else 11L
                "_display_name"->names[uri]
                "_size"->f.length()
                "is_pending"->if(f in completed && fault!="pending")0 else 1
                else->null
            }})} }
        val requests=java.util.concurrent.CopyOnWriteArrayList<String>()
        override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int {
            requests.add("visible="+(files[uri] in completed)+" where="+s)
            if(fault=="race")completed.add(files.getValue(uri))
            return if(fault=="rollback" && files[uri] !in completed && s?.contains("is_pending=?")==true)1 else 0
        }
    }
    val size=2*1024*1024+137
    @Test fun legacy234()=runBlocking {trial("legacy")}
    @Test fun seed234()=runBlocking {trial("seed")}
    @Test fun slot234()=runBlocking {trial("slot")}
    @Test fun valid234()=runBlocking {trial("valid")}
    @Test fun other234()=runBlocking {trial("other")}
    @Test fun zero234()=runBlocking {trial("zero")}
    @Test fun unknown234()=runBlocking {trial("unknown")}
    @Test fun nil234()=runBlocking {trial("nil")}
    @Test fun empty234()=runBlocking {trial("empty")}
    @Test fun auto234()=runBlocking {trial("auto")}
}
