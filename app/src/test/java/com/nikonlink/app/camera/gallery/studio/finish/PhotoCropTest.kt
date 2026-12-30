package com.nikonlink.app.camera.gallery.studio.finish

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class PhotoCropTest {
    @Test fun boundsAndMirroringUseUprightSourceAndRotatedAxes() {
        val g = PhotoCrop(.12f, .25f, .83f, .8f, turns = 1, flipX = true)
        assertEquals(PhotoCrop.Bounds(12, 20, 71, 44), g.bounds(100, 80))
        assertEquals(44 to 71, g.size(100, 80))
        assertEquals(0 to 0, g.sourcePixel(0, 0, 71, 44))
        assertEquals(70 to 43, g.sourcePixel(43, 70, 71, 44))
        assertEquals(0 to 43, g.copy(flipX = false).sourcePixel(0, 0, 71, 44))
        assertEquals(70 to 0, g.copy(flipY = true).sourcePixel(0, 0, 71, 44))
        assertEquals(1.491588f, PhotoCrop(straighten = 20f).cover(71, 44), .0001f)
    }

    @Test fun sidecarVersionRoundTripsButIdentityOmitsFieldAndSyncPreservesTargetGeometry() {
        val old = FinishRecipe()
        val exported = FinishJson.toJson(old)
        assertFalse(exported.has("photoCrop"))
        val with = old.copy(photoCrop = PhotoCrop(.1f, .2f, .8f, .9f, 3, 5.5f, true, false))
        val persisted = FinishJson.toJson(with)
        assertEquals(1, persisted.getJSONObject("photoCrop").getInt("schema"))
        assertEquals(with, FinishJson.fromJson(JSONObject(persisted.toString())))
        assertNotEquals(FinishJson.fingerprint(old), FinishJson.fingerprint(with))
        val target = old.copy(photoCrop = PhotoCrop(turns = 2))
        assertEquals(target.photoCrop, with.applyTo(target, RecipeScope.ALL).photoCrop)
        assertEquals(target.photoCrop, with.applyTo(target, RecipeScope.LAYOUT_ONLY).photoCrop)
    }
}
