package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class ColorPipelineTest {
    @Test fun intensityAndAlpha() {
        val input = 0x7fbe4821
        for (filter in BuiltinFilter.entries) {
            assertEquals(input, ColorPipeline.filterPixel(input, filter, 0f))
            val full = ColorPipeline.filterPixel(input, filter, 1f)
            assertEquals(127, full ushr 24)
            if (filter != BuiltinFilter.NONE) assertNotEquals(input, full)
        }
    }

    @Test fun orderedAdjustmentsAndCurveEndpoints() {
        assertEquals(0x7f123456, ColorPipeline.adjustPixel(0x7f123456, Adjust()))
        assertEquals(0x7f808080, ColorPipeline.adjustPixel(0x7f123456, Adjust(1f, -1f, 1f)))
        assertEquals(Triple(76, 76, 76), ColorPipeline.saturation(255, 0, 0, -1f))
        val curve = Np3Curve.Curve(FloatArray(257) { it / 256f })
        assertEquals(0.123f, curve.at(0.123f), 0.000001f)
        assertEquals(1f, curve.at(1f), 0f)
    }
}
