package com.nikonlink.app.camera.gallery.studio

import android.graphics.Bitmap
import android.graphics.Canvas

/**
 * 执行 [FramePlan]：一层 Canvas 走完，不落中间文件。
 *
 * 这里**没有几何**——所有坐标/字号来自 `FrameCompiler`。预览档与成片档的差别只在于
 * 编译时传的源尺寸与 `pxScale`（见 `FrameCompiler.compilePreview`），绘制路径完全一致。
 */
object PhotoComposer {

    fun render(plan: FramePlan, src: Bitmap, typeface: android.graphics.Typeface? = null,
               plateWidth: Float = plan.width * .92f): Bitmap {
        val out = Bitmap.createBitmap(plan.width, plan.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        draw(plan, AndroidFrameSink(canvas, src, typeface, plateWidth))
        return out
    }

    /** 把计划逐层交给 [sink]；单测用记录型 sink 走这条路。 */
    fun draw(plan: FramePlan, sink: FrameSink) {
        plan.layers.forEach { layer ->
            when (layer) {
                is FrameLayer.Fill -> sink.fill(layer.rect, layer.color)
                is FrameLayer.Photo -> sink.photo(layer.src, layer.dst, layer.cornerRadius)
                is FrameLayer.Text -> sink.text(
                    text = layer.text,
                    x = layer.x,
                    baseline = layer.baseline,
                    sizePx = layer.sizePx,
                    color = layer.color,
                    align = layer.align,
                    mono = layer.mono
                )
            }
        }
    }
}
