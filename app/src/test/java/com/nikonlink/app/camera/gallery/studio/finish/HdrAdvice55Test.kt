package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34], application = android.app.Application::class)
class HdrAdvice55Test {
    private fun problem(a: BasicAdjust) = HdrEditor.reason(
        FinishRecipe(color = ColorLayer(adjust = Adjust(basic = a)))
    )
    private val base = BasicAdjust(exposure = .3f, highlights = -17f, shadows = 20f)

    @Test fun highlightsAndShadowsRemainSupported() {
        assertNull(problem(base))
    }

    @Test fun onlyNamesUnsupportedAdjustments() {
        val message = requireNotNull(problem(base.copy(whites = -13f, contrast = 20f, vibrance = 25f)))
        assertTrue(message.contains("对比度、白色色阶、自然饱和度"))
        assertFalse(message.contains("黑色色阶"))
        assertFalse(message.contains("高光"))
        assertFalse(message.contains("阴影"))
        assertTrue(message.contains("SDR"))
    }

    @Test fun distinguishesSaturationFromVibrance() {
        val message = requireNotNull(problem(base.copy(blacks = 10f, saturation = 1f)))
        assertTrue(message.contains("黑色色阶、饱和度"))
        assertFalse(message.contains("自然饱和度"))
    }
}
