package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.data.StudioDao
import java.util.concurrent.Callable
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class QuickReview170Test {
    private val app get()=RuntimeEnvironment.getApplication()
    private val raw="file:///private/170.NEF"
    private val cam="file:///private/170.JPG"
    private val jpg=FinishRecipe.fresh63().copy(export=ExportLayer(jpegQuality=77))
    private val full=jpg.copy(export=jpg.export.copy(sizeMode=SizeMode.SOURCE))
    private val png=full.copy(export=full.export.copy(format=StillFormat129.PNG))
    private val hand=jpg.copy(photoCrop=PhotoCrop(left=.08f))
    private fun db(name:String,block:(NLinkDatabase)->Unit) {
        val db=Room.databaseBuilder(app,NLinkDatabase::class.java,name).allowMainThreadQueries().build()
        try{block(db)}finally{db.close()}
    }
    private fun StudioDao.auto(mode:String="QUICK",photo:String=raw, r:FinishRecipe=jpg,
        label:String="one",split:Boolean=false,fallback:Boolean=false) =
        enqueueCaptureVersions(photo,photo.substringAfterLast('/'),CaptureVersions11.hash(label),
            FinishJson.toJson(r).toString(),r,mode,split,fallback)
    private fun NLinkDatabase.countJobs() = query("SELECT COUNT(*) FROM studio_jobs",emptyArray()).use {
        check(it.moveToFirst()); it.getInt(0)
    }
    private fun same(mode:String,photo:String,target:FinishRecipe) {
        val name="same"+mode+photo.takeLast(3)+target.export.sizeMode
        db(name){db->
            val dao=db.studioDao()
            dao.rate(photo,4,true)
            dao.save(photo,target)
            val jobs=dao.auto(mode,photo,target)
            val q=jobs.single{CaptureVersions11.quick(it.ticket)}
            dao.finish(q,"content://out/q")
            val afterQ=dao.get(photo)!!
            val second=jobs.singleOrNull{CaptureVersions11.full(it.ticket)}
            if(second!=null) dao.finish(second,"content://out/f")
            val end=dao.get(photo)!!
            println("hand $name qRev="+q.revision+" pendingQ="+afterQ.pending+" fullRev="+second?.revision+" pendingFinal="+end.pending)
            assertEquals(target,end.value())
            assertTrue(end.favorite && end.stars==4)
            assertTrue(afterQ.pending && end.pending)
            assertNotNull(EditorBatch154.enqueue(db,photo,photo.takeLast(7)))
        }
    }
    @Test fun handJpegQuick() = same("QUICK",cam,jpg)
    @Test fun handNefQuick() = same("QUICK",raw,jpg)
    @Test fun handJpegBoth() = same("BOTH",cam,jpg)
    @Test fun handNefBoth() = same("BOTH",raw,jpg)
    @Test fun handNefFull() = same("BOTH",raw,full)

    @Test fun firstAutoOwnsInitialRevisionOnly() {
        db("old"){db->
            val dao=db.studioDao()
            dao.rate(raw,5,true)
            val q=dao.auto(label="old").single()
            assertEquals(1L,q.revision)
            dao.publishing(q.ticket,"")
            dao.save(raw,hand)
            dao.save(raw,jpg)
            dao.auto(label="later")
            assertEquals(2,db.countJobs())
        }
        db("old"){db->
            val dao=db.studioDao()
            val old=dao.auto(label="old").single()
            val later=dao.auto(label="later").single()
            dao.finish(old,"content://x/1")
            assertTrue(dao.get(raw)!!.pending)
            dao.finish(later,"content://x/2")
            println("replay old="+old.revision+" newer="+later.revision+" edit="+dao.get(raw)!!.revision+" pending="+dao.get(raw)!!.pending)
            assertEquals(2,db.countJobs())
            assertTrue(dao.get(raw)!!.pending)
        }
    }
    @Test fun quickSeedReopenAndManualVariantEditAgain() {
        db("seed"){db->
            val dao=db.studioDao()
            dao.rate(raw,3,true)
            val q=dao.auto(r=png).single()
            dao.finish(q,"content://x/3")
            dao.finish(dao.auto(r=png,label="another").single(),"content://x/4")
        }
        db("seed"){db->
            val dao=db.studioDao()
            val q=dao.auto(r=png).single()
            assertEquals(2,db.countJobs())
            assertEquals("done",q.state)
            assertFalse(dao.get(raw)!!.pending)
            assertNull(EditorBatch154.enqueue(db,raw,"170.NEF"))
            val manual=db.runInTransaction(Callable{queueGalleryCopy(dao,raw,"170.NEF",png,jpg.export)})
            dao.finish(manual,"content://x/5")
            assertEquals(png,dao.get(raw)!!.value())
            assertFalse(dao.get(raw)!!.pending)
            val adjusted=png.copy(photoCrop=hand.photoCrop)
            dao.save(raw,adjusted)
            dao.finish(q,"content://x/3")
            dao.finish(manual,"content://x/5")
            assertTrue(dao.get(raw)!!.pending)
            assertEquals(adjusted,EditorBatch154.enqueue(db,raw,"170.NEF")!!.value())
            assertEquals(4,db.countJobs())
            println("seed two completed; restart, manual copy, new edit, replays: pending="+dao.get(raw)!!.pending)
        }
    }
    @Test fun holdRecoveryAfterHandAdjustment() {
        db("held"){db->
            val dao=db.studioDao()
            val held=jpg.copy(export=jpg.export.copy(pendingOutput154=true))
            val q=dao.auto(r=held).single()
            dao.rate(raw,3,true)
            dao.save(raw,jpg)
            assertNull(OutputHold154.retry(db,dao,q.ticket,jpg.export))
            val ready=dao.job(q.ticket)!!
            dao.finish(ready,"content://x/6")
            println("held recovery rev="+ready.revision+" pending="+dao.get(raw)!!.pending)
            assertTrue(dao.get(raw)!!.pending)
        }
    }
    @Test fun sourceAdoptionCannotCarryRevisionAcrossFiles() {
        db("adopt"){db->
            val dao=db.studioDao()
            // Quick fallback is requested only after FULL was admitted for a single NEF.
            dao.auto("FULL",raw,jpg,split=true)
            val fallback=dao.auto(photo=raw,r=jpg,split=true,fallback=true).single()
            dao.save(cam,hand)
            val adopted=dao.auto(photo=cam,r=jpg,split=true).single()
            assertEquals(fallback.ticket,adopted.ticket)
            assertEquals(cam,adopted.source)
            dao.finish(adopted,"content://x/7")
            println("adopt rev="+adopted.revision+" before="+fallback.revision+" pending="+dao.get(cam)!!.pending)
            assertEquals(hand,dao.get(cam)!!.value())
            assertTrue(dao.get(cam)!!.pending)
        }
    }
    @Test fun ordinaryNewCaptureQuickAndBothKeepOwnership() {
        for(mode in listOf("BOTH","QUICK"))db("first"+mode){db->
            val dao=db.studioDao()
            dao.rate(cam,2,false)
            val q=dao.auto(mode,cam).first()
            assertEquals(1L,q.revision)
            dao.finish(q,"content://x/8")
            assertFalse(dao.get(cam)!!.pending)
            assertNull(EditorBatch154.enqueue(db,cam,"170.JPG"))
        }
    }
    @Test fun legacyIntakeNeverOwnsMatchingPriorHandAdjustment() {
        db("legacy"){db->
            val dao=db.studioDao()
            dao.rate(cam,3,true)
            dao.save(cam,jpg)
            val arrival=dao.enqueueReceipt(cam,"170.JPG",jpg,true,"legacy")
            dao.finish(arrival,"content://x/l")
            assertTrue(dao.get(cam)!!.pending)
        }
    }
    @Test fun priorVersionAdoptionRebindsOnlyANewTarget() {
        for(hadHand in listOf(false,true))db("prior"+hadHand){db->
            val dao=db.studioDao()
            val text=FinishJson.toJson(jpg).toString()
            val id=CaptureVersions11.id(CaptureVersions11.hash("one"),CaptureVersions11.hash(text),true)
            dao.insert(com.nikonlink.app.shared.data.StudioJob(id,raw,"170.NEF",
                if(hadHand)1L else -1L,text,true,1L))
            if(hadHand)dao.save(cam,hand)
            val next=dao.auto(photo=cam,split=true).single()
            assertEquals(cam,next.source)
            assertEquals(if(hadHand)-1L else 1L,next.revision)
            dao.finish(next,"content://x/adopt")
            assertEquals(hadHand,dao.get(cam)!!.pending)
        }
    }
}
