package com.nikonlink.app.camera.gallery.studio.finish

/** 只应用配方的某几层。竞品的「仅水印样式」就是 MARKS_ONLY。 */
enum class RecipeScope(val label: String) {
    ALL("全部"), COLOR_ONLY("仅色彩"), LAYOUT_ONLY("仅版式"), MARKS_ONLY("全部标注"),
    EXPORT_ONLY("仅导出"), WATERMARK_ONLY("仅水印"), SIGNATURE_ONLY("仅署名"),
    STAMP_ONLY("仅印章"), PLATE_ONLY("仅铭牌"),
}

fun FinishRecipe.applyTo(current: FinishRecipe, scope: RecipeScope): FinishRecipe = when (scope) {
    RecipeScope.ALL -> copy(photoCrop = current.photoCrop, photoLocal = current.photoLocal)
    RecipeScope.COLOR_ONLY -> current.copy(color = color)
    RecipeScope.LAYOUT_ONLY -> current.copy(layout = layout)
    RecipeScope.MARKS_ONLY -> current.copy(marks = marks)
    RecipeScope.EXPORT_ONLY -> current.copy(export = export)
    RecipeScope.WATERMARK_ONLY -> current.copy(marks = current.marks.copy(watermark = marks.watermark))
    RecipeScope.SIGNATURE_ONLY -> current.copy(marks = current.marks.copy(signature = marks.signature))
    RecipeScope.STAMP_ONLY -> current.copy(marks = current.marks.copy(stamp = marks.stamp))
    RecipeScope.PLATE_ONLY -> current.copy(marks = current.marks.copy(exifPlate = marks.exifPlate))
}

/**
 * 验收：导入一个只含水印的配方并选择 MARKS_ONLY，
 * 当前配方的 color 与 layout 必须逐字段不变。
 */
