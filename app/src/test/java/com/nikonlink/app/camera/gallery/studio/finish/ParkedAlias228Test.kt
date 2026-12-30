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
import kotlinx.coroutines.flow.first
import com.nikonlink.app.ui.processing.watchEntry92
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
class ParkedAlias228Test {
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

    private enum class Mode { NEF, JPEG, REBOUND, STALE, MUTATED, TAMPERED, CANCEL, USER, RETRY, CHANGED, DROPPED, SAME_BYTES, ACKED, RENAMED }
    @Test fun coldNefWaitsForExactPrivateTicket()=trial(Mode.NEF)
    @Test fun jpegRatingsAreNotManualEdits()=trial(Mode.JPEG)
    @Test fun newBindingDuringDigestNotAccepted()=trial(Mode.REBOUND)
    @Test fun oldBindingCannotNameAnotherPublicRow()=trial(Mode.STALE)
    @Test fun privateBytesReplacedAtSameSize()=trial(Mode.MUTATED)
    @Test fun invalidRoomEnvelopeCannotClaimOrigin()=trial(Mode.TAMPERED)
    @Test fun cancellationPropagatesAndNextOpenCanRetry()=trial(Mode.CANCEL)
    @Test fun keepExplicitPublicEdit()=trial(Mode.USER)
    @Test fun compatibleRetryTransfersToRealTicket()=trial(Mode.RETRY)
    @Test fun newPublicBytesNotAccepted()=trial(Mode.CHANGED)
    @Test fun staleTicketAfterDigestNotAccepted()=trial(Mode.DROPPED)

    @Test fun otherCaptureWithSamePublicIdAndBytesStaysIndependent()=trial(Mode.SAME_BYTES)
    @Test fun admissionDuringReadDoesNotReclaimTheOldPointer()=trial(Mode.ACKED)
    @Test fun movedPublicFileCannotBorrowAWaitingJob()=trial(Mode.RENAMED)

    private fun trial(mode:Mode)=runBlocking {
        val app=RuntimeEnvironment.getApplication()
        fun db()=Room.databaseBuilder(app,NLinkDatabase::class.java,"reopen228.db").allowMainThreadQueries().build()
        val media=Media()
        media.attachInfo(app,android.content.pm.ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",media)
        val journal=CaptureSourceJournal11(File(app.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY))
        val name=if(mode==Mode.JPEG)"IMG_228.JPG" else "IMG_228.NEF"
        val input=File(app.cacheDir,name).apply { writeBytes(ByteArray(4096){it.toByte()}) }
        val text=FinishJson.toJson(FinishRecipe()).apply {
            if(mode!=Mode.RETRY)getJSONObject("color").put("source","OBSOLETE_200")
        }.toString()
        val e=journal.prepare(input,name,text,true,"dcim",7L,{it},{})
        val owned=Uri.fromFile(e.source)
        val id=Unreadable200.key(e)
        val initial=db()
        val owner=FinishStore(app,AppSettings(app)).also{it.database=initial}
        val pub=try{
            if(mode==Mode.RETRY) {
                // Simulate an older reader that parked today's valid recipe.
                val uri=FinishIo(app).publishCapturedOriginal(e){}
                RawLinks47(owner).bind(owned,uri,e.sha)
                Unreadable200.park(initial,initial.studioDao(),e)
                uri
            }else owner.acceptCapturedSource(e){}.uri
        }finally{
            owner.editorScope.coroutineContext.job.cancelAndJoin()
            initial.close()
        }
        val reopened=db()
        val store=FinishStore(app,AppSettings(app)).apply{database=reopened}
        val dao=reopened.studioDao()
        val lock=FinishStore::class.java.getDeclaredField("exportMutex").apply {isAccessible=true}.get(store) as Mutex
        lock.lock()
        try {
            val photo=StudioPhoto(Uri.parse(sourceUri(pub.toString())),name)
            val bytes=media.bytes.values.single().toByteArray()
            assertArrayEquals(input.readBytes(),bytes)
            assertEquals("blocked_base",dao.job(id)?.state)
            assertNull(dao.get(owned.toString()))
            val links=RawLinks47(store)
            assertEquals(photo.source,sourceUri(store.captureJpeg47(owned).toString()))
            val trigger=AtomicBoolean(true)
            org.robolectric.Shadows.shadowOf(app.contentResolver).registerInputStreamSupplier(photo.uri){
                if(trigger.getAndSet(false))when(mode) {
                    Mode.CANCEL -> throw CancellationException("stop digest")
                    Mode.REBOUND -> links.bind(Uri.fromFile(File(app.cacheDir,"another.jpg")),pub,e.sha)
                    Mode.SAME_BYTES -> media.records.values.single().put(M.DISPLAY_NAME,"IMG_228_original_"+"e".repeat(20)+".NEF")
                    Mode.ACKED -> journal.acknowledge(e)
                    Mode.DROPPED -> dao.failed(id,"changed")
                    else -> Unit
                }
                (if(mode==Mode.CHANGED)bytes.reversedArray() else bytes).inputStream()
            }
            when(mode) {
                Mode.STALE -> links.bind(owned,Uri.parse("content://media/external/file/88"),e.sha)
                Mode.RENAMED -> media.records.values.single().put(M.RELATIVE_PATH,"DCIM/Other/")
                Mode.MUTATED -> e.source.writeBytes(bytes.reversedArray())
                Mode.TAMPERED -> reopened.openHelper.writableDatabase.execSQL("UPDATE studio_jobs SET recipe='{}'")
                Mode.USER -> dao.save(photo.source,FinishRecipe())
                Mode.JPEG -> dao.rate(photo.source,4,true)
                Mode.CANCEL -> assertTrue(runCatching {store.originalFor(photo)}.exceptionOrNull() is CancellationException)
                else -> Unit
            }
            val result=store.originalFor(photo)
            if(mode in listOf(Mode.SAME_BYTES,Mode.ACKED,Mode.REBOUND,Mode.DROPPED))assertFalse(trigger.get())
            val entry=watchEntry92(dao,result.source).first()
            val active=mode in listOf(Mode.NEF,Mode.JPEG,Mode.CANCEL,Mode.RETRY)
            println("PARK228 mode=$mode match="+(result.uri==owned)+" state="+entry.state+" pending="+(dao.job(id)?.state)+" same="+(entry.ticket==id))
            assertEquals(if(active)owned else photo.uri,result.uri)
            assertEquals(if(active)"blocked_base" else "ready",entry.state)
            if(active){ assertTrue(entry.retryable);assertEquals(id,entry.ticket) }
            if(mode==Mode.RETRY){
                store.retryJob(id)
                withTimeout(6000){while(dao.job(id)!=null)delay(10)}
                val next=watchEntry92(dao,store.originalFor(photo).source).first()
                assertTrue(next.eligible)
                assertNotEquals(id,next.ticket)
                assertEquals(1,dao.pendingProgress47().size)
                assertEquals(1,media.records.size)
            }
        } finally {
            store.editorScope.coroutineContext.job.cancelAndJoin()
            lock.unlock()
            reopened.close()
        }
        Unit
    }
}
