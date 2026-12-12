package com.nikonlink.app.camera.gallery.export

import com.nikonlink.app.camera.gallery.studio.FormatId
import com.nikonlink.app.camera.gallery.studio.FramePresets
import com.nikonlink.app.camera.gallery.studio.FrameSpec
import com.nikonlink.app.camera.gallery.studio.PhotoText

/**
 * 兼容桥：旧 [ExportStyle] → 槽位模型。
 *
 * 三个旧版式在 `FramePresets` 里就是三个 `FrameSpec` 字面量（参数逐值照抄旧
 * `FrameLayoutMath`），所以这里只是改个名字，不含任何新几何。
 * 旧枚举继续对外提供，旧调用方（`PreviewShareExporter`）一行都不用改。
 */
fun ExportStyle.toFrameSpec(): FrameSpec = when (this) {
    ExportStyle.NONE -> FramePresets.of(FormatId.CLEAN_CANVAS)
    ExportStyle.PARAM_BAR -> FramePresets.of(FormatId.PARAM_BAR)
    ExportStyle.WHITE_BORDER -> FramePresets.of(FormatId.CLASSIC_PRINT)
}

/** EXIF 摘要 → 版式文本（渲染层不碰 EXIF，编译器只吃纯数据）。 */
fun ExportFrame.ExifSummary.toPhotoText(): PhotoText =
    PhotoText(title = titleLine, detail = specLine)
