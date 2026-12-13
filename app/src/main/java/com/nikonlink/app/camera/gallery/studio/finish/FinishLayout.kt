package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.studio.CornerSpec
import com.nikonlink.app.camera.gallery.studio.FormatId
import com.nikonlink.app.camera.gallery.studio.FramePalette
import com.nikonlink.app.camera.gallery.studio.FramePresets
import com.nikonlink.app.camera.gallery.studio.FrameSpec
import com.nikonlink.app.camera.gallery.studio.FrameLayer
import com.nikonlink.app.camera.gallery.studio.FramePlan
import com.nikonlink.app.camera.gallery.studio.RectI
import com.nikonlink.app.camera.gallery.studio.InfoBarSpec
import com.nikonlink.app.camera.gallery.studio.InfoDensity
import com.nikonlink.app.camera.gallery.studio.InfoField
import com.nikonlink.app.camera.gallery.studio.OutputRatio as FrameRatio

fun LayoutLayer.frameSpec(exifPlate: Boolean): FrameSpec {
    val id = when (formatId) {
        "NONE" -> FormatId.CLEAN_CANVAS
        "WHITE_BORDER" -> FormatId.CLASSIC_PRINT
        else -> FormatId.valueOf(formatId)
    }
    val base = FramePresets.of(id)
    val requested = FrameRatio.valueOf(ratio.name)
    val info = base.info ?: if (exifPlate) InfoBarSpec() else null
    val size = number("textSize", 1.2f, .8f, 1.8f)
    val withLens = infoLevel == InfoLevel.WITH_LENS
    val align = when (option("textAlign")) {
        "left" -> com.nikonlink.app.camera.gallery.studio.TextAlign.START
        "center" -> com.nikonlink.app.camera.gallery.studio.TextAlign.CENTER
        "right" -> com.nikonlink.app.camera.gallery.studio.TextAlign.END
        else -> null
    }
    return base.copy(
        ratio = requested.takeIf { it != FrameRatio.ORIGINAL && it in base.supportedRatios } ?: base.ratio,
        palette = if (tone == CanvasTone.DARK) FramePalette.DARK else FramePalette.LIGHT,
        corner = if (rounded) CornerSpec(0.035f) else null,
        info = info?.copy(
            density = if (infoLevel == InfoLevel.WITH_LENS) InfoDensity.VERBOSE else InfoDensity.STANDARD,
            fields = if (infoLevel == InfoLevel.WITH_LENS)
                listOf(InfoField.TITLE, InfoField.LENS, InfoField.SPEC) else emptyList(),
            textScale = minOf(info.textScale * size, if (withLens) .235f else .34f),
            textMinPx = 1,
            textMaxPx = (64 * size).toInt(),
            align = align ?: info.align,
            detailAlign = align ?: info.detailAlign,
        ),
    )
}

internal fun LayoutLayer.focus(axis: String): Float =
    privateParams["loupeFocus$axis"]?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0.5f

/** A second photo slot samples the visible crop at 3x. Its coordinates follow the photo, not the border. */
internal fun LayoutLayer.withLoupe(plan: FramePlan): FramePlan {
    if (privateParams["loupe"] != "true") return plan
    val photo = plan.layers.filterIsInstance<FrameLayer.Photo>().first()
    val src = photo.src
    val dst = photo.dst
    val edge = minOf(dst.width, dst.height)
    if (edge < 24) return plan
    val size = edge / 3
    val sample = (minOf(src.width, src.height) / 9).coerceAtLeast(1)
    val x = src.left + ((focus("X") * src.width).toInt() - sample / 2).coerceIn(0, src.width - sample)
    val y = src.top + ((focus("Y") * src.height).toInt() - sample / 2).coerceIn(0, src.height - sample)
    val right = dst.right - edge / 24
    val top = dst.top + edge / 24
    return plan.copy(layers = plan.layers + FrameLayer.Photo(
        RectI(x, y, x + sample, y + sample), RectI(right - size, top, right, top + size), size / 2f,
    ))
}


internal fun LayoutLayer.plateTypeface(camera: String?, assets: java.io.File): android.graphics.Typeface {
    val family = when (option("font")) {
        "serif" -> "serif"
        "mono" -> "monospace"
        "sans" -> "sans-serif"
        else -> when {
            camera.orEmpty().contains("NIKON", true) -> "sans-serif-medium"
            camera.orEmpty().contains("FUJIFILM", true) -> "serif"
            else -> "sans-serif"
        }
    }
    val font = option("font") ?: if (isSignaturePlate) "misans" else "auto"
    val face = StudioFonts.resolve(font, assets)
        ?: android.graphics.Typeface.create(family, android.graphics.Typeface.NORMAL)
    return if (option("bold") == "true") android.graphics.Typeface.create(face, android.graphics.Typeface.BOLD) else face
}
