package com.nikonlink.app.camera.gallery.studio.finish

/** Cap scratch pixels per dispatch. 1.5M is the hard GLES limit, not a target. */
internal object ExportBandPlan {
    fun rows(width:Int):Int {
        require(width in 1..1_500_000)
        return (393_216 / width).coerceIn(1,128)
    }
}
