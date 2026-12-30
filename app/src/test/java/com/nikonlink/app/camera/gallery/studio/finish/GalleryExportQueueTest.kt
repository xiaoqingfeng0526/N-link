package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.Callable

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class GalleryExportQueueTest {
    private val uri = "content://media/external/file/784"
    private val draft = FinishRecipe(color = ColorLayer(adjust = Adjust(basic = BasicAdjust(exposure = .35f))))
    private inline fun database(block: (NLinkDatabase) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), NLinkDatabase::class.java)
            .allowMainThreadQueries().build()
        try { block(db) } finally { db.close() }
    }

    @Test fun distinctVariantsUsePersistentQueueWithoutReplacingFastSaveSettings() = database { db ->
        val dao = db.studioDao()
        val first = dao.save(uri, draft)
        fun queue(output: ExportLayer) = db.runInTransaction(Callable {
            queueGalleryCopy(dao, uri, "photo.jpg", draft, output)
        })
        val original = draft.export.copy(sizeMode = SizeMode.SOURCE, toDownloads = true)
        val compact = draft.export.copy(jpegQuality = 34, toDownloads = true)
        val a = queue(original)
        val b = queue(compact)
        assertNotEquals(a.ticket, b.ticket)
        assertEquals(a.ticket, queue(original).ticket)
        assertEquals(first, dao.get(uri))
        assertEquals(draft.copy(export = original), a.value())
        assertEquals(draft.copy(export = compact), b.value())
        assertEquals(first.revision, a.revision)
        assertFalse(a.automatic)
        assertEquals(a.ticket, dao.next()!!.ticket)
        dao.finish(a, "content://media/external/file/789")
        assertEquals(a.ticket, dao.result("content://media/external/file/789")!!.ticket)
        assertEquals(draft.export, dao.get(uri)!!.value().export)
        assertFalse(dao.get(uri)!!.pending)
    }

    @Test fun olderVariantCannotOverwriteOrFinalizeTheUsersNewerEdit() = database { db ->
        val dao = db.studioDao()
        dao.save(uri, draft)
        val newer = draft.copy(color = draft.color.copy(adjust = Adjust(basic = BasicAdjust(exposure = .71f))))
        dao.save(uri, newer)
        val output = draft.export.copy(sizeMode = SizeMode.SOURCE)
        val original = db.runInTransaction(Callable { queueGalleryCopy(dao, uri, "photo.jpg", draft, output) })
        assertEquals(draft.copy(export = output), original.value())
        assertEquals(-1L, original.revision)
        dao.finish(original, "content://media/external/file/790")
        assertEquals(newer, dao.get(uri)!!.value())
        assertTrue(dao.get(uri)!!.pending)
        assertNull(dao.latestAutomatic())
    }

    @Test fun explicitSavesAfterUpgradePublishAgainWithoutRequeueingOldJobs() = database { db ->
        val dao = db.studioDao()
        val edit = dao.save(uri, draft)
        val output = draft.export.copy(sizeMode=SizeMode.SOURCE)
        val oldRecipe = FinishJson.toJson(draft.copy(export=output)).toString()
        val hash = FinishJson.sha256(oldRecipe.encodeToByteArray())
        val oldDest = "content://media/external/file/800"
        val manualDest = "content://media/external/file/801"
        val autoDest = "content://media/external/file/802"
        val old = com.nikonlink.app.shared.data.StudioJob(
            "gallery-copy:$uri:" + edit.revision + ":" + hash,uri,"photo.jpg",edit.revision,oldRecipe,false,1L)
        val oldManual = old.copy(ticket="manual:$uri:"+edit.revision,recipe=FinishJson.toJson(draft).toString())
        val oldAuto = old.copy(ticket="auto:bytes:original-receipt",automatic=true)
        for ((job,dest) in listOf(old to oldDest,oldManual to manualDest,oldAuto to autoDest)){
            dao.insert(job);dao.finish(job,dest)
        }
        fun queue()=db.runInTransaction(Callable {queueGalleryCopy(dao,uri,"photo.jpg",draft,output)})
        val gallery=queue()
        val manual=dao.enqueue(uri,"photo.jpg",draft,false)
        assertNotEquals(old.ticket,gallery.ticket)
        assertNotEquals(oldManual.ticket,manual.ticket)
        assertEquals(gallery.ticket,queue().ticket)
        assertEquals(manual.ticket,dao.enqueue(uri,"photo.jpg",draft,false).ticket)
        assertEquals(old.ticket,dao.result(oldDest)!!.ticket)
        assertEquals(oldManual.ticket,dao.result(manualDest)!!.ticket)
        assertEquals(oldAuto.ticket,dao.enqueueReceipt(uri,"photo.jpg",draft,true,"original-receipt").ticket)
        assertEquals(autoDest,dao.result(autoDest)!!.destination)
        assertEquals(draft,dao.get(uri)!!.value())
        dao.finish(gallery,"content://media/external/file/803")
        assertEquals("done",queue().state)
        dao.finish(manual,"content://media/external/file/804")
        assertEquals("done",dao.enqueue(uri,"photo.jpg",draft,false).state)
    }


    @Test fun preUpgradeGalleryCopyRetainsPendingAndUnchangedVersions() = database { db ->
        val dao = db.studioDao()
        val guided = draft.copy(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(highlights=-31f))),
            export=ExportLayer(sizeMode=SizeMode.SOURCE))
        for ((n,name) in listOf("a.jpg","b.NEF","c.JPEG","d.jpg").withIndex()) {
            val src = "$uri/$n"
            val edit = if (n==3) draft else guided
            val row = dao.save(src, edit)
            val v1 = FinishJson.toJson(edit).apply { put("version",1); remove("jpegTone") }.toString()
            val id = "gallery-copy:"+edit.manualEpoch48()+":"+src+":"+row.revision+":"+FinishJson.sha256(v1.encodeToByteArray())
            val prev = com.nikonlink.app.shared.data.StudioJob(id,src,name,row.revision,v1,false,0L,
                state=if(n==2)"queued" else "done",destination=if(n==2)"" else "content://previous/$n")
            dao.insert(prev)
            fun queue()=db.runInTransaction(Callable {queueGalleryCopy(dao,src,name,edit,edit.export)})
            val next=queue()
            assertEquals(n==0,next.ticket!=id)
            assertEquals(next,queue())
            assertEquals(prev,dao.job(id))
        }
    }
}
