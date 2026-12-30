package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Rect
import android.util.Log
import com.nikonlink.app.camera.gallery.PhotoOrientation
import java.io.InputStream

internal object RenderMemory {
    fun remainingHeap() = Runtime.getRuntime().let { it.maxMemory() - it.totalMemory() + it.freeMemory() }
    private const val PAD = 32L shl 20
    fun legacy(width: Int, height: Int) = width.toLong() * height * 16 + PAD
    fun raw(width: Int, height: Int, recipe: FinishRecipe): Long =
        if (plain(recipe) && recipe.color.source == ColorSource.NONE) strip(width,height) else legacy(width,height)
    fun rows(width: Int) = (1048576 / width).coerceIn(1, 256)
    fun plain(recipe: FinishRecipe) = recipe.layout == LayoutLayer() && recipe.marks == MarksLayer() && recipe.photoCrop.isIdentity && recipe.photoLocal.neutral
    fun strip(width: Int, height: Int) = width.toLong() * height * 4 + rows(width) * width.toLong() * 12 + PAD
    fun needsStrips(width: Int, height: Int, recipe: FinishRecipe, heap: Long) =
        recipe.export.sizeMode == SizeMode.SOURCE && maxOf(width,height) in 2561..8256 &&
            plain(recipe) && legacy(width,height) > heap && strip(width,height) <= heap
}

/** Region decoding with one destination bitmap; orientation is applied per band in final coords. */
internal object JpegStrips {
    @Suppress("DEPRECATION")
    fun render(open: () -> InputStream, recipe: FinishRecipe, orientation: Int, checkpoint: () -> Unit): Bitmap? {
        if (!RenderMemory.plain(recipe) || recipe.export.sizeMode != SizeMode.SOURCE) return null
        // Sniff JPEG, not a filename inference (for SAF sources whose display names may differ).
        if (open().use { it.read() != 255 || it.read() != 216 || it.read() != 255 }) return null
        return open().use { stream ->
            val dec = BitmapRegionDecoder.newInstance(stream, false) ?: return null
            try {
                val w = dec.width; val h = dec.height; val heap = RenderMemory.remainingHeap()
                if (w <= 0 || h <= 0 || !RenderMemory.needsStrips(w,h,recipe,heap)) return null
                val turned = orientation in 5..8
                val out = Bitmap.createBitmap(if (turned) h else w, if (turned) w else h, Bitmap.Config.ARGB_8888)
                    .apply { setHasAlpha(false) }
                try {
                    val canvas = Canvas(out)
                    val band = RenderMemory.rows(w)
                    val opts = BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                        inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
                    }
                    for (top in 0 until h step band) {
                        checkpoint()
                        val bottom = minOf(top+band,h)
                        val raw = requireNotNull(dec.decodeRegion(Rect(0,top,w,bottom),opts)) { "JPEG 分带解码失败" }
                        var colored = raw
                        var oriented = raw
                        try {
                            colored = ColorPipeline.base(raw,recipe.color)
                            oriented = PhotoOrientation.apply(colored,orientation)
                            val left = if (!turned) 0 else if (orientation == 6 || orientation == 7) h-bottom else top
                            val y = if (turned) 0 else if (orientation == 3 || orientation == 4) h-bottom else top
                            canvas.drawBitmap(oriented,left.toFloat(),y.toFloat(),null)
                        } finally {
                            if (oriented !== colored && oriented !== raw) oriented.recycle()
                            if (colored !== raw) colored.recycle()
                            raw.recycle()
                        }
                    }
                    Log.i("NLinkRenderBudget","jpeg-strips dims=" + w + "x" + h + " orientation=" + orientation +
                        " available=" + heap + " projected=" + RenderMemory.strip(w,h) +
                        " priorProjected=" + RenderMemory.legacy(w,h) + " bandRows=" + band +
                        " heapMax=" + Runtime.getRuntime().maxMemory())
                    SpatialDevelop.finishing(ColorPipeline.complete(out,recipe.color,true),recipe.color.finishing,
                        recipe.photoCrop,true)
                } catch (e: Throwable) {
                    out.recycle()
                    throw e
                }
            } finally { dec.recycle() }
        }
    }
}