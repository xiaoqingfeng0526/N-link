package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import androidx.room.Room
import com.nikonlink.app.shared.data.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.*

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class LatestPair83Test {
    private val ctx:Context get()=org.robolectric.RuntimeEnvironment.getApplication()
    private lateinit var db:NLinkDatabase
    private val dao get()=db.studioDao()
    @Before fun open(){db=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"latest83.db").allowMainThreadQueries().build()}
    @After fun close(){db.close()}
    private suspend fun head(source:String)=dao.lastRow47(source).first()
    private val source="file:///test/original.jpg"
    private fun add(role:String, order:Long, state:String, from:String=source,
                    event:String="A", snapshot:String="R"):StudioJob {
        val id=CaptureVersions11.id(CaptureVersions11.hash(event),CaptureVersions11.hash(snapshot),role=="q",role=="p")
        val failure=if(state in setOf("failed","blocked_base")) "specific-$role" else ""
        return StudioJob(id,from,"SHOT.jpg",1,"{}",true,order,state,"",failure).also{
            check(dao.insert(it)>0L)
        }
    }
    @Test fun sameSourceQuickIssueStaysVisibleAcrossRestartAndRetry()=runBlocking {
        assertNull(head(source))
        val q=add("q",1,"blocked_base")
        val f=add("f",1,"queued")
        assertNull(dao.next())
        assertEquals(q.ticket,head(source)!!.ticket)
        assertEquals(q.failure,head(source)!!.failure)
        db.close();open()
        assertEquals(q.ticket,head(source)!!.ticket)
        dao.failed(q.ticket,"mask changed")
        assertEquals(f.ticket,dao.next()!!.ticket)
        dao.finish(f,"fake://full")
        assertEquals("failed",head(source)!!.state)
        assertEquals("mask changed",head(source)!!.failure)
        repeat(2){ dao.retry(q.ticket) }
        assertEquals("",head(source)!!.failure)
        assertEquals("queued",head(source)!!.state)
        assertEquals(q.ticket,dao.next()!!.ticket)
        dao.finish(q,"fake://quick")
        assertNull(dao.next())
        assertEquals("done",head(source)!!.state)
    }
    @Test fun neverSurfaceAnOlderEditOrAnotherSource()=runBlocking {
        add("q",1,"failed")
        val new=add("f",2,"done",snapshot="different")
        assertEquals(new.ticket,head(source)!!.ticket)
        val next=add("f",3,"done",event="B")
        assertEquals(next.ticket,head(source)!!.ticket)
        val other="file:///test/source.nef"
        val full=add("p",4,"failed",from=other,event="C")
        val q=add("q",5,"done",event="C")
        assertEquals(q.ticket,head(source)!!.ticket)
        assertEquals(full.ticket,head(other)!!.ticket)
        val manual=StudioJob("manual",source,"m",1,"{}",false,6,"done")
        check(dao.insert(manual)>0)
        assertEquals(manual.ticket,head(source)!!.ticket)
    }
    @Test fun oldIncompleteRowsSurviveHistoryButDoNotOverrideNewEdits()=runBlocking {
        val full=add("p",1,"failed")
        val q=add("q",2,"done")
        assertEquals(full.ticket,head(source)!!.ticket)
        db.runInTransaction(Runnable{
            repeat(145){check(dao.insert(StudioJob("history-$it","file:///history/$it","m",1,"{}",false,3L+it,"done"))>0)}
        })
        assertEquals(100,dao.queue().first().size)
        assertEquals(101,dao.queueRows47().first().size)
        assertEquals(full.ticket,head(source)!!.ticket)
        val newer=add("q",200,"done",event="new")
        assertEquals(newer.ticket,head(source)!!.ticket)
        assertEquals("failed",dao.job(full.ticket)!!.state)
        assertEquals("done",dao.job(q.ticket)!!.state)
    }
}
