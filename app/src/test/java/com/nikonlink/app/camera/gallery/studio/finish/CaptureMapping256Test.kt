package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.ui.processing.RecipeHistory
import org.junit.Assert.*
import org.junit.Test

class CaptureMapping256Test {
    private val shot = FinishRecipe(
        color = ColorLayer(rawDevelop = RawDevelopMode.CAMERA_REFERENCE,
            adjust = Adjust(basic = BasicAdjust(exposure = .5f)),
            portrait = PortraitLayer("textured", "1", "a".repeat(64), .62f)),
        meta = RecipeMeta(fingerprint = "jpeg"),
        export = ExportLayer(jpegQuality = 75))

    @Test fun independentBaselinesAndHistory() {
        val mapped = CaptureMapping256.toRaw(shot) { error("No geometry") }
        val current = FinishRecipe(color = ColorLayer(adjust = Adjust(basic = BasicAdjust(exposure = -1f))),
            export = ExportLayer(jpegQuality = 97))
        val restored = CaptureMapping256.restore(current, mapped)
        assertEquals(.5f, restored.color.adjust.basic.exposure)
        assertEquals(shot.color.portrait, restored.color.portrait)
        assertEquals(RawDevelopMode.LINEAR, restored.color.rawDevelop)
        assertEquals("", restored.meta.fingerprint)
        assertEquals(current.export, restored.export)
        val history = RecipeHistory(current).edit(restored, 5)
        assertEquals(current, history.undo().current)
        assertEquals(restored, history.undo().redo().current)
        val neutral = CaptureMapping256.restore(restored, FinishRecipe.fresh63())
        assertEquals(FinishRecipe(export = current.export), neutral)
        assertEquals(restored, history.edit(neutral, 10).undo().current)
        assertEquals(75, shot.export.jpegQuality)
    }

    @Test fun sendParametersNotJpegRasterToPairedRaw() {
        val sky = LocalMask(LocalMaskKind.SKY, exposure = .55f, modelTag = "sky.12",
            raster = LocalRaster(1,1,"a"))
        val radial = LocalMask(LocalMaskKind.RADIAL, exposure = -.5f)
        val mixed = shot.copy(photoLocal = PhotoLocal(masks = listOf(radial, sky)))
        assertThrows(IllegalArgumentException::class.java) { CaptureMapping256.toRaw(mixed) { false } }
        val raw = CaptureMapping256.toRaw(mixed) { true }
        assertEquals(listOf(radial), raw.photoLocal.masks)
        assertEquals(LocalMaskKind.SKY, raw.automaticMasks.single().parameters.kind)
        assertNull(raw.automaticMasks.single().parameters.raster)
        assertThrows(IllegalArgumentException::class.java) {
            CaptureMapping256.toRaw(shot.copy(photoLocal = PhotoLocal(masks = listOf(sky, radial)))) { true }
        }
    }
}
