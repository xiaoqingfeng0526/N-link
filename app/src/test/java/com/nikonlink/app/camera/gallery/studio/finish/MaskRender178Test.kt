package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class MaskRender178Test {
    private val fixture = LocalRaster.of(2, 2, byteArrayOf(0, 125, 255.toByte(), 30))
    private val sky = LocalMask(LocalMaskKind.SKY, raster = fixture, exposure = .7f)
    private val snapshot = FinishRecipe(automaticMasks = listOf(AutoMaskCommand.from(sky)))

    @Test fun noMaterializedSelectionCannotBeAcknowledgedAsSuccessfulManualWork() {
        assertThrows(IllegalArgumentException::class.java) { AutoMaskResolver.requireRenderable178(snapshot) }
        // An unrelated stored sky cannot vouch for a new command.
        assertThrows(IllegalArgumentException::class.java) {
            AutoMaskResolver.requireRenderable178(snapshot.copy(photoLocal = PhotoLocal(masks = listOf(sky))))
        }
        val disabled = snapshot.copy(automaticMasks = listOf(AutoMaskCommand.from(sky.copy(enabled = false))))
        AutoMaskResolver.requireRenderable178(disabled)
        AutoMaskResolver.requireRenderable178(snapshot.copy(automaticMasks = emptyList()))
    }

    @Test fun resolvedOrIntentionallySkippedIsLocalToThisAttempt() {
        val resolved = AutoMaskResolver.resolved178(snapshot, PhotoLocal(masks = listOf(sky)))
        assertTrue(resolved.automaticMasks.isEmpty())
        assertEquals(sky, resolved.photoLocal.masks.single())
        AutoMaskResolver.requireRenderable178(resolved)
        val skipped = AutoMaskResolver.resolved178(snapshot, PhotoLocal())
        AutoMaskResolver.requireRenderable178(skipped)
        assertTrue(skipped.automaticMasks.isEmpty())
        assertTrue(skipped.photoLocal.neutral)
        assertEquals(AutoMaskCommand.from(sky), snapshot.automaticMasks.single())
        assertTrue(snapshot.photoLocal.neutral)
    }

    @Test fun savedSelectionsNeedDataOnlyWhenActive() {
        for (kind in listOf(LocalMaskKind.SUBJECT, LocalMaskKind.BACKGROUND, LocalMaskKind.SKY,
            LocalMaskKind.PERSON, LocalMaskKind.OBJECT)) {
            fun local(m: LocalMask) = FinishRecipe(photoLocal = PhotoLocal(masks = listOf(m)))
            val good = sky.copy(kind = kind)
            val missing = good.copy(raster = null)
            AutoMaskResolver.requireRenderable178(local(good))
            assertThrows(IllegalArgumentException::class.java) { AutoMaskResolver.requireRenderable178(local(missing)) }
            AutoMaskResolver.requireRenderable178(local(missing.copy(opacity = 0f)))
            AutoMaskResolver.requireRenderable178(local(missing.copy(exposure = 0f)))
            AutoMaskResolver.requireRenderable178(local(missing.copy(enabled = false)))
        }
        AutoMaskResolver.requireRenderable178(FinishRecipe(photoLocal = PhotoLocal(
            masks = listOf(LocalMask(LocalMaskKind.RADIAL, exposure = .6f)))))
    }
}
