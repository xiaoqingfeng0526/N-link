package com.nikonlink.app.camera.gallery.studio.finish

/** Coordinates of cached full upright rows, all in source space, never final crop space. */
internal object ExactJpegRows11 {
    fun needed(top:Int,bottom:Int,h:Int,rows:Int):IntProgression {
        require(rows in 8..128 && top in 0 until h && bottom in (top+1)..h)
        return ((top/rows)*rows until bottom step rows)
    }
}
