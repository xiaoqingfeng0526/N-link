package com.nikonlink.app.ui.processing


import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Test

class RecipeHistoryTest {
    private val initial = FinishRecipe()
    private val warm = initial.copy(color = ColorLayer(ColorSource.BUILTIN, BuiltinFilter.WARM_FILM))
    private val weak = warm.copy(color = warm.color.copy(filterIntensity = .5f))
    private val faint = warm.copy(color = warm.color.copy(filterIntensity = .1f))

    @Test fun dragCoalescesWithoutMergingButtonOrDifferentControl() {
        val history = RecipeHistory(initial).edit(warm, 0).edit(weak, 10, "intensity").edit(faint, 80, "intensity")
        assertEquals(warm, history.undo().current)
        assertEquals(initial, history.undo().undo().current)
        assertEquals(faint, history.undo().redo().current)
        val framed = faint.copy(layout = LayoutLayer("POSTCARD"))
        assertEquals(faint, history.edit(framed, 100).undo().current)
        assertEquals(faint, history.edit(weak, 120, "brightness").undo().current)
        assertEquals(faint, history.edit(weak, 1000, "intensity").undo().current)
    }

    @Test fun undoThenEditDropsRedoAndDoesNotEraseTheOtherLayers() {
        val edited = warm.copy(marks = MarksLayer(exifPlate = true), export = ExportLayer(jpegQuality = 88))
        val history = RecipeHistory(initial).edit(edited, 0).edit(faint, 1).undo()
        assertTrue(history.canRedo)
        assertEquals(edited, history.current)
        assertFalse(history.edit(weak, 2).canRedo)
        assertFalse(history.undo().canUndo)
    }
}
