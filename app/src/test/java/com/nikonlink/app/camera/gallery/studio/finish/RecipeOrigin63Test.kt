package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.data.PhotoEdit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class RecipeOrigin63Test {
    private val fresh = FinishRecipe.fresh63()
    private val legacy get() = FinishJson.fromJson(org.json.JSONObject("""{"version":1}"""))
    private val tone = ColorLayer(adjust = Adjust(basic = BasicAdjust(shadows = .35f)))

    @Test fun selectingPhotosDoesNotRetagAnOldEditOrRating() {
        val blank: PhotoEdit? = null
        val old = PhotoEdit("old", """{"version":1}""", revision = 3, exported = 3)
        val rated = old.copy(source = "rated", stars = 4, revision = 0, exported = 0)
        assertEquals(legacy,old.editorRecipe63())
        assertEquals(fresh,blank.editorRecipe63())
        assertEquals(fresh, rated.editorRecipe63())
        assertEquals(legacy, old.editorRecipe63())
        val saved = PhotoEdit("new", FinishJson.toJson(fresh.copy(color = tone)).toString())
        assertEquals(fresh.copy(color = tone), saved.editorRecipe63())
        assertEquals(legacy, rated.value())
    }

    @Test fun emptyAndResetDoNotDirtyRawOrStudio() {
        assertFalse(RawRecipe47.shouldFlush(fresh))
        assertTrue(fresh.sameStudioEffect(legacy))
        val edit = fresh.copy(color = tone)
        assertTrue(RawRecipe47.shouldFlush(edit))
        assertTrue(edit.sameStudioEffect(legacy.copy(color = tone)))
        assertFalse(edit.sameStudioEffect(legacy))
        val reset = edit.copy(color = ColorLayer())
        assertEquals(fresh,reset)
        assertFalse(RawRecipe47.shouldFlush(reset))
    }

    @Test fun currentAutoDraftFollowsItsSourceAndOriginalDeliveryStaysOriginal() {
        val auto = AutoStudio(enabled = true)
        assertEquals(fresh, auto.recipe(fresh, null))
        assertEquals(legacy, auto.recipe(legacy, null))
        val old = legacy.copy(color = tone)
        val previous = auto.choose(StudioSource.PREVIOUS)
        assertEquals(old, previous.editorSeed63(previous.preview(fresh, old)))
        assertEquals(old, auto.choose(StudioSource.FIXED, old).recipe(fresh, null))
        val original = auto.choose(StudioSource.ORIGINAL)
        assertEquals(legacy, original.recipe(old, null))
        assertEquals(fresh, original.editorSeed63(original.preview(old, null)))
    }

    @Test fun blankSyncCannotPromoteRatingToPendingOrSuppressTheFirstTicket() {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            org.robolectric.RuntimeEnvironment.getApplication(),
            com.nikonlink.app.shared.data.NLinkDatabase::class.java).allowMainThreadQueries().build()
        try {
            val dao = db.studioDao()
            dao.put(PhotoEdit("before", """{"version":1}""", stars = 4, revision = 0))
            dao.rate("after", 4, true)
            val ids = listOf("before", "after")
            val initial = ids.map { dao.get(it) }
            dao.sync(ids, fresh, RecipeScope.MARKS_ONLY)
            dao.sync(ids, legacy, RecipeScope.LAYOUT_ONLY)
            dao.sync(ids, legacy, RecipeScope.COLOR_ONLY)
            assertEquals(initial, ids.map { dao.get(it) })
            val auto = fresh.copy(color = tone)
            dao.enqueueReceipt("before", "a.jpg", auto, true, "1".repeat(64))
            dao.sync(listOf("after"), auto, RecipeScope.COLOR_ONLY)
            for (id in ids) {
                val row = checkNotNull(dao.get(id))
                assertEquals(4, row.stars)
                assertEquals(1L, row.revision)
                assertEquals(auto, row.value())
            }
        } finally { db.close() }
    }

    @Test fun resetUndoRedoAndReopenAfterMigration() {
        for (seed in listOf(fresh, legacy)) {
            val edit = seed.copy(color = tone)
            val h = com.nikonlink.app.ui.processing.RecipeHistory(seed)
                .edit(edit, 100L).edit(edit.copy(color = ColorLayer()), 900L)
            assertEquals(seed, h.current)
            assertEquals(edit, h.undo().current)
            assertEquals(seed, h.undo().redo().current)
            val reset = PhotoEdit("photo", FinishJson.toJson(h.current).toString(), revision = 2)
            assertEquals(seed, reset.editorRecipe63())
        }
    }

    @Test fun unsupportedVersionAndInconsistentTagAreDistinguishable() {
        val future = FinishJson.UnsupportedVersionException(9).message.orEmpty()
        assertTrue(future.contains("1 和 2"))
        for (bad in listOf("""{"version":2}""", """{"version":1,"jpegTone":"AUTO_V1"}""")) {
            val error = runCatching { FinishJson.fromJson(org.json.JSONObject(bad)) }.exceptionOrNull()
            assertTrue(error is FinishJson.UnsupportedVersionException)
            assertTrue(error?.message.orEmpty().contains("字段不匹配"))
        }
    }

    @Test fun syncOnlyCopiesSelectedFields() {
        val old = legacy.copy(color = tone)
        val target = fresh.copy(color = ColorLayer())
        assertEquals(tone, old.applyTo(target, RecipeScope.COLOR_ONLY).color)
        assertEquals(target.color, target.applyTo(old, RecipeScope.ALL).color)
        assertEquals(target.color, old.applyTo(target, RecipeScope.MARKS_ONLY).color)
    }
}
