package com.nikonlink.app.ui.transfer

import com.nikonlink.app.ui.component.HistogramSampler
import com.nikonlink.app.ui.liveview.parameterLines
import org.junit.Assert.*
import org.junit.Test

class FieldControlsTest {
    @Test fun reversalRestoresBaselineOnBothSidesOfAnchor() {
        val before = mutableSetOf(2, 5, 90)
        val drag = AlbumDrag((1..8).toList(), before, 3)
        before.clear()
        assertEquals(setOf(2, 4, 5, 90), drag.move(3))
        assertEquals(setOf(2, 4, 5, 6, 7, 8, 90), drag.move(7))
        assertEquals(setOf(2, 4, 5, 90), drag.move(4))
        assertEquals(setOf(1, 2, 3, 4, 5, 90), drag.move(0))
        assertEquals(setOf(2, 4, 5, 90), drag.move(3))
        assertNull(drag.move(3))
        assertNull(drag.move(-1))
    }

    @Test fun dragToDeselectPreservesPreviouslyUnselectedTiles() {
        val drag = AlbumDrag(listOf(45, 21, 12, -3, -1), setOf(45, 12, -1), 2)
        assertEquals(setOf(45), drag.move(4))
        assertEquals(setOf(-1), drag.move(0))
        assertEquals(setOf(45, -1), drag.move(2))
    }

    @Test fun edgeScrollUsesDirectionAndClampsOvershoot() {
        assertEquals(-1f, AlbumDrag.edgeSpeed(-100f, 600f, 60f), .0001f)
        assertEquals(-.5f, AlbumDrag.edgeSpeed(30f, 600f, 60f), .0001f)
        assertEquals(0f, AlbumDrag.edgeSpeed(300f, 600f, 60f), .0001f)
        assertEquals(.5f, AlbumDrag.edgeSpeed(570f, 600f, 60f), .0001f)
        assertEquals(1f, AlbumDrag.edgeSpeed(640f, 600f, 60f), .0001f)
    }

    @Test fun rgbBinsIgnoreScratchTailAndShareTheirScale() {
        val bins = HistogramSampler.rgb(intArrayOf(0xff0000, 0x00ff00, 0x0000ff), 2)
        assertEquals(192, bins.size)
        assertEquals(.5f, bins[63], 0f)
        assertEquals(.5f, bins[127], 0f)
        assertEquals(1f, bins[128], 0f)
        assertEquals(0f, bins[191], 0f)
        assertTrue(HistogramSampler.rgb(intArrayOf(), 0).all { it == 0f })
        assertTrue(HistogramSampler.INTERVAL_MS >= 250)
    }

    @Test fun longPressChangesTheSingleVisibleHistogramNotItsToggle() {
        val rgb = com.nikonlink.app.ui.liveview.LiveViewUiState(histogramVisible = true)
        assertTrue(rgb.showHistogram)
        assertEquals("RGB 直方图", rgb.histogramLabel)
        val y = rgb.copy(histogramRgb = false)
        assertTrue(y.showHistogram)
        assertEquals("亮度直方图", y.histogramLabel)
        assertFalse(y.copy(controlsVisible = false).showHistogram)
        assertFalse(y.copy(appOsd = false).showHistogram)
        assertFalse(y.copy(histogramVisible = false).showHistogram)
    }

    @Test fun brightnessUsesSharedRec601AndSkipsUnusedBufferTail() {
        val px = intArrayOf(0xff0000, 0xff0000, 0xffffff, 0x000000)
        val y = HistogramSampler.sample(px, 3, rgb = false)
        assertEquals(64, y.size)
        assertEquals(1f, y[19], 0f)
        assertEquals(.5f, y[63], 0f)
        assertEquals(0f, y[0], 0f)
        assertArrayEquals(HistogramSampler.rgb(px, 3), HistogramSampler.sample(px, 3, true), 0f)
        assertTrue(HistogramSampler.sample(px, 0, false).all { it == 0f })
    }

    @Test fun isoUsesTwoAlignedLabelsAndNeverSubstitutesTheFloor() {
        assertEquals("ISO" to "400", parameterLines("ISO", "ISO 400", true))
        assertEquals("ISO AUTO" to "3200", parameterLines("ISO", "ISO 3200 AUTO", true))
        assertEquals("ISO AUTO" to "实值未读", parameterLines("ISO", "AUTO｜实值不可读", true))
        assertEquals("快门 · 锁" to "1/100", parameterLines("快门", "1/100", false))
    }
}
