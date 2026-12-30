package com.nikonlink.app.camera.gallery

import org.junit.Assert.*
import org.junit.Test

class AlbumViewportTest {
    @Test fun cardsAreInterleavedAndDatesOverrideObjectOrder() {
        val pages = newestObjectPages(listOf(listOf(1, 3, 2), listOf(201, 204, 203, 204)), 4)
        assertEquals(listOf(3, 204, 2, 203), pages.first())
        assertEquals(listOf(1, 201), pages.last())
        val all = pages.flatten().map { id ->
            CameraFile(id, "DSC_" + id + ".JPG", 100, 0, 1, CameraFileFormat.JPEG,
                captureTimeMillis = when (id) { 1 -> 999L; 204 -> null; else -> id.toLong() })
        }
        assertEquals(listOf(1, 203, 201, 3, 2, 204), sortCameraFiles(all, AlbumSort.DEFAULT).map { it.handle })
    }

    @Test fun placeholdersShrinkAsPagesArriveAndDisappearAfterFiltering() {
        assertEquals(6000, remainingTiles(6000, 0, true))
        assertEquals(5982, remainingTiles(6000, 18, true))
        assertEquals(0, remainingTiles(6000, 5418, false))
        assertEquals(0, remainingTiles(400, 500, true))
    }

    @Test fun smallMovementsDoNotChangeDensity() {
        assertEquals(3, gridColumns(3, 1.08f))
        assertEquals(2, gridColumns(3, 1.17f))
        assertEquals(4, gridColumns(3, .83f))
        assertEquals(1, gridColumns(1, 2f))
        assertEquals(6, gridColumns(6, .4f))
    }
}
