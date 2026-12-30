package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe
import com.nikonlink.app.camera.gallery.studio.finish.HdrEditor

/** Validate in composition. An invalid frame must already be absent before async cancellation. */
internal class HdrPreview59(
    available: Boolean,
    requested: Boolean,
    decoded: Boolean,
    current: FinishRecipe,
    displayed: FinishRecipe,
) {
    // Local mode can temporarily clear reshape in its view recipe. Keep the original restriction.
    val reason: String? = if (!available) null else HdrEditor.reason(current)
        ?: if (current === displayed) null else HdrEditor.reason(displayed)
    val active = available && requested && decoded && reason == null
    fun visible(originalDetail: Boolean, comparing: Boolean) = active && !originalDetail && !comparing
}
