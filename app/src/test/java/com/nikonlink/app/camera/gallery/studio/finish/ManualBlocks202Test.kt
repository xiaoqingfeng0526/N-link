package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.portrait.api.Target
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=Application::class)
class ManualBlocks202Test {
    private val app=RuntimeEnvironment.getApplication()
    private val a="content://media/external/file/20401"
    private val b="content://media/external/file/20402"
    private val sha="a".repeat(64)
    private val layer=PortraitLayer("textured","r-202","1".repeat(64),.52f,Target.MAIN_FACE)
    private fun recipe(p:PortraitLayer?=layer)=FinishRecipe(color=ColorLayer(portrait=p))
    private val blocks=ManualBlocks202(app)

    @Test fun keyIsAnalysisNotSliderStyleOrBasename() {
        val p=recipe()
        blocks.record(a,p,true)
        val reopened=ManualBlocks202(app)
        val adjusted=recipe(layer.copy(strength=.73f)).copy(export=ExportLayer(sizeMode=SizeMode.SOURCE))
        assertTrue(reopened.pending("content://media/external_primary/images/media/20401",adjusted))
        assertFalse(reopened.pending(b,p))
        assertFalse(reopened.pending("file:///test/20401",p))
        assertFalse(reopened.pending(a,recipe(null)))
        assertFalse(reopened.pending(a,recipe(layer.copy(strength=0f))))
        val selected=layer.copy(target=Target.SELECTED_THIS_IMAGE,selectedSource=sha,selected=listOf(2))
        val alternate=recipe(selected)
        assertFalse(reopened.pending(a,alternate))
        reopened.record(a,alternate,true)
        for(other in listOf(selected.copy(selected=listOf(1)),selected.copy(revision="obsolete"),
            selected.copy(models="2".repeat(64)),selected.copy(selectedSource="b".repeat(64)),
            selected.copy(nativeTexture=true)))assertFalse(reopened.pending(a,recipe(other)))
        reopened.record(b,p,false)
        reopened.record(a,alternate,false)
        reopened.record(a,recipe(null),false)
        assertFalse(reopened.pending(a,alternate))
        assertTrue(reopened.pending(a,p))
        val data=app.getSharedPreferences("manual_portrait202",Context.MODE_PRIVATE).all
        assertEquals(1,data.size)
        assertTrue(data.keys.single().matches(Regex("[0-9a-f]{64}")))
        assertEquals(true,data.values.single())
        reopened.record(a,adjusted,false)
        assertFalse(blocks.pending(a,p))
    }

    @Test fun onlyPendingExactSourceInFilmIsExcludedAndOtherPhotosStillQueue()=runBlocking {
        val db=Room.inMemoryDatabaseBuilder(app,NLinkDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao=db.studioDao()
            EditorBatch154.save(db,a,recipe(),true,sha)
            EditorBatch154.save(db,b,recipe(),true,"b".repeat(64))
            val old=checkNotNull(dao.get(b))
            blocks.record(b,old.value(),true)
            val calls=mutableListOf<String>()
            val issue=EditorBatch154.every(listOf(b,a,b),{it}) {
                EditorBatch154.enqueue(db,it,"SAME.NEF",blocks)?.let { j->calls+=j.source }
            }
            assertTrue(issue?.message?.contains("重新计算人像")==true)
            assertEquals(listOf(a),calls)
            assertNull(dao.viewHead92(b))
            assertEquals(old,dao.get(b))
            assertNull(EditorBatch154.enqueue(db,"file:///absent","SAME.NEF",blocks))
            val held=recipe(layer.copy(strength=.9f))
            EditorBatch154.save(db,b,held,true,"b".repeat(64))
            assertTrue(runCatching{EditorBatch154.enqueue(db,b,"SAME.NEF",blocks)}.isFailure)
            assertNull(dao.viewHead92(b))
            blocks.record(b,held,false)
            val j=checkNotNull(EditorBatch154.enqueue(db,b,"SAME.NEF",blocks))
            assertEquals(.9f,j.value().color.portrait!!.strength)
            assertEquals("b".repeat(64),EditorOrigin150.read(j))
            assertEquals(j,EditorBatch154.enqueue(db,b,"SAME.NEF",blocks))
            assertEquals(2,dao.pendingProgress47().size)
            Unit
        }finally{db.close()}
    }

    @Test fun automaticIntakeAndExplicitRetryOfExistingTicketStayIndependent(){
        val db=Room.inMemoryDatabaseBuilder(app,NLinkDatabase::class.java).allowMainThreadQueries().build()
        try{
            val dao=db.studioDao()
            dao.save(a,recipe())
            val manual=checkNotNull(EditorBatch154.enqueue(db,a,"a.jpg",blocks))
            dao.failed(manual.ticket,"retry")
            blocks.record(a,recipe(),true)
            assertTrue(runCatching{EditorBatch154.enqueue(db,a,"a.jpg",blocks)}.isFailure)
            assertEquals("failed",dao.job(manual.ticket)!!.state)
            assertNull(OutputHold154.retry(db,dao,manual.ticket,null))
            assertEquals("queued",dao.job(manual.ticket)!!.state)
            val auto=dao.enqueueReceipt(a,"a.jpg",recipe(),true,sha)
            assertNotEquals(auto.ticket,manual.ticket)
            assertEquals("queued",auto.state)
            assertTrue(auto.automatic)
            assertTrue(blocks.pending(a,recipe()))
            assertEquals(2,dao.pendingProgress47().size)
        }finally{db.close()}
    }
}
