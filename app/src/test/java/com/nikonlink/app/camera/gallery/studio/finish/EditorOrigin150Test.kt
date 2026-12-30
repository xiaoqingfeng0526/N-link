package com.nikonlink.app.camera.gallery.studio.finish

import android.app.Application
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = Application::class)
class EditorOrigin150Test {
    private val source = "content://media/external/file/481"
    private val result = "content://media/external/file/891"
    private val a = "a1".repeat(32)
    private val b = "b2".repeat(32)
    private val recipe = FinishRecipe(export = ExportLayer(sizeMode = SizeMode.SOURCE))

    private fun memory(test: (NLinkDatabase) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), NLinkDatabase::class.java)
            .allowMainThreadQueries().build()
        try { test(db) } finally { db.close() }
    }

    @Test fun hdr155OriginSurvivesRestartAndFinishedJobIsNotDuplicated() {
        val hdr = recipe.copy(export = recipe.export.copy(ultraHdr = true))
        val ctx = RuntimeEnvironment.getApplication()
        val name = "hdr155-" + UUID.randomUUID() + ".db"
        fun open() = Room.databaseBuilder(ctx, NLinkDatabase::class.java, name).allowMainThreadQueries().build()
        try {
            val first = open()
            val ticket = try {
                EditorBatch154.save(first, source, hdr, true, a)
                val dao = first.studioDao()
                val request = dao.enqueueEditor150(source, "A.NEF", hdr, a)
                assertEquals(request, EditorBatch154.enqueue(first, source, "A.NEF"))
                assertTrue(EditorOrigin150.tagged155(request.ticket))
                assertFalse(request.ticket.contains(a))
                assertEquals(a, EditorOrigin150.read(request))
                dao.publishing(request.ticket, result)
                request.ticket
            } finally { first.close() }
            val after = open()
            try {
                val dao = after.studioDao()
                val row = dao.job(ticket)!!
                assertEquals(a, EditorOrigin150.read(row))
                assertEquals(hdr, row.value())
                assertEquals(result, row.destination)
                assertEquals(row, dao.enqueueEditor150(source, "other.NEF", hdr, a))
                assertThrows(IllegalArgumentException::class.java) { dao.enqueueEditor150(source, "A.NEF", hdr, b) }
                dao.finish(row, result)
                assertFalse(dao.get(source)!!.pending)
                assertEquals("done", dao.enqueueEditor150(source, "A.NEF", hdr, a).state)
                assertNull(EditorBatch154.enqueue(after, source, "A.NEF"))
            } finally { after.close() }
        } finally { ctx.deleteDatabase(name) }
    }

    @Test fun hdr155ReceiptsDoNotAuthorizeDifferentBytesSourcesOrRecipes() = memory { db ->
        val hdr = recipe.copy(export = recipe.export.copy(ultraHdr = true))
        val dao = db.studioDao()
        val job = dao.enqueueEditor150(source, "A.NEF", hdr, a)
        val removed = JSONObject(job.recipe).also { it.remove("_editorNef150") }.toString()
        val changed = job.recipe.replace(a, b)
        for (bad in listOf(job.copy(recipe = removed), job.copy(recipe = changed),
            job.copy(source = result), job.copy(automatic = true), job.copy(revision = job.revision + 1),
            job.copy(ticket = job.ticket.substringBeforeLast(':')), job.copy(recipe = job.recipe + " "))) {
            assertThrows(IllegalArgumentException::class.java) { EditorOrigin150.read(bad) }
        }
        db.openHelper.writableDatabase.execSQL("UPDATE studio_jobs SET recipe=? WHERE ticket=?",arrayOf(changed,job.ticket))
        assertThrows(IllegalArgumentException::class.java) { dao.finish(job, result) }
        assertThrows(IllegalArgumentException::class.java) { dao.enqueueEditor150(source, "A.NEF", hdr, a) }
        assertEquals("queued", dao.job(job.ticket)!!.state)
        assertTrue(dao.get(source)!!.pending)
    }

    @Test fun hdr155CopyUsesSelectedRecipeWithoutChangingJpegOrCameraTicket() = memory { db ->
        val dao = db.studioDao()
        val hdr = recipe.export.copy(ultraHdr = true, sizeMode = SizeMode.SOCIAL)
        EditorBatch154.save(db, source, recipe, true, a)
        fun variant() = db.runInTransaction(Callable { queueGalleryCopy(dao,source,"A.NEF",recipe,hdr,a) })
        val copy = variant()
        assertEquals(a, EditorOrigin150.read(copy))
        assertEquals(recipe.copy(export = hdr), copy.value())
        assertEquals(copy, variant())
        assertEquals(recipe, dao.get(source)!!.value())
        val signedSdr = dao.enqueueEditor150(source,"A.NEF",recipe,a)
        assertFalse(EditorOrigin150.tagged155(signedSdr.ticket))
        assertNotEquals(signedSdr.ticket, copy.ticket)
        val jpeg = dao.enqueueEditor150(result,"A.jpg",copy.value(),null)
        assertFalse(EditorOrigin150.tagged155(jpeg.ticket))
        assertNull(EditorOrigin150.read(jpeg))
        val automatic = dao.enqueueReceipt(result,"A.NEF",copy.value(),true,"import")
        assertEquals("auto:bytes:import",automatic.ticket)
        assertNull(EditorOrigin150.read(automatic))
    }

    @Test fun hdr155PriorUnsignedReceiptStaysSeparate() = memory { db ->
        val dao = db.studioDao()
        val hdr = recipe.copy(export = recipe.export.copy(ultraHdr = true))
        val old = dao.enqueue(source, "A.NEF", hdr, false)
        assertThrows(IllegalStateException::class.java) { dao.enqueueEditor150(source,"A.NEF",hdr,a) }
        dao.finish(old,result)
        val current = dao.enqueueEditor150(source, "A.NEF", hdr, a)
        assertNotEquals(old.ticket,current.ticket)
        assertEquals(a,EditorOrigin150.read(current))
        assertEquals(old.ticket,dao.result(result)!!.ticket)
        assertNull(EditorOrigin150.read(dao.job(old.ticket)!!))
    }

    @Test fun numericDocumentUsesTheDecodedLabelAndNeverAnotherSelection() {
        val alias = Uri.parse("content://media/external_primary/images/media/481")
        val uri = Uri.parse(source)
        val id = EditorOrigin150.capture(uri, alias, a, "Camera.Nef")
        assertEquals(a, id)
        assertEquals(a, EditorOrigin150.select(source, false, id))
        assertEquals(a, EditorOrigin150.select(source, true, id))
        assertNull(EditorOrigin150.capture(uri, Uri.parse(result), a, "Camera.nef"))
        assertNull(EditorOrigin150.capture(uri, alias, a, "portrait.jpg"))
        assertNull(EditorOrigin150.capture(uri, alias, a.dropLast(1), "Camera.nef"))
        assertNull(EditorOrigin150.capture(uri, null, a, "Camera.nef"))
        val file = Uri.parse("file:///test/Camera.nef")
        assertNull(EditorOrigin150.capture(file, file, a, "Camera.nef"))
        assertNull(EditorOrigin150.select(file.toString(), false, id))
    }

    @Test fun jobOwnsTheBindingAndRetryCannotReassignAReservedRow() = memory { db ->
        val dao = db.studioDao()
        val original = dao.enqueueEditor150(source, "481", recipe, a)
        assertEquals(a, EditorOrigin150.read(original))
        assertFalse(dao.get(source)!!.recipe.contains(a))
        assertEquals(recipe, original.value())
        dao.publishing(original.ticket, result)
        dao.failed(original.ticket, "offline")
        assertThrows(IllegalStateException::class.java) { dao.enqueueEditor150(source, "481", recipe, b) }
        val failed = dao.enqueueEditor150(source, "481", recipe, a)
        assertEquals(original.ticket, failed.ticket)
        assertEquals("failed", failed.state)
        assertEquals(result, failed.destination)
        dao.retry(failed.ticket)
        val again = dao.next()!!
        assertEquals("queued", again.state)
        assertEquals(result, again.destination)
        assertEquals(a, EditorOrigin150.read(again))
        assertEquals(again, dao.enqueueEditor150(source, "other.NEF", recipe, a))
        val bad = JSONObject(original.recipe).put("_editorNef150", "x").toString()
        assertThrows(IllegalArgumentException::class.java) { EditorOrigin150.read(original.copy(recipe = bad)) }
        assertNull(EditorOrigin150.read(original.copy(automatic = true)))
    }

    @Test fun previousDoneKeepsItsReceiptAndBoundTicketsAreIdempotent() = memory { db ->
        val dao = db.studioDao()
        val legacy = dao.enqueue(source, "481", recipe, false)
        assertNull(EditorOrigin150.read(legacy))
        assertThrows(IllegalStateException::class.java) { dao.enqueueEditor150(source, "481", recipe, a) }
        dao.finish(legacy, result)
        val next = dao.enqueueEditor150(source, "481", recipe, a)
        assertNotEquals(legacy.ticket, next.ticket)
        assertEquals(a, EditorOrigin150.read(next))
        assertEquals(next, dao.enqueueEditor150(source, "481", recipe, a))
        assertEquals(legacy.ticket, dao.result(result)!!.ticket)
        assertEquals("done", dao.job(legacy.ticket)!!.state)
        assertNull(EditorOrigin150.read(dao.job(legacy.ticket)!!))
    }

    @Test fun aNewImageAtTheSameUriNeverAdoptsAnOlderPublishedJob() = memory { db ->
        val dao = db.studioDao()
        val old = dao.enqueueEditor150(source, "481", recipe, a)
        dao.finish(old, result)
        val fresh = dao.enqueueEditor150(source, "481", recipe, b)
        assertNotEquals(old.ticket, fresh.ticket)
        assertEquals(b, EditorOrigin150.read(fresh))
        assertEquals(a, EditorOrigin150.read(dao.result(result)!!))
        assertEquals("", fresh.destination)
        assertEquals(fresh, dao.enqueueEditor150(source, "481", recipe, b))
    }

    @Test fun galleryVariantPreservesPngAndDoesNotBindQuickSaveOrCameraSettings() = memory { db ->
        val dao = db.studioDao()
        val initial = dao.save(source, recipe)
        val png = recipe.export.copy(format = StillFormat129.PNG)
        fun queue(id: String?) = db.runInTransaction(Callable {
            queueGalleryCopy(dao, source, "481", recipe, png, id)
        })
        val first = queue(null)
        dao.finish(first, result)
        val current = queue(a)
        assertNotEquals(first.ticket, current.ticket)
        assertEquals(current, queue(a))
        assertEquals(StillFormat129.PNG, current.value().export.format)
        assertEquals(a, EditorOrigin150.read(current))
        assertEquals(initial.value(), dao.get(source)!!.value())
        assertEquals(first.ticket, dao.result(result)!!.ticket)
        assertNull(dao.latestAutomatic())
    }

    @Test fun reopeningDatabaseRecoversOnlyTheOriginalTicketDigest() {
        val app = RuntimeEnvironment.getApplication()
        val name = "editor-origin-150-" + UUID.randomUUID() + ".db"
        fun open() = Room.databaseBuilder(app, NLinkDatabase::class.java, name)
            .allowMainThreadQueries().build()
        try {
            val db = open()
            val ticket = try {
                val dao = db.studioDao()
                val queued = dao.enqueueEditor150(source, "481", recipe, a)
                dao.publishing(queued.ticket, result)
                queued.ticket
            } finally { db.close() }
            val next = open()
            try {
                val dao = next.studioDao()
                val loaded = dao.job(ticket)!!
                assertEquals(result, loaded.destination)
                assertEquals(a, EditorOrigin150.read(loaded))
                assertEquals(loaded, dao.enqueueEditor150(source, "481", recipe, a))
                assertThrows(IllegalStateException::class.java) { dao.enqueueEditor150(source, "481", recipe, b) }
            } finally { next.close() }
        } finally { app.deleteDatabase(name) }
    }

    @Test fun shareScopeIsLocalToOneSynchronousWriterAndClearsAfterCancellation() {
        val io = FinishIo(RuntimeEnvironment.getApplication())
        val uri = Uri.parse(source)
        assertThrows(CancellationException::class.java) {
            io.withEditorDigest150(uri, a) {
                assertEquals(7, io.withEditorDigest150(uri, a) { 7 })
                assertThrows(IllegalArgumentException::class.java) { io.withEditorDigest150(uri, b) { fail() } }
                assertThrows(IllegalArgumentException::class.java) {
                    io.withEditorDigest150(Uri.parse(result), a) { fail() }
                }
                throw CancellationException("cancel")
            }
        }
        assertEquals(8, io.withEditorDigest150(uri, b) { 8 })
    }
}
