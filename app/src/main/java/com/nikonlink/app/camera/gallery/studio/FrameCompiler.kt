package com.nikonlink.app.camera.gallery.studio

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 版式编译器：`[FrameSpec] + 源尺寸 → [FramePlan]`。**纯 Kotlin，无 Android 依赖**。
 *
 * 分三步，每步都可单测：
 * 1. 解槽位：内边距 / 信息栏厚度 / 圆角（见 [EdgeRule] / [CornerSpec]）；
 * 2. 摆框：按目标比例收内容框 → 扣掉信息栏 → 裁或补出画面区；
 * 3. 出层：底色、画面、信息栏文字、标注层，按绘制顺序排好，坐标全部算成 Float/Int。
 *
 * 绘制层 `PhotoComposer` 拿到 [FramePlan] 后不再做算术，因此「版式正确性」全部锁在这里。
 */
object FrameCompiler {

    /**
     * @param pxScale 钳位阈值的整体缩放：成片传 1f；预览档传 `预览长边 / 成片长边`，
     *   让小图预览不会因为「最小 12px 白边 / 最小 16px 字号」而比例失真。
     */
    fun compile(
        spec: FrameSpec,
        srcWidth: Int,
        srcHeight: Int,
        text: PhotoText = PhotoText(),
        pxScale: Float = 1f
    ): FramePlan {
        val srcW = max(1, srcWidth)
        val srcH = max(1, srcHeight)
        val scale = if (pxScale > 0f) pxScale else 1f

        // 1. 解槽位
        val padding = spec.padding.resolve(srcW, srcH, scale)
        val bar = spec.info?.let { resolveBar(it, srcW, srcH, scale) }

        // 2. 摆框：内容区 = 源图 + 会挤占位置的信息栏
        val extraLeft = bar?.stackedWidth(BarPlacement.LEFT) ?: 0
        val extraRight = bar?.stackedWidth(BarPlacement.RIGHT) ?: 0
        val extraTop = bar?.stackedWidth(BarPlacement.TOP) ?: 0
        val extraBottom = bar?.stackedWidth(BarPlacement.BOTTOM) ?: 0

        val contentW = srcW + extraLeft + extraRight
        val contentH = srcH + extraTop + extraBottom
        val availableW = contentW + padding.horizontal()
        val availableH = contentH + padding.vertical()
        // 比例约束的是**整张输出**（含内边距）：勾了 1:1 就必须拿到 1:1，
        // 不能因为加了白边变成 1.03:1。所以先定量输出，再回推画面框。
        val outW: Int
        val outH: Int
        if (spec.ratio.isOriginal) {
            outW = availableW
            outH = availableH
        } else {
            val fitted = fitInside(availableW, availableH, spec.ratio)
            outW = fitted.first
            outH = fitted.second
        }
        val boxW = max(1, outW - padding.horizontal())
        val boxH = max(1, outH - padding.vertical())
        val box = RectI(padding.left, padding.top, padding.left + boxW, padding.top + boxH)

        // 信息栏条带 + 画面区（信息栏优先占位，画面用剩下的部分）
        val bandRect = bar?.let { rectOfBand(it, box, padding, outW, outH) }
        var photoBox = box
        if (bar != null && bandRect != null && bar.band is BarBand.Stacked) {
            photoBox = subtractBand(photoBox, bandRect, bar.placement)
        }
        if (photoBox.isEmpty) photoBox = box

        // 画面区：原比例时严格 1:1（保证旧版式逐像素一致）；否则裁或补
        val (srcRect, dstRect) = when {
            spec.ratio.isOriginal -> RectI(0, 0, srcW, srcH) to photoBox
            spec.ratioFit == RatioFit.CROP -> centeredCrop(srcW, srcH, photoBox) to photoBox
            else -> RectI(0, 0, srcW, srcH) to containIn(srcW, srcH, photoBox)
        }

        // 3. 出层
        val layers = ArrayList<FrameLayer>(6)
        when (val backdrop = spec.palette.backdrop) {
            is Backdrop.Solid -> layers += FrameLayer.Fill(RectI(0, 0, outW, outH), backdrop.color)
        }
        layers += FrameLayer.Photo(
            src = srcRect,
            dst = dstRect,
            cornerRadius = spec.corner?.resolve(dstRect.width, dstRect.height, scale) ?: 0f
        )

        if (spec.info != null && bandRect != null) {
            layers += infoLayers(spec.info, bandRect, spec.palette, text, scale)
        }
        layers += markLayers(spec.marks, outW, outH, spec.palette, bandRect, scale)

        return FramePlan(width = outW, height = outH, photo = dstRect, layers = layers, infoBand = bandRect)
    }

    /**
     * 预览档：把成片图纸按同一套规则缩到长边 [longEdge] 以内。
     *
     * 预览与成片**分开编译**，不共用位图：预览只看几何是否对，成片才逐像素渲染。
     */
    fun compilePreview(
        spec: FrameSpec,
        srcWidth: Int,
        srcHeight: Int,
        text: PhotoText = PhotoText(),
        longEdge: Int = 1440
    ): FramePlan {
        val srcW = max(1, srcWidth)
        val srcH = max(1, srcHeight)
        val target = max(1, longEdge)
        val longest = max(srcW, srcH)
        val scale = if (longest <= target) 1f else target.toFloat() / longest
        val w = max(1, (srcW * scale).roundToInt())
        val h = max(1, (srcH * scale).roundToInt())
        return compile(spec, w, h, text, pxScale = scale)
    }

    // ---- 槽位解算 ----

    private data class BarGeometry(
        val spec: InfoBarSpec,
        val placement: BarPlacement,
        val band: BarBand,
        val thickness: Int
    ) {
        fun stackedWidth(side: BarPlacement): Int =
            if (band is BarBand.Stacked && placement == side) thickness else 0
    }

    private fun resolveBar(spec: InfoBarSpec, srcW: Int, srcH: Int, scale: Float): BarGeometry {
        val thickness = when (val band = spec.band) {
            is BarBand.Stacked -> band.thickness.resolve(srcW, srcH, scale)
            BarBand.Padding -> 0
        }
        return BarGeometry(spec, spec.placement, spec.band, thickness)
    }

    private fun rectOfBand(
        bar: BarGeometry,
        box: RectI,
        padding: Edges,
        outW: Int,
        outH: Int
    ): RectI {
        val stacked = bar.band is BarBand.Stacked
        val t = if (bar.spec.sideNotes) min(bar.thickness, (box.width * .32f).toInt()) else bar.thickness
        return when (bar.placement) {
            BarPlacement.BOTTOM -> if (stacked) {
                RectI(box.left, max(box.top, box.bottom - t), box.right, box.bottom)
            } else {
                RectI(padding.left, max(0, outH - padding.bottom), outW - padding.right, outH)
            }

            BarPlacement.TOP -> if (stacked) {
                RectI(box.left, box.top, box.right, min(box.bottom, box.top + t))
            } else {
                RectI(padding.left, 0, outW - padding.right, padding.top)
            }

            BarPlacement.LEFT -> if (stacked) {
                RectI(box.left, box.top, min(box.right, box.left + t), box.bottom)
            } else {
                RectI(0, padding.top, padding.left, outH - padding.bottom)
            }

            BarPlacement.RIGHT -> if (stacked) {
                RectI(max(box.left, box.right - t), box.top, box.right, box.bottom)
            } else {
                RectI(max(0, outW - padding.right), padding.top, outW, outH - padding.bottom)
            }
        }
    }

    private fun subtractBand(box: RectI, band: RectI, placement: BarPlacement): RectI = when (placement) {
        BarPlacement.BOTTOM -> RectI(box.left, box.top, box.right, max(box.top, band.top))
        BarPlacement.TOP -> RectI(box.left, min(box.bottom, band.bottom), box.right, box.bottom)
        BarPlacement.LEFT -> RectI(min(box.right, band.right), box.top, box.right, box.bottom)
        BarPlacement.RIGHT -> RectI(box.left, box.top, max(box.left, band.left), box.bottom)
    }

    // ---- 比例与画面 ----

    /** 目标比例下能塞进 `w × h` 的最大框。 */
    private fun fitInside(w: Int, h: Int, ratio: OutputRatio): Pair<Int, Int> {
        val rw = ratio.w.toDouble()
        val rh = ratio.h.toDouble()
        val byHeight = (h * rw / rh).roundToInt()
        return if (byHeight <= w) {
            max(1, byHeight) to h
        } else {
            w to max(1, (w * rh / rw).roundToInt())
        }
    }

    /** 源图按自身比例缩进 [box]（信箱/画框留白走底色）。 */
    private fun containIn(srcW: Int, srcH: Int, box: RectI): RectI {
        if (box.isEmpty) return box
        val scale = min(box.width.toDouble() / srcW, box.height.toDouble() / srcH)
        val w = max(1, (srcW * scale).roundToInt()).coerceAtMost(box.width)
        val h = max(1, (srcH * scale).roundToInt()).coerceAtMost(box.height)
        val left = box.left + (box.width - w) / 2
        val top = box.top + (box.height - h) / 2
        return RectI(left, top, left + w, top + h)
    }

    /** 源图居中最裁到 [box] 的比例（不放大，只裁）。 */
    private fun centeredCrop(srcW: Int, srcH: Int, box: RectI): RectI {
        if (box.isEmpty) return RectI(0, 0, srcW, srcH)
        val target = box.width.toDouble() / box.height
        val current = srcW.toDouble() / srcH
        return if (current > target) {
            val w = max(1, (srcH * target).roundToInt()).coerceAtMost(srcW)
            val left = (srcW - w) / 2
            RectI(left, 0, left + w, srcH)
        } else {
            val h = max(1, (srcW / target).roundToInt()).coerceAtMost(srcH)
            val top = (srcH - h) / 2
            RectI(0, top, srcW, top + h)
        }
    }

    // ---- 信息栏 ----

    private fun infoLayers(
        spec: InfoBarSpec,
        band: RectI,
        palette: FramePalette,
        text: PhotoText,
        scale: Float
    ): List<FrameLayer> {
        val layers = ArrayList<FrameLayer>(4)
        val horizontal = spec.placement == BarPlacement.TOP || spec.placement == BarPlacement.BOTTOM
        val thickness = if (horizontal) band.height else band.width
        if (thickness <= 0) return layers

        if (spec.separator) {
            val t = max(1, scale.roundToInt())
            val rect = when (spec.placement) {
                BarPlacement.BOTTOM -> RectI(band.left, band.top, band.right, min(band.bottom, band.top + t))
                BarPlacement.TOP -> RectI(band.left, max(band.top, band.bottom - t), band.right, band.bottom)
                BarPlacement.LEFT -> RectI(max(band.left, band.right - t), band.top, band.right, band.bottom)
                BarPlacement.RIGHT -> RectI(band.left, band.top, min(band.right, band.left + t), band.bottom)
            }
            layers += FrameLayer.Fill(rect, palette.separator)
        }

        if (!horizontal && spec.sideNotes) {
            // Separate the camera, lens, individual exposure values and date. A long
            // lens name must never squeeze the other rows or cross into the photo.
            val x = band.left + band.width * spec.inset
            val details = text.detail.split(Regex("\\s{2,}")).filter { it.isNotBlank() }
            val title = text.title.substringBefore("  ").trim().ifEmpty { "N-Link" }
            val size = min(band.width * spec.textScale, band.height / (10f + 1.5f * details.size))
            fun line(value: String, baseline: Float, factor: Float, primary: Boolean = false) {
                if (value.isNotBlank()) layers += FrameLayer.Text(value, x, baseline, size * factor,
                    if (primary) palette.title else palette.detail, TextAlign.START)
            }
            val top = band.top + band.height * .075f
            line(title, top + size, 1f, true)
            line(text.lens, top + size * 2.35f, .68f)
            val ruleY = (top + size * 3.18f).toInt()
            layers += FrameLayer.Fill(RectI(x.toInt(), ruleY, (x + band.width * .18f).toInt(),
                ruleY + max(1, (size * .06f).toInt())), palette.title)
            details.forEachIndexed { index, item -> line(item, top + size * (4.7f + 1.5f * index), .83f) }
            line(text.date, band.bottom - band.height * .06f, .66f)
            return layers
        }

        val fields = spec.fields.ifEmpty {
            when (spec.density) {
                InfoDensity.COMPACT -> listOf(InfoField.TITLE)
                InfoDensity.STANDARD -> listOf(InfoField.TITLE, InfoField.SPEC)
                InfoDensity.VERBOSE -> listOf(InfoField.TITLE, InfoField.SPEC, InfoField.DATE)
            }
        }
        val lines = fields.map { text.forField(it) }.filter { it.isNotBlank() }
        if (lines.isEmpty()) return layers

        val primary = (thickness * spec.textScale).coerceIn(
            spec.textMinPx * scale,
            max(spec.textMinPx * scale, spec.textMaxPx * scale)
        )
        val lineStep = primary * spec.lineSpacing
        val total = lineStep * lines.size
        val firstBaseline = band.top + (band.height - total) / 2f + primary
        val detailAlign = spec.detailAlign ?: spec.align

        lines.forEachIndexed { index, line ->
            val size = if (index == 0) primary else primary * spec.secondaryScale
            val align = if (index == 0) spec.align else detailAlign
            layers += FrameLayer.Text(
                text = line,
                x = anchorX(align, band, spec.inset),
                baseline = firstBaseline + lineStep * index,
                sizePx = size,
                color = if (index == 0) palette.title else palette.detail,
                align = align,
                mono = true
            )
        }
        return layers
    }

    private fun anchorX(align: TextAlign, band: RectI, inset: Float): Float = when (align) {
        TextAlign.START -> band.left + band.width * inset
        TextAlign.CENTER -> (band.left + band.right) / 2f
        TextAlign.END -> band.right - band.width * inset
    }

    // ---- 标注层（署名 / 浮层水印）----

    private fun markLayers(
        marks: MarksSpec,
        outW: Int,
        outH: Int,
        palette: FramePalette,
        band: RectI?,
        scale: Float
    ): List<FrameLayer> {
        val layers = ArrayList<FrameLayer>(2)
        marks.signature?.let { m ->
            if (m.enabled) layers += markLayer(m, outW, outH, palette.title, band, scale)
        }
        marks.watermark?.let { m ->
            if (m.enabled) layers += markLayer(m, outW, outH, palette.title, band, scale)
        }
        return layers
    }

    private fun markLayer(
        mark: TextMarkSpec,
        outW: Int,
        outH: Int,
        color: Int,
        band: RectI?,
        scale: Float
    ): FrameLayer.Text {
        val short = min(outW, outH).toFloat()
        val size = max(1f, short * mark.sizePct)
        val inset = short * mark.insetPct
        val bottomLimit = if (mark.avoidInfoBar && band != null && mark.anchor.isBottomRow) {
            band.top.toFloat()
        } else {
            outH.toFloat()
        }
        val baseline = when {
            mark.anchor.isTopRow -> inset + size
            mark.anchor.isBottomRow -> max(size, bottomLimit - inset)
            else -> outH / 2f + size * 0.35f
        }
        val align = when {
            mark.anchor.isLeftColumn -> TextAlign.START
            mark.anchor.isRightColumn -> TextAlign.END
            else -> TextAlign.CENTER
        }
        val x = when (align) {
            TextAlign.START -> inset
            TextAlign.END -> outW - inset
            TextAlign.CENTER -> outW / 2f
        }
        return FrameLayer.Text(
            text = mark.text,
            x = x,
            baseline = baseline,
            sizePx = size,
            color = applyOpacity(color, mark.opacity),
            align = align,
            mono = mark.mono
        )
    }

    private val Anchor.isTopRow: Boolean
        get() = this == Anchor.TOP_LEFT || this == Anchor.TOP_CENTER || this == Anchor.TOP_RIGHT

    private val Anchor.isBottomRow: Boolean
        get() = this == Anchor.BOTTOM_LEFT || this == Anchor.BOTTOM_CENTER || this == Anchor.BOTTOM_RIGHT

    private val Anchor.isLeftColumn: Boolean
        get() = this == Anchor.TOP_LEFT || this == Anchor.MIDDLE_LEFT || this == Anchor.BOTTOM_LEFT

    private val Anchor.isRightColumn: Boolean
        get() = this == Anchor.TOP_RIGHT || this == Anchor.MIDDLE_RIGHT || this == Anchor.BOTTOM_RIGHT

    /** 按百分比压低不透明度；[opacity] ≥ 100 原样返回。 */
    fun applyOpacity(color: Int, opacity: Int): Int {
        if (opacity >= 100) return color
        val pct = opacity.coerceIn(0, 100)
        val alpha = ((color ushr 24) and 0xFF) * pct / 100
        return (alpha shl 24) or (color and 0x00FFFFFF)
    }
}
