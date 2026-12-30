package com.nikonlink.app.ui.processing

import androidx.room.Room
import android.app.Application
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], application=Application::class)
class PhotoEntry92Test {
    private lateinit var db:NLinkDatabase
    private val dao get()=db.studioDao()
    private val source="content://media/external/file/4400"
    @Before fun open() {
        db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),NLinkDatabase::class.java)
            .allowMainThreadQueries().build()
    }
    @After fun close(){db.close()}
    private fun ticket(id:String, key:String=source, state:String="queued", created:Long=10L)=
        StudioJob(id,key,"DSC_0001.JPG",1,"{}",true,created,state).also { check(dao.insert(it)>0L) }

    @Test fun olderThan100AndEqualNameStillWaitForExactGalleryPublication()=runBlocking {
        val current=ticket("own")
        repeat(106) { i->ticket("new$i",source+"-$i","done",11L+i) }
        val states=mutableListOf<String>()
        withTimeout(8000) {
            watchEntry92(dao,source).collect {
                states+=it.state
                when (it.state) {
                    "queued"->dao.publishing(current.ticket,"content://pending")
                    "running"->dao.finish(current,"content://saved")
                    "ready"->assertEquals("done",dao.job(current.ticket)?.state)
                    else->error("Unexpected state")
                }
            }
        }
        assertEquals(listOf("queued","running","ready"),states)
    }
    @Test fun retryUsesSameTicketAndCannotOpenOnFailure()=runBlocking {
        val j=ticket("paused")
        val states=mutableListOf<String>()
        withTimeout(8000){
            watchEntry92(dao,source).collect { e->
                states+=e.state
                when(states.size){
                    1->dao.blockedBase(j.ticket,"model")
                    2->{assertTrue(e.retryable);dao.retry(j.ticket)}
                    3->dao.failed(j.ticket,"disk")
                    4->{assertEquals("disk",e.failure);assertTrue(e.retryable);dao.retry(j.ticket)}
                    5->dao.finish(j,"content://ready")
                }
            }
        }
        assertEquals(listOf("queued","blocked_base","queued","failed","queued","ready"),states)
    }
    @Test fun otherPhotoCannotBorrowTicketOrHoldOrdinaryEditor()=runBlocking {
        ticket("other",source+"2")
        assertTrue(watchEntry92(dao,source).single().ready)
        assertEquals("cancelled",watchEntry92(dao,source,"other").single().state)
        assertEquals("cancelled",watchEntry92(dao,source,"expired").single().state)
        assertTrue(watchEntry92(dao,source+"2").first().eligible)
    }
    @Test fun quickCompletingDoesNotOpenFullEarly()=runBlocking {
        val digest=CaptureVersions11.hash("capture")
        val fp=CaptureVersions11.hash("recipe")
        val q=ticket(CaptureVersions11.id(digest,fp,true))
        val full=ticket(CaptureVersions11.id(digest,fp,false))
        dao.publishing(q.ticket,"")
        val states=mutableListOf<String?>()
        withTimeout(8000) {
            watchEntry92(dao,source).collect {
                states+=it.ticket
                when(it.ticket) {
                    q.ticket->dao.finish(q,"content://saved-q")
                    full.ticket->dao.finish(full,"content://saved-f")
                }
            }
        }
        assertEquals(listOf(q.ticket,full.ticket,null),states)
    }
    @Test fun foreignQuickSourceCanBlockPairButNeverBeEditedInstead()=runBlocking {
        val digest=CaptureVersions11.hash("p")
        val fp=CaptureVersions11.hash("r")
        val full=ticket(CaptureVersions11.id(digest,fp,false,true))
        assertEquals("waiting_pair",watchEntry92(dao,source).first().state)
        val q=ticket(CaptureVersions11.id(digest,fp,true),source+"2","blocked_base")
        val blocked=watchEntry92(dao,source).first()
        assertEquals("blocked_pair",blocked.state)
        assertFalse(blocked.eligible)
        assertEquals(full.ticket,blocked.ticket)
        dao.finish(q,"content://ready-q")
        assertTrue(watchEntry92(dao,source).first().eligible)
    }
}
