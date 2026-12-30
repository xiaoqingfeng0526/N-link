package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class HdrPreview59Test {
    private val allowed = FinishRecipe(color = ColorLayer(
        adjust = Adjust(basic = BasicAdjust(exposure = .3f, highlights = -15f, shadows = 20f))
    ))
    private val denied = allowed.copy(color = allowed.color.copy(reshape = "R48;blocked"))
    private val badBasic = FinishRecipe(color = ColorLayer(adjust = Adjust(basic = BasicAdjust(whites = 10f))))

    @Test fun sourceStateAndModeChangesHideAReadyBitmapImmediately() {
        for (cap in listOf(false, true)) for (ready in listOf(false, true))
            for (requested in listOf(false, true)) {
                val gate = HdrPreview59(cap, requested, ready, allowed, allowed)
                assertEquals(cap && ready && requested, gate.active)
                for (original in listOf(false, true)) for (compare in listOf(false, true)) {
                    assertEquals(cap && ready && requested && !original && !compare, gate.visible(original, compare))
                }
            }
    }

    @Test fun neitherAnUnsupportedPreviewNorHiddenShapeCanUseAPreviousFrame() {
        for (problem in listOf(denied, badBasic)) {
            for ((current, displayed) in listOf(allowed to problem, problem to allowed, problem to problem)) {
                val gate = HdrPreview59(true, true, true, current, displayed)
                assertEquals(requireNotNull(HdrEditor.reason(problem)), gate.reason)
                assertFalse(gate.active)
                assertFalse(gate.visible(false, false))
            }
        }
    }

    @Test fun comparisonAndOriginalDetailOnlySuspendPresentation() {
        val gate = HdrPreview59(true, true, true, allowed, allowed)
        assertNull(gate.reason)
        assertTrue(gate.active)
        assertFalse(gate.visible(false, true))
        assertFalse(gate.visible(true, false))
        assertTrue(gate.visible(false, false))
    }
}
