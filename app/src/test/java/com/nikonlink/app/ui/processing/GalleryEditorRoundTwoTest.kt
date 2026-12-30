package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.ExportLayer
import com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe
import com.nikonlink.app.camera.gallery.studio.finish.SizeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryEditorRoundTwoTest {
    @org.junit.Test fun rawEstimateUsesProviderUnsuffixedEditorSource() {
        org.junit.Assert.assertTrue(nefGallerySource("", "DSC_0413.NEF", "image/jpeg"))
        org.junit.Assert.assertTrue(nefGallerySource("", null, "IMAGE/X-NIKON-NEF; foo=bar"))
        org.junit.Assert.assertTrue(nefGallerySource("capture.nef", null, null))
        org.junit.Assert.assertFalse(nefGallerySource("", "DSC_0413.jpg", "image/jpeg"))
        org.junit.Assert.assertFalse(nefGallerySource(null, null, "application/octet-stream"))
    }

    @Test fun repeatedPressUsesTheCurrentLayer() {
        assertEquals(GalleryPage.GROUPS, galleryToolDestination(GalleryPage.MAIN, GalleryPage.GROUPS))
        assertEquals(GalleryPage.LIGHT, galleryToolDestination(GalleryPage.GROUPS, GalleryPage.LIGHT))
        assertEquals(GalleryPage.GROUPS, galleryToolDestination(GalleryPage.LIGHT, GalleryPage.LIGHT))
        assertEquals(GalleryPage.MAIN, galleryToolDestination(GalleryPage.GROUPS, GalleryPage.GROUPS))
        assertEquals(GalleryPage.COLOR, galleryToolDestination(GalleryPage.LIGHT, GalleryPage.COLOR))
    }
    private val recipe = FinishRecipe()
    private val original = ExportLayer(sizeMode = SizeMode.SOURCE)
    private val social = ExportLayer()
    private val ample = 560L shl 20

    @Test fun estimatesSocAndOriginalForBothOrientations() {
        val horizontal = GalleryExportInput(6000, 4000, 1)
        val rotated = GalleryExportInput(6000, 4000, 6)
        assertEquals(GalleryPixelEstimate(2560, 1707, false), estimateGalleryPixels(horizontal, recipe, social, ample))
        assertEquals(GalleryPixelEstimate(1707, 2560, false), estimateGalleryPixels(rotated, recipe, social, ample))
        assertEquals(GalleryPixelEstimate(6000, 4000, false), estimateGalleryPixels(horizontal, recipe, original, ample))
        assertEquals(GalleryPixelEstimate(4000, 6000, false), estimateGalleryPixels(rotated, recipe, original, ample))
    }

    @Test fun estimatesExistingHeapFallbackAndDoesNotUpscale() {
        val large = GalleryExportInput(6000, 4000, 8)
        val constrained = estimateGalleryPixels(large, recipe, original, 192L shl 20)
        assertEquals(GalleryPixelEstimate(1707, 2560, true), constrained)
        val small = estimateGalleryPixels(GalleryExportInput(101, 151, 1), recipe, original, 192L shl 20)
        assertFalse(small.constrained)
        assertEquals(GalleryPixelEstimate(101, 151, false), small)
    }

    @Test fun treeCountsAllDescendantsButKeepsSiblingLevels() {
        val groups = mapOf("" to 1, "Film" to 3, "Film / Warm" to 2, "Film / Warm / Night" to 5, "Film2" to 7)
        assertEquals(mapOf("Film" to 10, "Film2" to 7), presetChildren(groups, ""))
        assertEquals(mapOf("Warm" to 7), presetChildren(groups, "Film"))
        assertEquals(mapOf("Night" to 5), presetChildren(groups, "Film / Warm"))
        assertTrue(presetChildren(groups, "Fil").isEmpty())
        val p = GalleryPresetPath(GalleryPresetKind.FOLDER, "id", "Film / Warm")
        assertEquals(p.copy(prefix = "Film"), p.parent())
        assertEquals(GalleryPresetPath(GalleryPresetKind.LIBRARY), p.parent().parent().parent())
        assertEquals(GalleryPresetPath(), p.parent().parent().parent().parent())
    }
}
