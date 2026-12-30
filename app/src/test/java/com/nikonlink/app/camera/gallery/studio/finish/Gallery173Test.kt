package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.*
import com.nikonlink.app.ui.processing.forSource47
import com.nikonlink.app.ui.processing.watchEntry92
import com.nikonlink.app.ui.transfer.pendingPhotos92
import com.nikonlink.app.ui.transfer.pendingLayout92
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class Gallery173Test {
    private val a="content://media/external/file/211"
    private val b="content://media/external/file/212"
    private val c="content://media/external/file/213"
    private val raw="content://media/external/file/214"
    private val app get()=RuntimeEnvironment.getApplication()
    private val r=FinishRecipe.fresh63()
    private fun photo(s:String)=StudioPhoto(Uri.parse(s),if(s==raw)"DSC_0001.NEF" else "DSC_0001.JPG")
    private fun room(block:suspend (NLinkDatabase)->Unit) {
        val db=Room.inMemoryDatabaseBuilder(app,NLinkDatabase::class.java).allowMainThreadQueries().build()
        try {runBlocking{withTimeout(15000){block(db)}}} finally {db.close()}
    }
    private fun StudioDao.bury() {
        repeat(115) { i->
            val s="content://media/external/file/"+(500+i)
            insert(StudioJob("history"+i,s,photo(s).name,1,"{}",true,Long.MAX_VALUE-800+i,
                state="done",destination="content://out/"+i))
        }
    }
    @Test fun pairedSourceShouldOfferRetryOnActionableSiblingEvenBuried()=room { db->
        val dao=db.studioDao()
        val (q,f)=dao.enqueueCaptureVersions(raw,photo(raw).name,CaptureVersions11.hash("same"),
            FinishJson.toJson(r).toString(),r,"BOTH")
        dao.blockedBase(q.ticket,"missing model")
        dao.bury()
        val watch=watchEntry92(dao,raw).first()
        val history=dao.lastRow47(raw).first()!!
        val ledger=FinishLedger47()
        ledger.reconcile(dao.pendingProgress47(),true)
        val batch=ledger.state.value
        println("same-source gate="+watch.state+" retry="+watch.retryable+" last="+history.state+" total="+batch.total+" paused="+batch.paused)
        assertEquals(102,dao.queueRows47().first().size)
        assertEquals(2,batch.paused)
        assertEquals(q.ticket,batch.forSource47(raw)!!.ticket)
        assertEquals(q.ticket,history.ticket)
        assertEquals("blocked_base",watch.state)
        assertEquals(q.ticket,watch.ticket)
        assertTrue(watch.retryable)
        dao.retry(q.ticket)
        dao.finish(q,"content://out/q")
        assertEquals(f.ticket,watchEntry92(dao,raw).first().ticket)
        dao.finish(f,"content://out/f")
        assertTrue(watchEntry92(dao,raw).first().ready)
    }
    @Test fun sameSourceFailureRetryAndFastCommitMustNotLoseDone()=room { db->
        val dao=db.studioDao()
        val j=dao.enqueue(a,photo(a).name,r,false)
        dao.failed(j.ticket,"first failure")
        val seen=mutableListOf<String>()
        val end=withTimeoutOrNull(3000){
            watchEntry92(dao,a,j.ticket).onEach { e->
                seen+=e.state
                if(seen.size==1){
                    check(e.retryable)
                    // Both changes can happen before Room invalidation dispatch.
                    db.runInTransaction {
                        dao.retry(j.ticket)
                        dao.finish(j,"content://out/recovered")
                    }
                }
            }.first{it.ready}
        }
        println("fast retry seen="+seen+" db="+dao.job(j.ticket)!!.state)
        assertTrue(end?.ready==true)
        assertEquals(listOf("failed","ready"),seen)
    }
    @Test fun sameFailureTwiceMustShowNewCause()=room { db->
        val dao=db.studioDao()
        val j=dao.enqueue(a,photo(a).name,r,false)
        dao.failed(j.ticket,"space")
        val seen=mutableListOf<String?>()
        withTimeoutOrNull(3000){
            watchEntry92(dao,a,j.ticket).onEach { e->
                seen+=e.failure
                if(seen.size==1)db.runInTransaction {dao.retry(j.ticket);dao.failed(j.ticket,"permission")}
            }.first{it.failure=="permission"}
        }
        println("same-state retry seen="+seen+" db="+dao.job(j.ticket)!!.failure)
        assertEquals(listOf("space","permission"),seen)
    }
    @Test fun moreThanHundredNumbersStaySourceAndTicketScoped()=room { db->
        val dao=db.studioDao()
        val j=dao.enqueue(a,photo(a).name,r,false)
        val k=dao.enqueue(b,photo(b).name,r,false)
        val m=dao.enqueue(c,photo(c).name,r,false)
        dao.failed(m.ticket,"old")
        dao.bury()
        val l=FinishLedger47()
        val rows=dao.pendingProgress47()
        l.reconcile(rows,true)
        val meter=l.begin(rows.single{it.ticket==j.ticket})
        meter.rows(64,128)
        val batch=l.state.value
        val p=pendingLayout92(batch.pendingPhotos92(),setOf(-211,-212,-213),emptyMap(),::sourceUri)
        assertEquals(mapOf(-211 to a,-212 to b),p.sources)
        assertEquals(2,batch.total)
        assertEquals(.5f,batch.forSource47(a)!!.fraction!!,0f)
        assertNull(batch.forSource47(b)!!.fraction)
        assertEquals(b,batch.forSource47(b)!!.source)
        assertEquals("failed",dao.lastRow47(c).first()?.state)
        assertEquals(103,dao.queueRows47().first().size)
        assertEquals(100,dao.queue().first().size)
        assertTrue(watchEntry92(dao,c).first().ready)
        dao.save(a,r.copy(photoCrop=PhotoCrop(left=.1f)))
        dao.finish(j,"content://out/p");meter.saved()
        assertTrue(dao.get(a)!!.pending)
        val new=EditorBatch154.enqueue(db,a,photo(a).name)!!
        assertNotEquals(j.ticket,new.ticket)
        assertEquals(k.ticket,EditorBatch154.enqueue(db,b,photo(b).name)!!.ticket)
        l.reconcile(dao.pendingProgress47(),true)
        val m2=l.begin(dao.pendingProgress47().single{it.ticket==new.ticket})
        meter.failed()
        m2.rows(80,100)
        val end=l.state.value
        assertEquals(3,end.total)
        assertEquals(1,end.done)
        assertEquals(new.ticket,end.forSource47(a)!!.ticket)
        println("buried mixed history="+dao.queue().first().size+" summary="+end.summary+" active="+end.forSource47(a)?.progressLabel)
    }
    private suspend fun selection(db:NLinkDatabase,kind:String) {
        val store=FinishStore(app,AppSettings(app)).also{it.database=db}
        val inFlight=CountDownLatch(1)
        val release=CountDownLatch(1)
        try {
            store.seedFilm(listOf(photo(a),photo(b)),photo(a))
            store.toggleFilm()
            check(store.film.value.follow)
            val barrier=store.editorScope.launch {
                inFlight.countDown()
                check(release.await(8,TimeUnit.SECONDS))
            }
            check(inFlight.await(8,TimeUnit.SECONDS))
            store.selectFilm(b)
            store.arrive(photo(c).uri,photo(c).name)
            store.arrive(photo(c).uri,photo(c).name)
            check(store.film.value.unseen==1)
            when(kind) {
                "resume"->store.toggleFilm()
                "raw"->store.seedFilm(listOf(photo(a)),photo(raw))
                "tap"->store.selectFilm(a)
            }
            release.countDown()
            barrier.join()
            withContext(store.editDispatcher){ }
            val current=store.film.value
            println("late-select kind="+kind+" current="+current.current+" follow="+current.follow+" paused="+current.paused+" unseen="+current.unseen)
            assertEquals(when(kind) {"resume"->c;"raw"->raw;"tap"->a;else->b},current.current)
            assertEquals(kind!="resume",current.paused)
            assertEquals(if(kind=="resume")0 else 1,current.unseen)
        } finally {
            release.countDown()
            store.editorScope.coroutineContext.job.cancelAndJoin()
            store.pipeline.shutdown()
        }
    }
    @Test fun resumeFollowWinsOverLateOriginal()=room{selection(it,"resume")}
    @Test fun upgradedRawWinsOverLateJpegTap()=room{selection(it,"raw")}
    @Test fun latestTapWinsOverOlderTap()=room{selection(it,"tap")}
    @Test fun whilePausedDuplicateArrivalDoesNotCancelSelection()=room{selection(it,"paused")}
}
