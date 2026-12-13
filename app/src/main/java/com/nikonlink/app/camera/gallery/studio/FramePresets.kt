package com.nikonlink.app.camera.gallery.studio

/**
 * 内置版式库：**每条就是一个 [FrameSpec] 字面量**，没有一行绘制代码。
 *
 * 前三个是旧 [com.nikonlink.app.camera.gallery.export.ExportStyle] 的一一对应
 * （`NONE / PARAM_BAR / WHITE_BORDER`），参数逐值照抄旧公式，
 * 由 `LegacyCompatTest` 钉住旧几何不变；后面 6 个是新版式，只调槽位。
 *
 * 加一种版式：在 [FormatId] 加一项 + 在 [of] 加一条 `FrameSpec`。渲染与几何都不用动。
 */
object FramePresets {

    internal const val NIKON_ULTRA_BAND = .132f // trim equal top/bottom whitespace; keep the .044 side inset
    /** 旧白边：短边 4.5%，且不小于 12px。 */
    private val BORDER = EdgeRule(0.045f, LengthBase.SHORT, minPx = 12)

    /** 旧参数条：高度的 10%，夹在 72..280px。 */
    private val BAR = EdgeRule(0.10f, LengthBase.HEIGHT, minPx = 72, maxPx = 280)

    fun of(id: FormatId): FrameSpec = when (id) {
        FormatId.NIKON_ULTRA, FormatId.NIKON_STRIP -> FrameSpec(
            palette = if (id == FormatId.NIKON_STRIP) FramePalette.DARK else FramePalette.LIGHT,
            info = InfoBarSpec(
                placement = BarPlacement.BOTTOM,
                band = BarBand.Stacked(EdgeRule(if (id == FormatId.NIKON_ULTRA) NIKON_ULTRA_BAND else .087f, LengthBase.WIDTH)),
                inset = .044f,
            ),
        )
        FormatId.SIDE_NOTES -> of(FormatId.CLASSIC_PRINT).copy(
            padding = PaddingSpec.all(BORDER),
            info = InfoBarSpec(
                placement = BarPlacement.RIGHT,
                sideNotes = true,
                band = BarBand.Stacked(EdgeRule(0.28f, LengthBase.WIDTH)),
                textScale = 0.115f,
                inset = 0.10f,
                density = InfoDensity.VERBOSE,
            ),
        )
        FormatId.MUSEUM -> of(FormatId.GALLERY).copy(
            padding = PaddingSpec.symmetric(EdgeRule(0.12f), EdgeRule(0.15f)),
            info = of(FormatId.SWISS_GRID).info,
        )
        FormatId.FILM_CARD -> of(FormatId.DARK_FILM).copy(
            corner = CornerSpec(0.035f),
            padding = of(FormatId.POSTCARD).padding,
        )

        // 旧 NONE：原图，无框无字。
        FormatId.CLEAN_CANVAS -> FrameSpec()

        // 旧 PARAM_BAR：底部深色参数条，左对齐两行（机型/镜头 + 曝光参数）。
        FormatId.PARAM_BAR -> FrameSpec(
            palette = FramePalette.DARK,
            info = InfoBarSpec(
                placement = BarPlacement.BOTTOM,
                band = BarBand.Stacked(BAR),
                density = InfoDensity.STANDARD,
                align = TextAlign.START,
                inset = 0.04f,
                textScale = 0.26f,
                textMinPx = 16,
                textMaxPx = 44,
                secondaryScale = 0.82f,
                lineSpacing = 1.30f
            )
        )

        // 旧 WHITE_BORDER：白边 + 底部留白里居中放参数，下边距不小于侧边两倍。
        FormatId.CLASSIC_PRINT -> FrameSpec(
            palette = FramePalette.LIGHT,
            padding = PaddingSpec(
                left = BORDER,
                top = BORDER,
                right = BORDER,
                bottom = EdgeRule(
                    fraction = 0.10f,
                    base = LengthBase.HEIGHT,
                    floor = EdgeFloor.TimesSide(EdgeSide.LEFT, 2f)
                )
            ),
            info = InfoBarSpec(
                placement = BarPlacement.BOTTOM,
                band = BarBand.Padding,
                density = InfoDensity.STANDARD,
                align = TextAlign.CENTER,
                textScale = 0.22f,
                textMinPx = 14,
                textMaxPx = 40,
                secondaryScale = 0.82f,
                lineSpacing = 1.30f
            )
        )

        // 拍立得：三边窄白边 + 一条明显更宽的底边，署名位就落在底边里。
        FormatId.POSTCARD -> FrameSpec(
            palette = FramePalette.LIGHT,
            padding = PaddingSpec(
                left = EdgeRule(0.05f, LengthBase.SHORT, minPx = 12),
                top = EdgeRule(0.05f, LengthBase.SHORT, minPx = 12),
                right = EdgeRule(0.05f, LengthBase.SHORT, minPx = 12),
                bottom = EdgeRule(0.16f, LengthBase.HEIGHT, minPx = 96)
            ),
            info = InfoBarSpec(
                placement = BarPlacement.BOTTOM,
                band = BarBand.Padding,
                density = InfoDensity.STANDARD,
                align = TextAlign.START,
                inset = 0.06f,
                textScale = 0.22f,
                textMinPx = 12,
                textMaxPx = 36
            )
        )

        // 杂志内页：左右留白偏大，标题左、参数右，一行里分两半。
        FormatId.EDITORIAL -> FrameSpec(
            palette = FramePalette.LIGHT,
            padding = PaddingSpec(
                left = EdgeRule(0.06f, LengthBase.SHORT, minPx = 14),
                top = EdgeRule(0.05f, LengthBase.SHORT, minPx = 14),
                right = EdgeRule(0.06f, LengthBase.SHORT, minPx = 14),
                bottom = EdgeRule(0.12f, LengthBase.HEIGHT, minPx = 72)
            ),
            info = InfoBarSpec(
                placement = BarPlacement.BOTTOM,
                band = BarBand.Padding,
                density = InfoDensity.STANDARD,
                align = TextAlign.START,
                detailAlign = TextAlign.END,
                inset = 0.05f,
                textScale = 0.20f,
                textMinPx = 12,
                textMaxPx = 34
            )
        )

        // 暗房铭牌：深底 + 底部居中双行 + 一条分隔线。
        FormatId.DARK_FILM -> FrameSpec(
            palette = FramePalette.DARK,
            padding = PaddingSpec(
                left = EdgeRule(0.055f, LengthBase.SHORT, minPx = 14),
                top = EdgeRule(0.06f, LengthBase.SHORT, minPx = 14),
                right = EdgeRule(0.055f, LengthBase.SHORT, minPx = 14),
                bottom = EdgeRule(0.14f, LengthBase.HEIGHT, minPx = 84)
            ),
            info = InfoBarSpec(
                placement = BarPlacement.BOTTOM,
                band = BarBand.Padding,
                density = InfoDensity.STANDARD,
                align = TextAlign.CENTER,
                textScale = 0.20f,
                textMinPx = 12,
                textMaxPx = 34,
                separator = true
            )
        )

        // 展墙：四边都很大，画面被压小、居中，底部一行参数。
        FormatId.GALLERY -> FrameSpec(
            palette = FramePalette.LIGHT,
            padding = PaddingSpec(
                left = EdgeRule(0.08f, LengthBase.SHORT, minPx = 16),
                top = EdgeRule(0.08f, LengthBase.SHORT, minPx = 16),
                right = EdgeRule(0.08f, LengthBase.SHORT, minPx = 16),
                bottom = EdgeRule(0.15f, LengthBase.HEIGHT, minPx = 96)
            ),
            info = InfoBarSpec(
                placement = BarPlacement.BOTTOM,
                band = BarBand.Padding,
                density = InfoDensity.STANDARD,
                align = TextAlign.CENTER,
                textScale = 0.20f,
                textMinPx = 12,
                textMaxPx = 36
            )
        )

        // 宽银幕：输出钉死 2.39:1，源图按比例补黑边（不裁画面），底部一条小字条。
        FormatId.CINEMA_SCOPE -> FrameSpec(
            ratio = OutputRatio.R239_1,
            ratioFit = RatioFit.PAD,
            palette = FramePalette.DARK,
            info = InfoBarSpec(
                placement = BarPlacement.BOTTOM,
                band = BarBand.Stacked(EdgeRule(0.055f, LengthBase.HEIGHT, minPx = 44, maxPx = 140)),
                density = InfoDensity.COMPACT,
                align = TextAlign.CENTER,
                textScale = 0.30f,
                textMinPx = 11,
                textMaxPx = 28
            )
        )

        // 瑞士网格：细白边 + 底部一条带分隔线的三行信息区，左对齐。
        FormatId.SWISS_GRID -> FrameSpec(
            palette = FramePalette.LIGHT,
            padding = PaddingSpec(
                left = EdgeRule(0.045f, LengthBase.SHORT, minPx = 12),
                top = EdgeRule(0.04f, LengthBase.SHORT, minPx = 12),
                right = EdgeRule(0.045f, LengthBase.SHORT, minPx = 12),
                bottom = EdgeRule(0.10f, LengthBase.HEIGHT, minPx = 64)
            ),
            info = InfoBarSpec(
                placement = BarPlacement.BOTTOM,
                band = BarBand.Padding,
                density = InfoDensity.VERBOSE,
                align = TextAlign.START,
                textScale = 0.24f,
                textMinPx = 12,
                textMaxPx = 34,
                secondaryScale = 0.76f,
                lineSpacing = 1.18f,
                separator = true
            )
        )
    }
}
