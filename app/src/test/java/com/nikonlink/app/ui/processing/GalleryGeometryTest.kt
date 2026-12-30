package com.nikonlink.app.ui.processing

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class GalleryGeometryTest {
    @Test fun fourWindowShapesFollowOrientationNotTabletWidth() {
        val wideTablet = galleryGeometry(1141.dp, 713.dp, GalleryPage.LIGHT)
        val tallTablet = galleryGeometry(713.dp, 1141.dp, GalleryPage.LIGHT)
        val widePhone = galleryGeometry(864.dp, 390.dp, GalleryPage.COLOR)
        val tallPhone = galleryGeometry(390.dp, 864.dp, GalleryPage.COLOR)
        assertTrue(wideTablet.side)
        assertFalse(tallTablet.side)
        assertTrue(widePhone.side)
        assertFalse(tallPhone.side)
        assertEquals(318.dp, wideTablet.detail)
        assertEquals(225.dp, widePhone.detail)
        assertEquals(184.dp, tallPhone.detail)
    }

    @Test fun fitAndDetailStayDistinctInNarrowAndShortWindows() {
        val split = galleryGeometry(401.dp, 312.dp, GalleryPage.LIGHT)
        assertFalse(split.side)
        assertTrue(split.detail + split.main + split.groups < 312.dp)
        assertEquals(0.dp, galleryGeometry(1141.dp, 713.dp, GalleryPage.MAIN).detail)
        assertEquals(0.dp, galleryGeometry(390.dp, 864.dp, GalleryPage.GROUPS).detail)
    }

    @Test fun sameZoomLocationRescalesWithoutReinvertingCenterOnRotation() {
        val zoom = GalleryZoom()
        zoom.doubleTap(Offset(125f, 75f), 500f, 300f)
        assertEquals(2.5f, zoom.scale, 0f)
        assertEquals(187.5f, zoom.translation(500f, 300f).x, .001f)
        assertEquals(112.5f, zoom.translation(500f, 300f).y, .001f)
        assertEquals(112.5f, zoom.translation(300f, 500f).x, .001f)
        assertEquals(187.5f, zoom.translation(300f, 500f).y, .001f)
        zoom.doubleTap(Offset(125f, 75f), 300f, 500f)
        assertEquals(1f, zoom.scale, 0f)
        assertEquals(Offset.Zero, zoom.translation(300f, 500f))
    }
}

