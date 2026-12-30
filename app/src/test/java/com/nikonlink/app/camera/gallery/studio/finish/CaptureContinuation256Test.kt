package com.nikonlink.app.camera.gallery.studio.finish

import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.ui.processing.RecipeHistory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class CaptureContinuation256Test {
    @get:Rule val files = TemporaryFolder()

    @Test fun captureThenEditThenPairThenReopen() {
        val app = RuntimeEnvironment.getApplication()
        val name = "paired-256.db"
        val jpeg = "file:///owned/receipt.jpg"
        val raw = "content://media/external/file/123"
        val a = "a".repeat(64)
        val b = "b".repeat(64)
        fun at(ev: Float) = FinishRecipe(color = ColorLayer(adjust = Adjust(basic = BasicAdjust(exposure = ev))))
        val capture = at(.5f)
        val manual = at(-1f)
        val records = files.newFolder()
        fun open() = CaptureRecipe256(records, files.root)
        fun db() = Room.databaseBuilder(app, NLinkDatabase::class.java, name).allowMainThreadQueries().build()
        fun withDatabase(block: (NLinkDatabase) -> Unit) {
            val database = db()
            try { block(database) } finally { database.close() }
        }
        fun jobs(db: NLinkDatabase) = db.openHelper.readableDatabase.query("SELECT count(*) FROM studio_jobs")
            .use { it.moveToFirst(); it.getInt(0) }
        try {
            withDatabase { db ->
                val dao = db.studioDao()
                val frozen = open()
                frozen.remember(jpeg, a, capture)
                dao.enqueueReceipt(jpeg, "DSC.JPG", capture, true, a)
                EditorBatch154.save(db, jpeg, manual, true, null)
                dao.rate(raw, 4, true)
                val current = CaptureMapping256.toRaw(dao.get(jpeg)!!.value()) { true }
                val initial = CaptureMapping256.toRaw(frozen.read(jpeg, a)!!) { true }
                frozen.rememberRaw(raw, b, initial, jpeg, a)
                val rawEdit = RawRecipe47.first(raw, dao.get(raw), FinishJson.toJson(current).toString())!!
                dao.put(EditorBatch154.paired158(rawEdit, b))
                assertEquals(1, jobs(db))
            }
            withDatabase { db ->
                val dao = db.studioDao()
                val prior = dao.get(raw)!!
                assertEquals(4, prior.stars)
                assertTrue(prior.favorite)
                assertEquals(-1f, prior.value().color.adjust.basic.exposure)
                val snapshot = open().readRaw(raw, b, jpeg, a)!!
                val edit = RecipeHistory(prior.value()).edit(CaptureMapping256.restore(prior.value(), snapshot), 10)
                EditorBatch154.save(db, raw, edit.current, true, b)
                assertEquals(.5f, dao.get(raw)!!.value().color.adjust.basic.exposure)
                assertEquals(-1f, dao.get(jpeg)!!.value().color.adjust.basic.exposure)
                assertEquals(prior.value(), edit.undo().current)
                assertEquals(1, jobs(db))
                assertNotNull(EditorBatch154.enqueue(db, raw, "DSC.NEF"))
                assertEquals(2, jobs(db))
            }
        } finally { app.deleteDatabase(name) }
    }
}
