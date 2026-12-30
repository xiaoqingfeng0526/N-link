package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class ViewedQueueRoom92Test {
    private val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),NLinkDatabase::class.java)
        .allowMainThreadQueries().build()
    private val dao=db.studioDao()
    private val p=ViewedPriority92()
    private var created=0L
    private fun add(id:String,source:String="content://one/card1/$id",state:String="queued"){
        db.openHelper.writableDatabase.execSQL(
            "INSERT INTO studio_jobs(ticket,source,name,revision,recipe,automatic,created,state,destination,failure) "+
                "VALUES(?,?,'DSC.jpg',1,'{}',1,?,?,'','')",arrayOf<Any>(id,source,++created,state))
    }
    private fun set(id:String,state:String) {
        db.openHelper.writableDatabase.execSQL("UPDATE studio_jobs SET state=? WHERE ticket=?",arrayOf(state,id))
    }
    private fun view(source:String,id:String)=p.pin(p.start(),dao.viewHead92(source),id)
    private fun next(vararg active:String)=p.next(dao,active.toList())?.ticket
    @After fun close(){db.close()}

    @Test fun beyondHistoryLimitAndActiveWorkStayExcluded() {
        add("first",state="running")
        add("second")
        add("target","content://two/card2/17")
        repeat(110){add(it.toString())}
        assertEquals("second",next("first"))
        assertTrue(view("content://two/card2/17","target"))
        assertEquals("target",next("first"))
        assertEquals("second",next("first","target"))
        assertEquals("first",next())
        assertEquals("queued",dao.readyTicket92("target")?.state)
    }

    @Test fun supersededOrBlockedWorkNeverWinsOverFifo() {
        val source="content://two/card2/17"
        add("normal")
        add("old",source)
        assertTrue(view(source,"old"))
        add("new",source)
        assertEquals("normal",next())
        assertFalse(view(source,"old"))
        assertTrue(view(source,"new"))
        set("new","blocked_base")
        assertEquals("normal",next())
        set("new","queued")
        assertEquals("normal",next())
    }

    @Test fun pairedFullOnlyPromotesOwnQuickAndHonorsBlockedModel() {
        val id="a".repeat(64)
        val hash="b".repeat(64)
        val q=CaptureVersions11.id(id,hash,true)
        val full=CaptureVersions11.id(id,hash,false,true)
        val source="content://two/card2/17"
        add("normal")
        add(full,source)
        assertTrue(view(source,full))
        assertEquals("normal",next())
        add(q,"content://two/card2/18","blocked_model")
        assertEquals("normal",next())
        set(q,"queued")
        assertEquals(q,next())
        set(q,"running")
        assertEquals("normal",next(q))
        set(q,"done")
        assertEquals(full,next())
        p.consumed(requireNotNull(dao.readyTicket92(full)))
        assertEquals("normal",next())
    }
}
