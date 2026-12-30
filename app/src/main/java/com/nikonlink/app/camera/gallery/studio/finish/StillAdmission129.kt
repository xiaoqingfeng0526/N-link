package com.nikonlink.app.camera.gallery.studio.finish

/** Validate the frozen request before reserving a destination. A resolved auto mask is
 * checked again by the NEF renderer. An existing visible receipt needs no new inference. */
internal fun FinishRecipe.checkStill129(name:String,quick:Boolean,automatic:Boolean) {
    if(export.format!=StillFormat129.PNG)return
    val problem=stillProblem129(name.endsWith(".nef",true),quick,automatic) ?: return
    throw BaseColorUnavailable(BaseColorUnavailable.Reason.UNSUPPORTED,problem)
}

internal fun FinishRecipe.stillProblem129(nef:Boolean,quick:Boolean,automatic:Boolean):String? =
    when {
        quick -> "快速副本仅支持 JPEG，请另存原尺寸 PNG。"
        !nef -> "PNG 需要 NEF 原片，请从原片重新导出。"
        export.sizeMode!=SizeMode.SOURCE -> "PNG 仅支持原尺寸导出。"
        export.ultraHdr -> "PNG 当前仅支持 SDR，无法保留 HDR。"
        color.reshape!=null -> "PNG 暂不支持塑形，请调整配方后重新导出。"
        !automatic && automaticMasks.isNotEmpty() -> "请先完成 AI 蒙版，再导出 PNG。"
        else -> null
    }
