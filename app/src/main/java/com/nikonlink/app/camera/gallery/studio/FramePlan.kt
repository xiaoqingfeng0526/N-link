package com.nikonlink.app.camera.gallery.studio

/**
 * [FrameCompiler] 的输出：一张**纯数据**的出片图纸。
 *
 * 绘制层（`PhotoComposer`）不再做任何算术——它只按 [layers] 顺序执行：填色、贴图、写字。
 * 因此所有几何都能在纯 JVM 单测里断言，不需要 Bitmap / Canvas。
 */
data class FramePlan(
    val width: Int,
    val height: Int,
    /** 画面区（不含内边距与信息栏）。圆角、预览定位、标注避让都以它为准。 */
    val photo: RectI,
    /** 按绘制顺序排列的层；第一条通常是整张画布的底色。 */
    val layers: List<FrameLayer>,
    val infoBand: RectI? = null,
) {
    fun layerTexts(): List<FrameLayer.Text> = layers.filterIsInstance<FrameLayer.Text>()
}

/** 整数矩形（输出像素、左上闭右下开）。 */
data class RectI(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    fun inset(edges: Edges) =
        RectI(left + edges.left, top + edges.top, right - edges.right, bottom - edges.bottom)

    companion object {
        val NONE = RectI(0, 0, 0, 0)

        /** [left] 侧裁掉 [dx] 像素后剩下的矩形（信息栏占位用）。 */
        fun at(left: Int, top: Int, width: Int, height: Int) = RectI(left, top, left + width, top + height)
    }
}

/** 文字对齐。x 由 [FrameCompiler] 算出，对齐方式透传给画笔，所以不需要提前测字宽。 */
enum class TextAlign { START, CENTER, END }

/**
 * 一层绘制指令。只有四种，绘制层不需要知道「版式」是什么。
 *
 * [Photo] 带圆角，渲染层在圆角为 0 且 1:1 贴图时必须走与旧实现完全相同的 API，
 * 这条兼容性分支写在 `PhotoComposer` 里并有用例钉住。
 */
sealed interface FrameLayer {
    /** 实心矩形填充；整张画布时渲染层用 `drawColor`。 */
    data class Fill(val rect: RectI, val color: Int) : FrameLayer

    /** 画面：把源图的 [src] 区域贴到 [dst]，可带圆角。 */
    data class Photo(val src: RectI, val dst: RectI, val cornerRadius: Float) : FrameLayer

    /** 一行文字。[baseline] 是绝对 y（已含垂直居中），x 已按 [align] 折算好。 */
    data class Text(
        val text: String,
        val x: Float,
        val baseline: Float,
        val sizePx: Float,
        val color: Int,
        val align: TextAlign,
        val mono: Boolean = true
    ) : FrameLayer
}
