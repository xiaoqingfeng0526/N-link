package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe
import org.junit.Assert.*
import org.junit.Test

class ColorDetailReleaseP1Test {
    private val release = EditorPreviewRequest(FinishRecipe(), false, true, 71L, 9L)

    @Test fun draggingFallbackAndRetainedDraftNeverOpenDetail() {
        val drag = release.copy(dragging = true, epoch = 8)
        repeat(120) { tick ->
            val request = drag.copy(clock = tick.toLong())
            assertNull(request.settledColorOutput(exact = true, fast = true, draft = false))
            assertNull(request.settledColorOutput(exact = true, fast = false, draft = false))
            assertFalse(request.canOpenColorDetail(request, draggingNow = false))
        }
        assertNull(release.settledColorOutput(true, true, false))
        assertNull(release.settledColorOutput(true, false, true))
        assertNull(release.settledColorOutput(false, false, false))
        assertFalse(release.canOpenColorDetail(null, false))
        assertFalse(release.canOpenColorDetail(drag, false))
    }

    @Test fun sameRecipeNeedsItsOwnSettledCpuResult() {
        val ready = release.settledColorOutput(true, false, false)
        assertTrue(release.canOpenColorDetail(ready, false))
        assertFalse(release.canOpenColorDetail(ready, true))
        assertFalse(release.copy(epoch = 10).canOpenColorDetail(ready, false))
        assertFalse(release.copy(clock = 72).canOpenColorDetail(ready, false))
        assertFalse(release.copy(fit = false).canOpenColorDetail(ready, false))
        assertFalse(release.copy(recipe = FinishRecipe(version = 2)).canOpenColorDetail(ready, false))
    }
}
