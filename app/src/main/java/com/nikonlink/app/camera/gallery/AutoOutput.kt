package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe

/** Snapshot the output choice and recipe when the camera reports the new photo. */
data class AutoOutput(val jpeg: Boolean, val nef: Boolean, val recipe: FinishRecipe?, val manualCopy: Boolean = false) {
    enum class Mode(val label: String) { JPEG("仅 JPEG"), NEF("仅 NEF"), BOTH("JPEG + NEF") }

    companion object {
        fun mode(value: String) = Mode.entries.find { it.name == value } ?: Mode.JPEG

        fun plan(files: List<CameraFile>, mode: Mode, recipe: FinishRecipe?): Map<Int, AutoOutput> {
            val pairs = RawJpegPairing.plan(files)
            return buildMap {
                for (file in files) {
                    val raw = file.fileName.endsWith(".nef", ignoreCase = true)
                    val keepNef = raw && mode != Mode.JPEG
                    val keepJpeg = mode != Mode.NEF && (file.format == CameraFileFormat.JPEG ||
                        (raw && file.handle !in pairs.jpegOfRaw))
                    if (keepNef || keepJpeg) put(file.handle,
                        AutoOutput(keepJpeg, keepNef, recipe.takeIf { keepJpeg }))
                }
            }
        }
    }
}
