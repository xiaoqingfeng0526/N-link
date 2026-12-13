package com.nikonlink.app.camera.gallery

import android.content.Context
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.ui.glass.NlGlass
import com.nikonlink.app.shared.ui.glass.optionButtons

internal enum class DownloadChoice { CURRENT, QUICK, ORIGINAL }

internal fun chooseDownload(context: Context, count: Int, recipe: FinishRecipe, choose: (DownloadChoice) -> Unit) {
    val look = when (recipe.color.source) {
        ColorSource.CUBE -> "LUT"
        ColorSource.NP3 -> recipe.color.np3?.displayName ?: "NP3"
        ColorSource.BUILTIN -> "内置滤镜"
        ColorSource.NONE -> "原色"
    }
    NlGlass.dialog(context)
        .setTitle("选择下载方式 · $count 张")
        .optionButtons(arrayOf(
            "JPEG · 套用当前配方\n$look、调整、边框和标注",
            "JPEG · 快速分享\n长边 2560px，原色无边框",
            "按原下载设置\n使用当前下载格式及质量设置",
        ), cancelRow = true) { _, i -> choose(DownloadChoice.entries[i]) }
        .show()
}

internal fun shareSources(selected: List<CameraFile>, all: List<CameraFile>): List<CameraFile> {
    val byHandle = all.associateBy { it.handle }
    return RawJpegPairing.expand(selected, RawJpegPairing.plan(all),
        RawJpegPairing.DownloadMode.JPEG_ONLY, byHandle::get)
}

internal fun CameraFile.canMakeJpeg() = format == CameraFileFormat.JPEG || fileName.endsWith(".nef", true)
