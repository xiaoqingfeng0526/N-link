package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.export.ExportFrame.ExifSummary
import org.junit.Assert.*
import org.junit.Test

class MarkComposerTest {
    @Test fun loupeStaysInsideVisibleCropAndHasThreeTimesMagnification() {
        val layout = LayoutLayer("CLASSIC_PRINT", OutputRatio.R1_1, privateParams = mapOf(
            "loupe" to "true", "loupeFocusX" to "1.5", "loupeFocusY" to "-1"))
        val plan = com.nikonlink.app.camera.gallery.studio.FrameCompiler.compile(layout.frameSpec(false), 1600, 900)
        val photos = layout.withLoupe(plan).layers
            .filterIsInstance<com.nikonlink.app.camera.gallery.studio.FrameLayer.Photo>()
        assertEquals(2, photos.size)
        val (base, detail) = photos
        assertEquals(base.src.right, detail.src.right)
        assertEquals(base.src.top, detail.src.top)
        assertEquals(3.0, detail.dst.width.toDouble() / detail.src.width, 0.05)
    }

    @Test fun variablesAndMissingValues() {
        val photo = FinishPhoto(ExifSummary("Z", null, "35mm", "f/2", "1/80", "200"), "2026-05-06", "a")
        assertEquals("2026 2026-05-06 Z  35mm f/2 1/80 200 {other}",
            photo.expand("{year} {date} {camera} {lens} {focal} {aperture} {shutter} {iso} {other}"))
    }

    @Test fun freeAndGridRemainOnCanvas() {
        fun place(grid: Int, free: Float = 0f) = MarkComposer.position(100f, 20f, 4f, grid, free)
        assertEquals(listOf(4f, 40f, 76f), (0..2).map { place(it) })
        assertEquals(4f, place(-1, -1f))
        assertEquals(65f, place(-1, .75f))
        assertEquals(76f, place(-1, 1f))
    }
}
