package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.*
import com.nikonlink.app.camera.gallery.studio.FramePresets
import com.nikonlink.app.camera.gallery.studio.FramePalette
import com.nikonlink.app.camera.gallery.studio.RectI
import kotlin.math.roundToInt

internal val LayoutLayer.isSignaturePlate get() = formatId == "NIKON_ULTRA" || formatId == "NIKON_STRIP"

internal fun exposureLabel(value: String): String {
    val v = value.trim().removeSuffix("s").trim()
    val seconds = v.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 }
        ?: return if (v.matches(Regex("""\d+/\d+"""))) v + "s" else value
    if (seconds < .5 && seconds >= .00001) return "1/" + (1.0 / seconds).roundToInt() + "s"
    return seconds.toString().removeSuffix(".0") + "s"
}

internal fun LayoutLayer.drawSignaturePlate(canvas: Canvas, band: RectI, photo: FinishPhoto,
                                            face: Typeface, palette: FramePalette) {
    if (band.isEmpty) return
    val w = band.width.toFloat()
    val cy = (band.top + band.bottom) / 2f
    val compact = formatId == "NIKON_STRIP"
    val unit = minOf(w, band.height / if (compact) .087f else FramePresets.NIKON_ULTRA_BAND)
    val pad = .044f * w
    val dark = tone == CanvasTone.DARK
    val main = if (dark) palette.title else 0xff131416.toInt()
    val sub = if (dark) 0xffbcbec1.toInt() else 0xff717478.toInt()
    val scale = number("textSize", 1.2f, .8f, 1.8f) / 1.2f
    val bold = option("bold") == "true"
    val mi = (option("font") ?: "misans") == "misans"
    val title = (if (mi) StudioFonts.miSans(if (bold) 630 else 520) else null)
        ?: Typeface.create(face, if (bold) 850 else 650, false)
    val detail = (if (mi) StudioFonts.miSans(if (bold) 450 else 380) else null)
        ?: if (bold) Typeface.create(face, 580, false) else face
    val selected = fields
    fun value(field: PlateField) = if (field in selected) field.format(photo) else ""
    fun join(vararg values: String) = values.filter { it.isNotBlank() }.joinToString("  ")
    val body = value(PlateField.BODY)
        .replace(Regex("""(?i)^nikon\s+"""), "Nikon ")
        .replace(Regex("""(?i)\bZ\s*(\d+)\s+([23])$""")) {
            "Z " + it.groupValues[1] + if (it.groupValues[2] == "2") "II" else "III"
        }
    val date = join(value(PlateField.DATE).replace('-', '.'), value(PlateField.TIME).take(5))
    val lens = value(PlateField.LENS)
    val file = value(PlateField.FILE)
    val specs = join(value(PlateField.FOCAL).replace(" ", ""), value(PlateField.APERTURE),
        exposureLabel(value(PlateField.SHUTTER)), value(PlateField.ISO).replace(" ", ""))
    val brand = option("badge") != "off" &&
        (photo.exif.camera.isNullOrBlank() || photo.exif.camera.contains("nikon", true))
    val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    fun line(text: String, left: Float, center: Float, space: Float, size: Float,
             primary: Boolean, right: Boolean = false) {
        if (text.isBlank() || space <= 0) return
        ink.typeface = if (primary) title else detail
        ink.color = if (primary) main else sub
        ink.textSize = size * scale
        ink.textAlign = if (right) Paint.Align.RIGHT else Paint.Align.LEFT
        ink.textSize *= minOf(1f, space / ink.measureText(text).coerceAtLeast(1f))
        val bounds = Rect()
        ink.getTextBounds(text, 0, text.length, bounds)
        if (!compact && bounds.height() > 0) {
            // Leave a clear gutter between the two lines, even at maximum weight/size.
            val span = minOf(kotlin.math.abs(center - cy).takeIf { it > 0f } ?: Float.MAX_VALUE,
                center - band.top, band.bottom - center).coerceAtLeast(1f)
            ink.textSize *= minOf(1f, (2f * span - 1f) / bounds.height())
            ink.getTextBounds(text, 0, text.length, bounds)
        }
        // Advance widths exclude glyph overhang. Fit the actual ink, including antialiasing.
        val room = (space - 2f).coerceAtLeast(1f)
        if (bounds.width() > room || ink.measureText(text) > room) {
            ink.textSize *= room / maxOf(bounds.width().toFloat(), ink.measureText(text))
            ink.getTextBounds(text, 0, text.length, bounds)
        }
        val origin = if (right) left + space - 1f else left + 1f
        val saved = canvas.save()
        canvas.clipRect(left, band.top.toFloat(), left + space, band.bottom.toFloat())
        canvas.drawText(text, origin, center - bounds.exactCenterY(), ink)
        canvas.restoreToCount(saved)
    }
    val edge = unit * if (compact) .049f else .063f
    if (compact) {
        if (brand) drawNikonBadge(canvas, pad, cy, edge)
        val start = pad + if (brand) edge + .018f * unit else 0f
        val name = join(body, lens, file)
        val data = join(specs, date)
        val mid = if (lens.isEmpty()) w * .45f else w * .56f
        line(name, start, cy, (if (data.isBlank()) w - pad else mid - pad * .4f) - start, unit * .028f, true)
        val x = if (name.isBlank()) start else mid
        line(data, x, cy, w - pad - x, unit * .025f, false, right = true)
        return
    }
    fun column(top: String, bottom: String, left: Float, room: Float) {
        val split = top.isNotBlank() && bottom.isNotBlank()
        val shift = if (split) .020f * unit * minOf(scale, 1.28f) else 0f
        line(top.ifBlank { bottom }, left, cy - shift, room, unit * if (split) .031f else .034f, true)
        if (split) line(bottom, left, cy + shift, room, unit * .0215f, false)
    }
    val leftInfo = join(date, file)
    val hasLeft = body.isNotBlank() || leftInfo.isNotBlank()
    val hasRight = lens.isNotBlank() || specs.isNotBlank()
    val split = w * .518f
    val gap = w * .022f
    val badgeX = if (hasLeft && hasRight) split - gap - edge else pad
    if (brand) drawNikonBadge(canvas, badgeX, cy, edge)
    if (!hasLeft || !hasRight) {
        val start = pad + if (brand) edge + gap else 0f
        column(join(body, specs), join(leftInfo, lens), start, w - pad - start)
    } else {
        ink.color = if (dark) 0xff48494b.toInt() else 0xffcacaca.toInt()
        ink.strokeWidth = (unit * .0016f).coerceAtLeast(1f)
        canvas.drawLine(split, cy - edge / 2, split, cy + edge / 2, ink)
        column(body, leftInfo, pad, (if (brand) badgeX else split) - gap - pad)
        column(specs, lens, split + gap, w - pad - split - gap)
    }
}

private fun drawNikonBadge(canvas: Canvas, x: Float, y: Float, size: Float) {
    val mark = Paint(Paint.ANTI_ALIAS_FLAG)
    val saved = canvas.save()
    canvas.translate(x, y - size / 2)
    canvas.scale(size / 100, size / 100)
    canvas.clipRect(0f, 0f, 100f, 100f)
    mark.color = 0xffffdf00.toInt()
    canvas.drawRect(0f, 0f, 100f, 100f, mark)
    mark.color = 0xffFFFBE2.toInt()
    repeat(7) { i ->
        val base = 53f + i * 5.7f
        val path = Path().apply {
            moveTo(-10f, base)
            quadTo(48f, base - 39f + i * 2, 113f, base - 80f + i * 6)
            quadTo(48f, base - 27f + i * 2, -10f, base)
        }
        canvas.drawPath(path, mark)
    }
    mark.color = Color.BLACK
    mark.typeface = Typeface.create("sans-serif-black", Typeface.ITALIC)
    mark.isFakeBoldText = true
    mark.textSize = 36f
    mark.letterSpacing = -.045f
    mark.textScaleX = 91f / mark.measureText("Nikon")
    canvas.drawText("Nikon", 3f, 94f, mark)
    canvas.restoreToCount(saved)
}
