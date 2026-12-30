package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.assertEquals
import org.junit.Test

class LumenAutoToneTest {
    // Direct output of pinned lumen.tone.auto_tone, float32 RGB arrays with R=G=B.
    @Test fun independentNumpyToneVectors() {
        fun check(input: FloatArray, ev: Float, shadow: Float, high: Float) {
            val v = LumenAutoTone.estimate(input)
            assertEquals(LumenAutoTone.Values(ev, shadow, high, -5f, 0f, 5f), v)
        }
        assertEquals(LumenAutoTone.Values(), LumenAutoTone.estimate(FloatArray(6)))
        check(FloatArray(6) { .18f }, 0f, 0f, 0f)
        check(FloatArray(6) { .1f }, .85f, 0f, 0f)
        check(floatArrayOf(.01f, .01f, .04f, .12f, .8f, 1f), .71f, 19f, -65f)
        check(floatArrayOf(.1f,.15f,.2f,.3f,1.8f,2.4f), -.55f, 0f, -65f)
        check(floatArrayOf(-.01f,-.02f,.01f,.08f,.2f,.3f), 2f, 28f, -28f)
    }

    @Test fun replacesOnlyVisibleToneSlidersAndSupersededLegacyValues() {
        val original = Adjust(.17f, .5f, -.2f, BasicAdjust(temperature = 32f, tint = -15f,
            sample = BalanceSample(.9f, 1f, 1.1f), saturation = -9f, vibrance = 23f))
        val tone = LumenAutoTone.Values(.71f, 19f, -65f, -5f, 0f, 5f)
        val result = tone.applyTo(original)
        assertEquals(original.copy(brightness = 0f, contrast = 0f, basic = original.basic.copy(
            exposure = .71f, shadows = 19f, highlights = -65f, blacks = -5f, contrast = 5f)), result)
    }
}
