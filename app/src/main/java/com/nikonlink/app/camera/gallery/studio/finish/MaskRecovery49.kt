package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap

/** Only for the diagnostic post-spool CPU suffix. A plain linear mask's alpha is geometric.
 * Never reuse rendered RGB as source for luminance, optical or unverified mask families.
 */
internal fun geometricReference49(
    masks: List<LocalMask>, rendered: Bitmap, original: () -> Bitmap
): Bitmap {
    if (masks.isEmpty() || masks.any { it.kind != LocalMaskKind.LINEAR || it.spatial ||
            it.strokes.isNotEmpty() || it.raster != null }) return original()
    return rendered
}
