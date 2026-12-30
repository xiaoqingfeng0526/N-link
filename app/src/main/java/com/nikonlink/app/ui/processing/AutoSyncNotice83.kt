package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.*

/** Update the current effect only. In particular, do not copy the gallery's photographic look. */
internal fun FinishStore.saveAutoBase83(aes: AesLook): String {
    unreadableRecipe196()?.let { return it }
    val active = recipe.value
    val updated = active.color.copy(staticBase = null, aes = aes)
    save(active.copy(color = updated))
    return autoStudio.value.syncNotice83("已保存智能底色，逐张分析") +
        if (updated.stacked47()) " 先 AI 自动调色，再套用固定 LUT，叠加可能偏色或丢失高光。" else ""
}

/** Read the committed selection after the action. Only portrait sync selects CURRENT. */
internal fun AutoStudio.syncNotice83(change: String): String {
    if(unresolvedSource197) return if(enabled)
        "$change。效果来源尚未确认，现只保留原片。请重新选择「当前效果」后再拍摄。"
    else "$change。自动出片已关闭，效果来源尚未确认。请重新选择「当前效果」并开启。"
    val selected = source.label
    return when {
        !enabled && source != StudioSource.CURRENT ->
            "$change。自动出片已关闭，来源仍为「$selected」。请切到「当前效果」并开启。"
        !enabled -> "$change。已选「当前效果」，自动出片仍关闭。"
        source != StudioSource.CURRENT ->
            "$change。自动出片仍选「$selected」。请切到「当前效果」再拍摄。"
        else -> "$change。自动出片已开启，后续照片使用「当前效果」。"
    }
}
