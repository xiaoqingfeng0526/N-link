package com.nikonlink.app.camera.gallery.studio.finish

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore.MediaColumns as M
import androidx.room.Room
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CaptureProgress214Test {
    private class Media:ContentProvider() {
        val records=linkedMapOf<Long,ContentValues>()
        val bytes=linkedMapOf<Long,java.io.ByteArrayOutputStream>()
        override fun onCreate()=true
        override fun getType(u:Uri)="image/jpeg"
        override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,t:String?):MatrixCursor {
            val c=MatrixCursor(p!!)
            val id=u.lastPathSegment?.toLongOrNull()
            records.filter { (key,r) -> if(id!=null)key==id else r.getAsString(M.DISPLAY_NAME)==a?.firstOrNull() }
                .forEach { (_,r) -> c.addRow(p.map { k -> r.get(k) }) }
            return c
        }
        override fun insert(u:Uri,v:ContentValues?):Uri {
            val id=56L+records.size
            val dest=android.content.ContentUris.withAppendedId(u,id)
            records[id]=ContentValues(v!!).apply { put(M._ID,id);put(M.OWNER_PACKAGE_NAME,context!!.packageName) }
            val out=java.io.ByteArrayOutputStream()
            bytes[id]=out
            with(org.robolectric.Shadows.shadowOf(context!!.contentResolver)) {
                registerOutputStream(dest,out)
                registerInputStreamSupplier(dest) {out.toByteArray().inputStream()}
            }
            return dest
        }
        override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int {
            val row=records.getValue(u.lastPathSegment!!.toLong())
            check(row.getAsInteger(M.IS_PENDING)==1)
            row.putAll(v!!)
            return 1
        }
        override fun delete(u:Uri,s:String?,a:Array<out String>?):Int=error("Unexpected deletion")
    }

    // Hold the existing progress wake owner to model an async collector in its
    // scheduling gap. Actual intake, journal, Room, publication and projection run.
    @Test fun captureCommittedBeforeWakeAndRedeliveryDoesNotRestoreAFailedTicket()=runBlocking {
        val app=RuntimeEnvironment.getApplication()
        val db=Room.inMemoryDatabaseBuilder(app,NLinkDatabase::class.java).allowMainThreadQueries().build()
        val store=FinishStore(app,AppSettings(app)).also{it.database=db}
        val media=Media()
        media.attachInfo(app,android.content.pm.ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",media)
        val wake=FinishStore::class.java.getDeclaredField("progressWake49").apply { isAccessible=true }.get(store)
        val lock=FinishStore::class.java.getDeclaredField("exportMutex").apply { isAccessible=true }.get(store) as Mutex
        val held=FinishStore.Wake49::class.java.getDeclaredField("owner").apply {isAccessible=true}.get(wake) as AtomicBoolean
        lock.lock()
        check(held.compareAndSet(false,true))
        try {
            val journal=(1..2).map { i ->
                val input=File(app.cacheDir,"$i.JPG").apply{writeBytes(ByteArray(8192){(it+i).toByte()})}
                store.prepareCaptureSource(input,"DSC_0001.JPG",FinishRecipe(),true,"dcim",1L,
                    {it},{},AutoDelivery11.FULL)
            }
            val outputs=journal.map{entry->store.acceptCapturedSource(entry){}}
            val room=store.studio.pendingProgress47()
            val seen=FinishProgress47.state.value.items.filter{it.state=="queued"}
            println("214 projected="+seen.size+" queued="+room.size+" unique="+room.map{it.source}.toSet().size+" public="+outputs.map{it.uri})
            assertEquals(2,room.size)
            assertEquals(2,media.records.size)
            assertEquals(2,room.map { it.source }.toSet().size)
            assertEquals(room.map{it.ticket},seen.map{it.ticket})
            assertEquals(room.map{it.source},seen.map{it.source})
            for((i,entry) in journal.withIndex()) {
                assertArrayEquals(entry.source.readBytes(),media.bytes.values.elementAt(i).toByteArray())
                val own=Uri.fromFile(entry.source)
                assertEquals(outputs[i].uri,store.captureJpeg47(own))
                assertEquals(sourceUri(outputs[i].uri.toString()),store.captureAlias214(own.toString()))
                assertNull(store.captureAlias214(entry.name))
            }
            val task=FinishProgress47.begin(room.first())
            store.studio.failed(room.first().ticket,"retry required")
            task.failed()
            store.acceptCapturedSource(journal.first()){}
            val next=FinishProgress47.state.value.items.filter{it.state=="queued"||it.state=="running"}
            println("214 redeliver active="+next.size+" room="+store.studio.pendingProgress47().size+" publications="+media.records.size)
            assertEquals(listOf(room.last().ticket),next.map{it.ticket})
            assertNull(store.captureAlias214(room.first().source))
            assertEquals(2,media.records.size)
            val other=FinishProgress47.begin(room.last())
            store.studio.failed(room.last().ticket,"retry required")
            other.cancel()
            store.acceptCapturedSource(journal.last()){}
            assertFalse(FinishProgress47.state.value.active)
        } finally {
            held.set(false)
            store.editorScope.coroutineContext.job.cancelAndJoin()
            lock.unlock()
            db.close()
            FinishProgress47.reconcile(emptyList(),true)
        }
    }

    @Test fun privateNefWaitingForCompanionNeverShowsCompletedOrCancelledAsQueued()=runBlocking {
        val app=RuntimeEnvironment.getApplication()
        val db=Room.inMemoryDatabaseBuilder(app,NLinkDatabase::class.java).allowMainThreadQueries().build()
        val store=FinishStore(app,AppSettings(app)).also{it.database=db}
        val lock=FinishStore::class.java.getDeclaredField("exportMutex").apply { isAccessible=true }.get(store) as Mutex
        lock.lock()
        try {
            val input=File(app.cacheDir,"DSC_0088.NEF").apply{writeBytes(ByteArray(8192){(it+40).toByte()})}
            fun entry()=store.prepareCaptureSource(input,input.name,FinishRecipe(),false,null,1L,
                {it},{},AutoDelivery11.FULL,"e".repeat(64))
            val first=entry()
            val saved=store.acceptCapturedSource(first){}
            assertTrue(saved.privateSource)
            val source=saved.uri.toString()
            assertEquals(source,store.captureAlias214(source))
            val ticket=store.studio.pendingProgress47().single()
            assertEquals("waiting_pair",ticket.hold)
            assertEquals("waiting_pair",FinishProgress47.state.value.items.single{it.source==source}.state)
            assertFalse(FinishProgress47.state.value.active)
            val row=checkNotNull(store.studio.job(ticket.ticket))
            store.studio.finish(row,"content://media/external/file/321")
            store.acceptCapturedSource(first){}
            assertTrue(store.studio.pendingProgress47().isEmpty())
            assertFalse(FinishProgress47.state.value.active)
            assertNull(store.captureAlias214(source))
            assertFalse(FinishProgress47.state.value.items.any{it.source==source && it.state=="waiting_pair"})
            val second=File(app.cacheDir,"DSC_0099.NEF").apply{writeBytes(ByteArray(8192){(it+41).toByte()})}
            val abort=runCatching {
                store.prepareCaptureSource(second,second.name,FinishRecipe(),false,null,1L,
                    {it},{throw CancellationException("stop")},AutoDelivery11.FULL)
            }.exceptionOrNull()
            check(abort is CancellationException)
            assertTrue(store.studio.pendingProgress47().isEmpty())
            assertFalse(FinishProgress47.state.value.active)
            println("214 waiting_pair observed, no phantom on terminal replay or cancellation before admission")
            val parked=store.prepareCaptureSource(second,second.name,FinishRecipe(),false,null,1L,
                {it},{},AutoDelivery11.FULL)
            store.acceptCapturedSource(parked){}
            val pending=store.studio.pendingProgress47().single()
            val owned=FinishProgress47.begin(pending)
            store.studio.blockedBase(pending.ticket,"missing")
            owned.failed(true)
            assertFalse(FinishProgress47.state.value.active)
            assertEquals(1,FinishProgress47.state.value.paused)
            store.acceptCapturedSource(parked){}
            assertEquals("blocked_base",store.studio.pendingProgress47().single().hold)
            val held=FinishProgress47.state.value.items.single{it.ticket==pending.ticket}
            assertEquals("blocked_base",held.state)
            assertEquals("底色待处理",held.label)
            store.studio.failed(pending.ticket,"withdrawn")
            store.acceptCapturedSource(parked){}
            println("214 failed after park room="+store.studio.pendingProgress47().size+" paused="+FinishProgress47.state.value.paused)
            assertTrue(store.studio.pendingProgress47().isEmpty())
            assertEquals(0,FinishProgress47.state.value.paused)
        } finally {
            store.editorScope.coroutineContext.job.cancelAndJoin()
            lock.unlock()
            db.close()
            FinishProgress47.reconcile(emptyList(),true)
        }
    }

    @Test fun staleBlockedRowDoesNotHideOrClearRealWaitersDuringProgressRefresh() {
        val ledger=FinishLedger47()
        fun row(key:String,state:String="")=FinishPending47(key,"file:///source/$key","DSC_0001.JPG",true,state)
        val holds=listOf(row("models","blocked_base"),row("pair","blocked_pair"),row("arrival","waiting_pair"))
        val active=row("active")
        val old=row("removed","blocked_base")
        ledger.reconcile(holds+active+old,true)
        val current=ledger.begin(active)
        val legacy=ledger.begin(row("legacy:independent"))
        legacy.failed(true)
        current.rows(3,4)
        ledger.reconcile(holds,false)
        assertTrue(ledger.state.value.items.any { it.ticket == old.ticket })
        for(refresh in listOf(false,true)) {
            ledger.reconcile(holds,refresh,complete214=true)
            val items=ledger.state.value.items.associateBy { it.ticket }
            assertNull(items[old.ticket])
            assertEquals("running",items.getValue(active.ticket).state)
            assertEquals(3,items.getValue(active.ticket).completed)
            assertEquals("blocked_base",items.getValue("legacy:independent").state)
            for(h in holds)assertEquals(h.hold,items.getValue(h.ticket).state)
        }
        current.cancel()
        ledger.reconcile(emptyList(),false,complete214=true)
        assertFalse(ledger.state.value.active)
        assertEquals(1,ledger.state.value.paused)
        assertEquals("legacy:independent",ledger.state.value.items.single { it.state=="blocked_base" }.ticket)
    }
}
