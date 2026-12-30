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
class QueueBurst233Test {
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
        every { port.isFocusing } returns true
        every { port.lastFrameLatencyMs } returns 0L
        every { port.warmingUp } returns false
        every { port.frameBudget } returns mockk { every { congested } returns false }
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
        val studio=kind!="only"
        val media=Files216()
        media.attachInfo(ctx,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",media)
        val reads=java.util.concurrent.CopyOnWriteArrayList<String>()
        val begun=CompletableDeferred<Unit>()
        val release=CompletableDeferred<Unit>()
        val started46=CompletableDeferred<Unit>()
        val next46=CompletableDeferred<Unit>()
        coEvery { port.getObjectInfo(any()) } coAnswers { data(arg<Int>(0)) }
        coEvery { port.getPartialObject(any(),any(),any(),any(),any()) } coAnswers {
            val h=arg<Int>(0)
            val off=arg<Int>(1)
            val dest=arg<OutputStream>(3)
            val n=minOf(arg<Int>(2),size-off)
            reads.add("$session/$h/$off/$n")
            if(h==41&&off==0){begun.complete(Unit);withTimeout(10_000L){release.await()}}
            if(h==46 && off==1048576 && kind in setOf("active","newer","only")){
                started46.complete(Unit)
                withTimeout(12_000L){next46.await()}
            }
            var done=0
            while(done<n) {
                val block=ByteArray(minOf(n-done,65536)) { (h+((off+done+it) shr 16)).toByte() }
                dest.write(block);done+=block.size
            }
            byteArrayOf()
        }
        val db=androidx.room.Room.databaseBuilder(ctx,com.nikonlink.app.shared.data.NLinkDatabase::class.java,"queue233.db").allowMainThreadQueries().build()
        val store=FinishStore(ctx,com.nikonlink.app.shared.common.AppSettings(ctx)).also{it.database=db}
        store.configureAuto(AutoStudio(enabled=studio,source=StudioSource.ORIGINAL,delivery=AutoDelivery11.FULL))
        val generation=store.intakeState().first.generation
        check(store.intakeState().first.enabled==studio)
        val lock=FinishStore::class.java.getDeclaredField("exportMutex").apply{isAccessible=true}.get(store) as kotlinx.coroutines.sync.Mutex
        lock.lock()

        val manager=TransferManager(ctx,mockk { every { isConnected() } returns false },port,
            mockk {every{isConnected()} returns false},mockk(relaxed=true),mockk(),mockk {every { wifiFrequencyMhz } returns MutableStateFlow(0)},
            mockk {every { captureFormat } returns if(studio)"JPEG" else "NEF";every { savePath } returns "dcim"; every { usbIntakeOnly } returns true;every { usbChunkMiB } returns 1;every { downloadQuality } returns "original";every { usbIntakeEpoch45 } returns MutableStateFlow(0L) },
            mockk(relaxed=true),mockk(),mockk(relaxed=true),store,mockk {every {shootingState} returns MutableStateFlow(com.nikonlink.app.capture.ShootingState.IDLE)})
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
        suspend fun expected(count:Int) {
            withTimeout(15000L) {
                while(true) {
                    val rows=manager.queue.value
                    if(rows.any{it.status==TransferTaskStatus.FAILED})error("failed rows "+rows.map{it.file.handle to it.status})
                    if(rows.any{it.file.handle==40+count}&&rows.all{it.status==TransferTaskStatus.COMPLETED})break
                    delay(220L);notify(40..40)
                }
            }
            val jobs=store.studio.pendingProgress47()
            println("OK $kind count=$count media="+media.completed.size+" jobs="+jobs.size+" requests="+reads.size+" session=$session")
            val outputs=if(studio)jobs.map{java.io.File(Uri.parse(it.source).path!!)} else media.completed.toList()
            assertEquals(if(studio)0 else count,media.completed.size)
            assertEquals(if(studio)count else 0,jobs.size)
            assertEquals(count,outputs.toSet().size)
            val ids=outputs.map {file->
                assertEquals(size.toLong(),file.length())
                file.inputStream().buffered().use { input->
                    val arr=ByteArray(65536)
                    val first=input.read()
                    var pos=1
                    while(true) {
                        val n=input.read(arr)
                        if(n<0)break
                        for(k in 0 until n)check(arr[k]==(first+((pos+k) shr 16)).toByte())
                        pos+=n
                    }
                    first
                }
            }
            assertEquals((41..40+count).toList(),ids.sorted())
        }
        try {
            online()
            cards.addAll(41..46)
            notify(41..46)
            withTimeout(12_000L){while(!begun.isCompleted){notify(40..40);delay(210)}}
            val rows=manager.queue.value
            check(rows.size==6)
            val last=rows.single{it.file.handle==46}
            assertFalse(manager.prioritize218(last.copy(file=last.file.copy(storageId=2))))
            assertTrue(manager.prioritize218(rows.single{it.file.handle==45}))
            assertTrue(manager.prioritize218(last))
            if(kind!="pending") {
                release.complete(Unit)
                withTimeout(15000L) { started46.await() }
                if(kind=="newer")assertTrue(manager.prioritize218(manager.queue.value.single{it.file.handle==45}))
            }
            val stop=manager.stopId219
            manager.pause()
            withTimeout(7000L) {manager.transferState.first{it==TransferState.Paused}}
            withTimeout(7000L) {manager.queue.first{q->q.none{it.status==TransferTaskStatus.DOWNLOADING}}}
            val mark=reads.size
            assertNotEquals(stop,manager.stopId219)
            assertFalse(manager.prioritize218(last,stop))
            assertFalse(manager.prioritize218(last))
            val next=if(kind=="newer")45 else 46
            release.complete(Unit);next46.complete(Unit)
            delay(150)
            assertEquals(mark,reads.size)
            manager.resume()
            expected(6)
            val order=reads.filter{it.split('/')[2]=="0"}.map{it.split('/')[1].toInt()}
            println("order=$order")
            val resumed=reads.drop(mark).map{it.split('/')[1].toInt()}.distinct()
            println("ORDER233 $kind stopped=$mark first="+reads[mark]+" resumed=$resumed")
            assertEquals(next,resumed.first())
            assertFalse(manager.prioritize218(last,stop))
            cards.add(47);notify(47..47);expected(7)
            assertFalse(manager.prioritize218(last))
            val links=manager.deliveries218.value
            println("after-queue-rotation remainingRows="+manager.queue.value.map {it.file.handle}+" linked="+links.map{it.file.handle})
            if(studio){
                assertEquals(7,links.size)
                val priority=links.single{it.row==last.rowKey212()}
                check(priority.matches(last.file))
                val active=checkNotNull(priority.active(FinishProgress47.state.value))
                assertEquals(46,java.io.File(Uri.parse(priority.source).path!!).inputStream().use{it.read()})
                val first=store.nextForView92(emptyList())!!
                if(kind!="pending")assertNotEquals(priority.source,first.source)
                store.prioritizeViewed92(priority.source,active.ticket)
                withTimeout(3_000L){while(store.nextForView92(emptyList())?.ticket!=active.ticket)delay(30)}
                println("Room after tap: first="+first.name+" focused="+store.nextForView92(emptyList())!!.name)
                session++
                assertFalse(manager.prioritize218(last))
                check(priority.visit!=manager.scope212())
            }else assertTrue(links.isEmpty())
        } finally {
            println("$kind status="+statuses+" reads="+reads+" n="+roster.get()+" rows="+manager.queue.value.map{it.file.handle to it.status})
            release.complete(Unit);next46.complete(Unit)
            observer.cancelAndJoin()
            worker.coroutineContext.job.cancelAndJoin()
            store.editorScope.coroutineContext.job.cancelAndJoin()
            lock.unlock();db.close();FinishProgress47.reconcile(emptyList(),true)
        }
    }
    class Files216:ContentProvider(){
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
            check(v!!.getAsInteger("is_pending")==0);completed.add(files.getValue(uri));return 1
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
    @Test fun resumePending233()=runBlocking {trial("pending")}
    @Test fun newerTap233()=runBlocking {trial("newer")}
    @Test fun resumeOnly233()=runBlocking {trial("only")}
    @Test fun resumeActive233()=runBlocking {trial("active")}
}
