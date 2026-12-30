package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.nikonlink.app.camera.gallery.*
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.common.AppSettings
import java.util.concurrent.Callable
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class Quick169Test {
    private val app get()=RuntimeEnvironment.getApplication()
    private val source="content://media/external/file/411"
    private val second="content://media/external/file/412"
    private val jpeg="content://media/external/file/413"
    private val jpg=ExportLayer(jpegQuality=83)
    private val png=jpg.copy(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG)
    private val edit=FinishRecipe.fresh63().copy(export=jpg)
    private val rawPng=edit.copy(export=png)
    private val shaA="a".repeat(64)
    private val shaB="b".repeat(64)
    private val prefs get()=app.getSharedPreferences("studio",Context.MODE_PRIVATE)
    private fun <T> store(block:(FinishStore)->T):T {
        val store=FinishStore(app,AppSettings(app))
        try{return block(store)}finally{store.editorScope.cancel();store.pipeline.shutdown()}
    }
    private fun db(name:String,block:(NLinkDatabase)->Unit) {
        val db=Room.databaseBuilder(app,NLinkDatabase::class.java,name).allowMainThreadQueries().build()
        try{block(db)}finally{db.close()}
    }

    private fun com.nikonlink.app.shared.data.StudioDao.seed(mode:AutoDelivery11=AutoDelivery11.QUICK,
        r:FinishRecipe=rawPng,paired:Boolean=false, fallback:Boolean=false, name:String="Single.NEF") =
        enqueueCaptureVersions(source,name,"d".repeat(64),FinishJson.toJson(r).toString(),
            r,mode.name,paired,fallback)

    @Test fun quickIsSeparateFromPngAndExplicitManualAfterReopen() {
        db("quick169"){db->
            val dao=db.studioDao()
            dao.rate(source,4,true)
            val quick=dao.seed().single()
            val first=dao.get(source)!!
            assertEquals(rawPng,first.value())
            assertEquals(4,first.stars)
            assertTrue(first.favorite)
            assertFalse(first.pending)
            assertEquals(-1L,quick.revision)
            assertEquals(StillFormat129.JPEG,quick.value().export.format)
            assertEquals(SizeMode.SOCIAL,quick.value().export.sizeMode)
            assertNull(EditorBatch154.enqueue(db,source,quick.name))
            dao.failed(quick.ticket,"no space")
            assertNull(EditorBatch154.enqueue(db,source,quick.name))
            dao.retry(quick.ticket)
            dao.finish(quick,"content://fake.receipt/1")
            assertEquals(first,dao.get(source))
            assertEquals(0L,first.exported)
        }
        db("quick169"){db->
            val dao=db.studioDao()
            val quick=dao.seed().single()
            assertEquals("done",quick.state)
            val after=dao.get(source)!!
            assertNull(EditorBatch154.enqueue(db,source,quick.name))
            assertEquals(png,after.value().export)
            assertFalse(after.pending)
            assertFalse(Quick169.seed(after.copy(source=second)))
            assertTrue(after.copy(recipe="{_onlyQuick169").pending)
            assertTrue(after.copy(recipe=after.recipe.replace("PNG","JPEG")).pending)
            assertFalse(Quick169.seed(after.copy(revision=after.revision+1)))
            val explicit=dao.enqueueEditor150(source,quick.name,after.value(),null)
            assertNotEquals(quick.ticket,explicit.ticket)
            assertEquals(png,explicit.value().export)
            assertEquals(after.revision,explicit.revision)
            dao.finish(explicit,"content://fake.receipt/2")
            assertEquals(after.revision,dao.get(source)!!.exported)
            println("quick="+quick.state+" fullDefault="+after.value().export.format+" exported="+after.exported+" batch=none explicit="+explicit.value().export.format)
        }
    }
    @Test fun existingManualSameOrDifferentNeverConsumed() {
        listOf(edit,rawPng).forEachIndexed {i,r->db("manual169-"+i){db->
            val dao=db.studioDao()
            EditorBatch154.save(db,source,r,true,shaA)
            val before=dao.get(source)!!
            val quick=dao.seed().single()
            dao.finish(quick,"content://fake.receipt/1")
            assertEquals(before,dao.get(source))
            val ticket=EditorBatch154.enqueue(db,source,quick.name)!!
            assertEquals(r,ticket.value())
            assertEquals(shaA,EditorOrigin150.read(ticket))
        }}
    }
    @Test fun changedAfterCaptureIsReallyPending() {
        db("changed169"){db->
            val dao=db.studioDao()
            val quick=dao.seed().single()
            val changed=rawPng.copy(photoCrop=PhotoCrop(left=.06f))
            dao.save(source,changed)
            dao.finish(quick,"content://fake.receipt/1")
            val current=dao.get(source)!!
            assertTrue(current.pending)
            assertEquals(changed,EditorBatch154.enqueue(db,source,quick.name)!!.value())
        }
    }
    @Test fun pairedBothFallbackJpegUnchanged() {
        listOf("paired","both","full","fallback","jpeg","jpg-source").forEach { kind->
            db("ordinary-"+kind){db->
                val dao=db.studioDao()
                val group=when(kind) {
                    "both"->dao.seed(AutoDelivery11.BOTH)
                    "full"->dao.seed(AutoDelivery11.FULL)
                    "paired"->dao.seed(paired=true)
                    "fallback"->dao.seed(fallback=true)
                    "jpg-source"->dao.seed(name="Quick.JPG")
                    else->dao.seed(r=edit)
                }
                val current=dao.get(source)!!
                assertFalse(Quick169.seed(current))
                assertTrue(current.pending)
                if(kind=="jpg-source")assertEquals(StillFormat129.JPEG,current.value().export.format)
                if(kind=="both"||kind=="full"){
                    val job=group.single { CaptureVersions11.full(it.ticket) }
                    assertEquals(png,job.value().export)
                    dao.finish(job,"content://fake.receipt/2")
                    assertFalse(dao.get(source)!!.pending)
                }
            }
        }
    }
    @Test fun recoveredConfiguredPngOnQuickOnlyNeverSchedulesFullTicket() {
        check(prefs.edit().putBoolean("studio_enabled",true).putString("studio_delivery11","FULL")
            .putString("studio_output","{").commit())
        store { s->
            assertTrue(s.autoStudio.value.output.pendingOutput154)
            assertTrue(s.confirmAutoOutput154(png,AutoDelivery11.FULL))
            assertEquals(png, s.autoStudio.value.output)
            // Simulate an old release persisting a now-invalid QUICK choice.
            check(prefs.edit().putString("studio_delivery11","QUICK").commit())
        }
        val config=store{it.autoStudio.value}
        assertEquals(AutoDelivery11.QUICK,config.delivery)
        val r=config.recipe(edit,null)!!
        val name="Only.NEF"
        val f=CameraFile(91,name,54_000,0xb103,1,CameraFileFormat.RAW,1734000000000L)
        val output=planCameraIntake(CameraIntakeOrigin.CAPTURE,listOf(f),true,true,AutoOutput.Mode.BOTH,r,"DCIM","camera",delivery=config.delivery).outputs.getValue(91)
        val fresh=checkNotNull(output.recipe)
        db("recovery169"){db->
            val dao=db.studioDao()
            val quick=dao.enqueueCaptureVersions(source,name,"d".repeat(64),FinishJson.toJson(fresh).toString(),fresh,output.delivery.name).single()
            dao.finish(quick,"content://fake.receipt/1")
            val after=dao.get(source)!!
            val batch=EditorBatch154.enqueue(db,source,name)
            println("after valid PNG recovery and switching QUICK: configured="+r.export.format+" role="+output.delivery+" ticket="+quick.value().export.format+" edit="+after.value().export.format+" pending="+after.pending+" immediateBatch="+batch?.value()?.export?.format)
            assertEquals(StillFormat129.JPEG,quick.value().export.format)
            assertEquals(png,after.value().export)
            assertFalse(after.pending)
            assertNull(batch)
        }
    }

    @Test fun userTransitionCannotPersistIncompatibleOutputOrSilentlyReplaceChoice() {
        check(prefs.edit().clear().commit())
        store { s ->
            val chosen=s.autoStudio.value.copy(enabled=true, delivery=AutoDelivery11.BOTH,output=png)
            s.configureAuto(chosen)
            val frozen=prefs.all.toMap()
            val activation=s.intakeState()
            s.configureAuto(chosen.copy(delivery=AutoDelivery11.QUICK))
            println("delivery="+s.autoStudio.value.delivery+" warning="+s.status.value.warning)
            assertEquals(chosen,s.autoStudio.value)
            assertEquals(frozen,prefs.all)
            assertEquals(activation,s.intakeState())
            assertTrue("JPEG" in s.status.value.warning)
            s.configureAuto(chosen.copy(output=png.copy(sizeMode=SizeMode.SOCIAL)))
            assertEquals(frozen,prefs.all)
            assertTrue("原尺寸" in s.status.value.warning)
            s.configureAuto(chosen.copy(output=png.copy(ultraHdr=true)))
            assertEquals(frozen,prefs.all)
            assertTrue("SDR" in s.status.value.warning)
            s.configureAuto(chosen.copy(output=jpg))
            assertEquals("",s.status.value.warning)
            assertEquals(jpg,s.autoStudio.value.output)
        }
        store { s ->
            assertEquals(AutoDelivery11.BOTH,s.autoStudio.value.delivery)
            assertEquals(jpg,s.autoStudio.value.output)
        }
    }
    @Test fun legacyConflictWarnsUntilRepairedAndNeverBlocksDisable() {
        check(prefs.edit().clear().putBoolean("studio_enabled",true)
            .putString("studio_delivery11","QUICK")
            .putString("studio_output",FinishJson.toJson(png).toString()).commit())
        store { s ->
            val old=s.autoStudio.value
            assertTrue("JPEG" in s.status.value.warning)
            assertTrue(old.enabled)
            assertEquals(png,old.output)
            val off=old.copy(enabled=false)
            s.configureAuto(off)
            assertEquals(off,s.autoStudio.value)
            s.configureAuto(old)
            assertEquals(off,s.autoStudio.value)
            assertFalse(prefs.getBoolean("studio_enabled",true))
            s.configureAuto(off.copy(delivery=AutoDelivery11.FULL))
            assertEquals("",s.status.value.warning)
            s.onWarning("keep_other_warning")
            s.configureAuto(s.autoStudio.value.copy(enabled=true))
            assertEquals("keep_other_warning",s.status.value.warning)
        }
        store { s ->
            assertEquals(AutoDelivery11.FULL,s.autoStudio.value.delivery)
            assertEquals(png,s.autoStudio.value.output)
            assertTrue(s.autoStudio.value.enabled)
        }
    }
}
