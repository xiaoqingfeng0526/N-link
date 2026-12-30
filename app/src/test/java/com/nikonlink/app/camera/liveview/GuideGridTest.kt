package com.nikonlink.app.camera.liveview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GuideGridTest {
    @Test fun lineCountsAndPixelCenters() {
        val expected = mapOf(
            GuideGrid.THIRDS to (2 to 2), GuideGrid.QUARTERS to (3 to 3),
            GuideGrid.DENSE to (5 to 3), GuideGrid.GOLDEN to (2 to 2), GuideGrid.CROSS to (1 to 1),
        )
        for ((style, counts) in expected) {
            val grid = requireNotNull(GridGeometry.fit(1080, 2219, 960, 640, style))
            assertEquals(749, grid.top)
            assertEquals(720, grid.height)
            assertEquals(counts, grid.vertical.size to grid.horizontal.size)
            for (position in grid.vertical + grid.horizontal) assertEquals(0.5f, position % 1f, 0f)
        }
    }

    @Test fun goldenAndCrossRespectPillarbox() {
        val grid = requireNotNull(GridGeometry.fit(2400, 1080, 960, 640, GuideGrid.GOLDEN))
        assertEquals(390, grid.left)
        assertEquals(listOf(1008.5f, 1391.5f), grid.vertical)
        assertEquals(listOf(412.5f, 667.5f), grid.horizontal)
        val cross = requireNotNull(GridGeometry.fit(2400, 1080, 960, 640, GuideGrid.CROSS))
        assertEquals(listOf(1200.5f), cross.vertical)
        assertEquals(listOf(540.5f), cross.horizontal)
    }

    @Test fun hiddenOrMissingFrameHasNoGrid() {
        assertNull(GridGeometry.fit(100, 100, 10, 10, GuideGrid.OFF))
        assertNull(GridGeometry.fit(100, 100, 0, 0, GuideGrid.THIRDS))
    }
}
