package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.*

/** Coordinates in the uncropped, EXIF-upright source. Not transferred to other photos. */
data class PhotoCrop(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f,
                     val turns: Int = 0, val straighten: Float = 0f,
                     val flipX: Boolean = false, val flipY: Boolean = false,
                     val perspective: PhotoPerspective = PhotoPerspective()) {
    init {
        require(listOf(left, top, right, bottom).all { it.isFinite() && it in 0f..1f })
        require(right - left >= .000999f && bottom - top >= .000999f)
        require(turns in 0..3 && straighten.isFinite() && straighten in -45f..45f)
    }
    val isIdentity get() = this == PhotoCrop()

    data class Bounds(val x: Int, val y: Int, val width: Int, val height: Int)
    /** Lumen engine.crop_bounds: lower corner truncates, far corner rounds to nearest-even. */
    fun bounds(width: Int, height: Int): Bounds {
        require(width > 0 && height > 0)
        val x = (left * width).toInt().coerceAtMost(width - 1)
        val y = (top * height).toInt().coerceAtMost(height - 1)
        val right = round(right * width).toInt().coerceIn(x + 1, width)
        val bottom = round(bottom * height).toInt().coerceIn(y + 1, height)
        return Bounds(x, y, right - x, bottom - y)
    }

    fun size(width: Int, height: Int): Pair<Int, Int> {
        val b = bounds(width, height)
        return if (turns % 2 == 0) b.width to b.height else b.height to b.width
    }

    internal fun cover(width: Int, height: Int): Float {
        val theta = abs(straighten.toDouble()) * PI / 180
        return (cos(theta) + max(width.toDouble() / height, height.toDouble() / width) * sin(theta)).toFloat()
    }

    /** Pure reference coordinate used to assert the rotation/flip order. */
    internal fun sourcePixel(outX: Int, outY: Int, w: Int, h: Int): Pair<Int, Int> {
        val outputWidth = if (turns % 2 == 0) w else h
        val outputHeight = if (turns % 2 == 0) h else w
        val x = if (flipX) outputWidth - 1 - outX else outX
        val y = if (flipY) outputHeight - 1 - outY else outY
        return when (turns) {
            1 -> y to h - 1 - x
            2 -> w - 1 - x to h - 1 - y
            3 -> w - 1 - y to x
            else -> x to y
        }
    }
}

/**
 * Geometry/order port of Lumen engine._straighten_matrix/crop_rotate (MIT, ebe7a8a).
 * Canvas uses platform bilinear for fractional angles, not OpenCV cubic. Quarter-turns/mirrors
 * are integer coordinate permutations. Source is borrowed, unchanged. Identity has no copy.
 */
internal fun PhotoCrop.render(source: Bitmap): Bitmap {
    if (isIdentity) return source
    val (w, h) = size(source.width, source.height)
    val warp=perspective.warp(source.width,source.height)
    val map=matrix(source.width,source.height)
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { out ->
        try {
            val canvas=Canvas(out)
            if(warp!=null&&!perspective.constrain) canvas.drawColor(android.graphics.Color.BLACK)
            canvas.drawBitmap(source, map, Paint(if (warp!=null || abs(straighten) > .001f) Paint.FILTER_BITMAP_FLAG else 0))
        } catch (error: Throwable) {
            out.recycle()
            throw error
        }
    }
}

/** Maps optical-rectified pixel edge coordinates to the output crop. Shared by both HDR layers. */
internal fun PhotoCrop.matrix(sourceWidth:Int,sourceHeight:Int):Matrix {
    val b=bounds(sourceWidth,sourceHeight)
    val (w,h)=size(sourceWidth,sourceHeight)
    val warp=perspective.warp(sourceWidth,sourceHeight)
    return Matrix().apply {
        if(warp!=null) set(warp.pixels(sourceWidth,sourceHeight))
        postTranslate(-b.x.toFloat(), -b.y.toFloat())
        if (abs(straighten) > .001f) {
            val scale = cover(b.width, b.height)
            postScale(scale, scale, b.width * .5f, b.height * .5f)
            postRotate(-straighten, b.width * .5f, b.height * .5f)
        }
        if (turns != 0) {
            postRotate(90f * turns)
            when (turns) {
                1 -> postTranslate(b.height.toFloat(), 0f)
                2 -> postTranslate(b.width.toFloat(), b.height.toFloat())
                3 -> postTranslate(0f, b.width.toFloat())
            }
        }
        postScale(if (flipX) -1f else 1f, if (flipY) -1f else 1f, w * .5f, h * .5f)
    }
}
