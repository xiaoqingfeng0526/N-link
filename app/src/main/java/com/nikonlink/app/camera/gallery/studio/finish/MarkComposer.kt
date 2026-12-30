package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.*
import com.nikonlink.app.camera.gallery.export.ExportFrame.ExifSummary
import com.nikonlink.app.camera.gallery.studio.PhotoText
import java.io.File
import kotlin.math.roundToInt

data class FinishPhoto(val exif: ExifSummary, val date: String, val filename: String, val time: String = "") {
    fun text(level: InfoLevel) = PhotoText(
        listOf(exif.camera?.replace(Regex("(?i)^nikon\\s+"), "Nikon ")?.replace('_', ' ') ?: "N-Link", date, time).filter(String::isNotBlank).joinToString("  "),
        exif.specLine, date, filename,
        lens = if (level == InfoLevel.WITH_LENS) exif.lens.orEmpty() else "",
    )

    fun expand(template: String) = Regex("""\{([a-z]+)\}""").replace(template) {
        when (it.groupValues[1]) {
            "date" -> date
            "year" -> date.take(4)
            "camera" -> exif.camera
            "lens" -> exif.lens
            "focal" -> exif.focal
            "aperture" -> exif.aperture
            "shutter" -> exif.shutter
            "iso" -> exif.iso
            else -> it.value
        }.orEmpty()
    }
}

fun ColorLayer.notice() = listOfNotNull(
    when (source) {
        ColorSource.NP3 -> if (np3?.hasCurve == true) "配方效果（仅应用曲线）" else null
        ColorSource.CUBE -> "模拟效果"
        else -> null
    },
    if (crossModel) "已按你的相机调整，约保留九成风格" else null,
).joinToString(" · ")

internal fun File.asset(id: String): File {
    require(id.matches(Regex("[0-9a-f]{64}\\.(font|stamp|np3|cube)"))) { "素材编号无效" }
    return File(this, id)
}

internal class MarkComposer(bitmap: Bitmap, private val assets: File,
                            private val photoRect: com.nikonlink.app.camera.gallery.studio.RectI? = null) {
    private val canvas = Canvas(bitmap)
    private val width = bitmap.width.toFloat()
    private val height = bitmap.height.toFloat()
    private val unit = minOf(width, height) / 100f

    companion object {
        fun position(edge: Float, size: Float, margin: Float, grid: Int, free: Float): Float {
            val room = (edge - size).coerceAtLeast(0f)
            val inset = margin.coerceIn(0f, room / 2)
            return if (grid < 0) (edge * free - size / 2).coerceIn(inset, room - inset)
                else inset + (room - inset * 2) * grid / 2
        }
    }

    private fun bounds(w: Float, h: Float, anchor: Anchor, inset: Float, x: Float, y: Float): RectF {
        val free = anchor == Anchor.FREE
        val left = position(width, w, inset * unit, if (free) -1 else anchor.ordinal % 3, x)
        val top = position(height, h, inset * unit, if (free) -1 else anchor.ordinal / 3, y)
        return RectF(left, top, left + w, top + h)
    }

    private fun font(id: String): Typeface = when (id) {
        "default" -> Typeface.DEFAULT
        "cursive", "serif", "monospace" -> Typeface.create(id, Typeface.NORMAL)
        else -> StudioFonts.resolve(id, assets) ?: Typeface.DEFAULT
    }

    private fun label(
        value: String, font: String, size: Float, opacity: Float, anchor: Anchor, inset: Float,
        shadow: Boolean, x: Float = .5f, y: Float = .5f, insidePhoto: Boolean = false,
    ) {
        if (value.isBlank() || opacity <= 0f) return
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = font(font)
            color = Color.WHITE
            alpha = (opacity * 255).roundToInt().coerceIn(0, 255)
            textSize = size * unit
        }
        val region = photoRect?.takeIf { insidePhoto && anchor != Anchor.FREE }
        val available = ((region?.width?.toFloat() ?: width) - 2 * inset * unit).coerceAtLeast(1f)
        paint.textSize *= minOf(1f, available / paint.measureText(value).coerceAtLeast(1f))
        if (shadow) paint.setShadowLayer(paint.textSize * .14f, 0f, paint.textSize * .04f, Color.BLACK)
        val w = paint.measureText(value)
        val h = paint.descent() - paint.ascent()
        if (region != null) {
            val left = region.left + position(region.width.toFloat(), w, inset * unit, anchor.ordinal % 3, x)
            val top = region.top + position(region.height.toFloat(), h, inset * unit, anchor.ordinal / 3, y)
            canvas.drawText(value, left, top - paint.ascent(), paint)
        } else {
            val rect = bounds(w, h, anchor, inset, x, y)
            canvas.drawText(value, rect.left, rect.top - paint.ascent(), paint)
        }
    }

    fun draw(recipe: FinishRecipe, photo: FinishPhoto, previewNotice: Boolean) {
        val marks = recipe.marks
        marks.signature?.run { label(text, fontId, sizePercent, opacity, anchor, insetPercent, true) }
        marks.watermark?.run {
            label(photo.expand(text), fontId, sizePercent, opacity, anchor, insetPercent, shadow, freeX, freeY, true)
        }
        marks.stamp?.run {
            val path = assets.asset(imageUri).path
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, opts)
            val longest = maxOf(opts.outWidth, opts.outHeight)
            val side = (sizePercent * unit).coerceAtLeast(1f)
            while (longest / opts.inSampleSize.coerceAtLeast(1) > side * 2) {
                opts.inSampleSize = opts.inSampleSize.coerceAtLeast(1) * 2
            }
            opts.inJustDecodeBounds = false
            val image = requireNotNull(BitmapFactory.decodeFile(path, opts)) { "请重新导入印章图片" }
            try {
                val factor = side / maxOf(image.width, image.height)
                val rect = bounds(image.width * factor, image.height * factor, anchor, insetPercent, freeX, freeY)
                canvas.drawBitmap(image, null, rect, Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (opacity * 255).roundToInt().coerceIn(0, 255)
                })
            } finally { image.recycle() }
        }
        // User marks above belong to the photo. Simulation guidance belongs only to the preview.
        if (previewNotice) label(recipe.color.notice(), "default", 1.7f, .9f, Anchor.TOP_CENTER, 1f, true)
    }
}
