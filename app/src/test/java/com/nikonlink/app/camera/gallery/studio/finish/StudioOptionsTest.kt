package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.export.ExportFrame
import com.nikonlink.app.camera.gallery.studio.FrameCompiler
import com.nikonlink.app.shared.common.AppSettings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class StudioOptionsTest {
    private val context = RuntimeEnvironment.getApplication()
    private fun store() = FinishStore(context, AppSettings(context))

    @Test fun selectedFieldsReflowAndPositionsArePrivateToEachFormat() {
        val shot = FinishPhoto(ExportFrame.ExifSummary("Nikon Z 6II", "NIKKOR Z 24-70", "35 mm", "f/4", "1/50", "800"),
            "2026-12-12", "DSC.jpg", "10:10")
        assertEquals("© 2026  Nikon Z 6II", shot.expand("© {year}  {camera}"))
        val l = LayoutLayer("PARAM_BAR").withFields(listOf(PlateField.BODY, PlateField.LENS))
        val spec = l.frameSpec(false)
        val original = FrameCompiler.compile(spec, 1500, 1000, shot.text(l.infoLevel))
        val face = android.graphics.Typeface.DEFAULT
        val row = l.arrange(original, spec, shot, face).layerTexts().single()
        assertEquals("Nikon Z 6II   NIKKOR Z 24-70", row.text)
        assertTrue(row.sizePx > original.layerTexts().first().sizePx)
        val other = l.copy(formatId = "SIDE_NOTES")
        assertNull(other.option("fields"))
        val free = l.setOption("mode", "free").move(PlateField.LENS, .45f, .26f)
        assertEquals(free, FinishJson.fromJson(FinishJson.toJson(FinishRecipe(layout = free))).layout)
        val text = free.arrange(original, spec, shot, face).layerTexts()
        assertEquals(2, text.size)
        assertEquals(original.width * .45f, text.last().x, 1f)
        assertTrue(text.last().baseline < original.height * .4f)
        val noLens = shot.copy(exif = shot.exif.copy(lens = null))
        assertEquals("Nikon Z 6II", l.arrange(original, spec, noLens, face).layerTexts().single().text)
    }

    @Test fun namedLooksPersistRenameAndRemoveWithoutMutatingRecipe() {
        val first = store()
        val before = first.recipe.value
        val warm = StudioLook("日落", ColorLayer(ColorSource.BUILTIN, BuiltinFilter.WARM_FILM, .44f))
        first.updateLook(null, warm)
        val second = store()
        assertEquals(warm, second.looks.value.single())
        val renamed = warm.copy(name = "晨光")
        second.updateLook(warm, renamed)
        assertEquals(renamed, store().looks.value.single())
        second.updateLook(renamed, null)
        assertTrue(store().looks.value.isEmpty())
        assertEquals(before, store().recipe.value)
    }

    @Test fun sideNotesHaveSeparateLinesInsideRightColumnWithEveryAspect() {
        val info = FinishPhoto(ExportFrame.ExifSummary("NIKON Z 6_2", "NIKKOR Z 24-70", "35 mm", "f/4", "1/50", "800"),
            "2026-12-12", "DSC.jpg", "10:10")
        for (ratio in OutputRatio.entries) {
            val layout = LayoutLayer("SIDE_NOTES", ratio, infoLevel = InfoLevel.WITH_LENS,
                privateParams = mapOf("font" to "sans", "bold" to "true", "textSize" to "1.8"))
            val restored = FinishJson.fromJson(FinishJson.toJson(FinishRecipe(layout = layout)))
            assertEquals(layout, restored.layout)
            val plan = FrameCompiler.compile(layout.frameSpec(false), 1500, 1000, info.text(layout.infoLevel))
            val lines = plan.layerTexts()
            assertEquals(listOf("Nikon Z 6 2", "NIKKOR Z 24-70", "35 mm", "f/4", "1/50", "ISO800", "2026-12-12"),
                lines.map { it.text })
            assertTrue(lines.all { it.x >= plan.photo.right && it.x < plan.width && it.baseline < plan.height })
            assertTrue(lines.zipWithNext().all { (a, b) -> a.baseline < b.baseline - b.sizePx })
        }
    }
}
