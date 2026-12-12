package com.nikonlink.app.camera.gallery.export

import com.nikonlink.app.camera.gallery.studio.FrameCompiler
import com.nikonlink.app.camera.gallery.studio.FrameLayer
import com.nikonlink.app.camera.gallery.studio.FramePlan
import com.nikonlink.app.camera.gallery.studio.FrameSink
import com.nikonlink.app.camera.gallery.studio.PhotoComposer
import com.nikonlink.app.camera.gallery.studio.PhotoText
import com.nikonlink.app.camera.gallery.studio.RectI
import com.nikonlink.app.camera.gallery.studio.TextAlign
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 旧版式兼容性回归。
 *
 * 变更把 `ExportFrame.apply` 的三段 `when` 换成槽位引擎，这里用两条路钉住「输出没变」：
 *
 * 1. **几何**：新引擎对每个旧版式算出的画布尺寸 / 画面矩形 / 字号，必须与仍然保留在
 *    [FrameLayoutMath] 里的旧公式逐值相等（多个分辨率 × 横竖构图）。
 * 2. **绘制**：把 [RecordingSink] 接进 `PhotoComposer`，断言新的绘制指令流与
 *    **逐行抄自改动前 `ExportFrame.apply`** 的 [legacyOps] 完全一致——包括顺序、
 *    坐标、字号、颜色、对齐。单测环境没有真实 Canvas，所以比不了像素；
 *    但指令流一致 + `PhotoComposer` 对每条指令只调一个固定 Canvas API，
 *    等价于「同样的调用序列」。真实像素随后的 `assembleDebug` 与真机出图覆核。
 *
 * 为什么不做像素级对比：本工程的 Robolectric 4.16 沙箱里 `drawText` 不栅格化
 * （探针用例结论：`drawColor` 有像素，`drawText` 0 像素），没有真实 Canvas 就无从逐像素比。
 * 替代验证 = 上面的指令流等价 + `AndroidFrameSink` 里两条「与旧实现同 API」的分支
 * （整张填充走 `drawColor`、1:1 贴图走 `drawBitmap(bitmap, x, y, null)`）。
 */
class LegacyFrameCompatTest {

    private val sizes = listOf(
        4000 to 3000,
        2048 to 1365,
        3000 to 4000,
        1080 to 1920,
        200 to 150,
        6016 to 4016
    )

    private val full = PhotoText(
        title = "NIKON Z6III  NIKKOR Z 24-70mm f/2.8 S",
        detail = "50mm  f/2.8  1/250s  ISO400"
    )

    private val titleOnly = PhotoText(title = "N-Link  Z6III")

    // ---- 1. 几何逐值一致 ----

    @Test
    fun `旧版式画布尺寸与画面矩形与旧公式一致`() {
        for (style in ExportStyle.entries) {
            for ((w, h) in sizes) {
                val old = FrameLayoutMath.spec(style, w, h)
                val plan = FrameCompiler.compile(style.toFrameSpec(), w, h, full)
                val label = "$style ${w}x$h"
                assertEquals("$label 画布宽", w + old.left + old.right, plan.width)
                assertEquals("$label 画布高", h + old.top + old.bottom, plan.height)
                assertEquals(label + " 画面", RectI(old.left, old.top, old.left + w, old.top + h), plan.photo)
            }
        }
    }

    @Test
    fun `旧版式字号与旧公式一致`() {
        for (style in ExportStyle.entries) {
            for ((w, h) in sizes) {
                val old = FrameLayoutMath.spec(style, w, h)
                val plan = FrameCompiler.compile(style.toFrameSpec(), w, h, full)
                val lines = plan.layerTexts()
                if (style == ExportStyle.NONE) {
                    assertTrue("$style 不该有文字", lines.isEmpty())
                    continue
                }
                assertEquals("$style ${w}x$h 首行字号", old.textSizePx, lines.first().sizePx, 0f)
            }
        }
    }

    @Test
    fun `旧版式只有原样模式不扩边`() {
        val plan = FrameCompiler.compile(ExportStyle.NONE.toFrameSpec(), 4000, 3000, full)
        assertEquals(4000, plan.width)
        assertEquals(3000, plan.height)
        assertEquals(RectI(0, 0, 4000, 3000), plan.photo)
    }

    // ---- 2. 绘制指令流逐条一致 ----

    @Test
    fun `参数条的绘制指令流与改动前一致`() {
        assertSameOps(ExportStyle.PARAM_BAR)
    }

    @Test
    fun `白边版式的绘制指令流与改动前一致`() {
        assertSameOps(ExportStyle.WHITE_BORDER)
    }

    @Test
    fun `只有机型时少画一行参数`() {
        for (style in listOf(ExportStyle.PARAM_BAR, ExportStyle.WHITE_BORDER)) {
            val sink = RecordingSink()
            PhotoComposer.draw(
                FrameCompiler.compile(style.toFrameSpec(), 2048, 1365, titleOnly),
                sink
            )
            assertEquals(1, sink.texts().size)
            assertEquals(legacyOps(2048, 1365, style, titleOnly.title, titleOnly.detail), sink.ops)
        }
    }

    @Test
    fun `画面永远是一比一贴图且无圆角`() {
        for (style in ExportStyle.entries) {
            val plan = FrameCompiler.compile(style.toFrameSpec(), 4000, 3000, full)
            val photo = plan.layers.filterIsInstance<FrameLayer.Photo>().single()
            assertEquals(RectI(0, 0, 4000, 3000), photo.src)
            assertEquals(0f, photo.cornerRadius, 0f)
            assertEquals(plan.photo.width, photo.dst.width)
            assertEquals(plan.photo.height, photo.dst.height)
        }
    }

    private fun assertSameOps(style: ExportStyle) {
        for ((w, h) in sizes) {
            for (text in listOf(full, titleOnly)) {
                val sink = RecordingSink()
                val plan = FrameCompiler.compile(style.toFrameSpec(), w, h, text)
                PhotoComposer.draw(plan, sink)
                assertEquals("$style ${w}x$h", legacyOps(w, h, style, text.title, text.detail), sink.ops)
            }
        }
    }

    /**
     * 改动前 `ExportFrame.apply` 的绘制逻辑，逐行照抄（`Canvas` 调用换成 [Op]）。
     * 它是这次兼容性断言的**唯一基准**，不要为了让测试通过去改它。
     */
    private fun legacyOps(srcW: Int, srcH: Int, style: ExportStyle, title: String, detail: String): List<Op> {
        val s = FrameLayoutMath.spec(style, srcW, srcH)
        val outW = srcW + s.left + s.right
        val outH = srcH + s.top + s.bottom
        val dark = style == ExportStyle.PARAM_BAR
        val ops = ArrayList<Op>()
        ops += Op.Fill(RectI(0, 0, outW, outH), if (dark) 0xFF101010.toInt() else 0xFFFFFFFF.toInt())
        ops += Op.Photo(
            src = RectI(0, 0, srcW, srcH),
            dst = RectI(s.left, s.top, s.left + srcW, s.top + srcH),
            cornerRadius = 0f
        )
        val lineHeight = s.textSizePx * 1.30f
        val total = if (detail.isBlank()) lineHeight else lineHeight * 2
        val firstBaseline = (outH - s.bottom) + (s.bottom - total) / 2f + s.textSizePx
        val x = if (dark) s.left + outW * 0.04f else outW / 2f
        val align = if (dark) TextAlign.START else TextAlign.CENTER
        ops += Op.Text(
            text = title,
            x = x,
            baseline = firstBaseline,
            sizePx = s.textSizePx,
            color = if (dark) 0xFFF2F2F2.toInt() else 0xFF2A2A2A.toInt(),
            align = align,
            mono = true
        )
        if (detail.isNotBlank()) {
            ops += Op.Text(
                text = detail,
                x = x,
                baseline = firstBaseline + lineHeight,
                sizePx = s.textSizePx * 0.82f,
                color = if (dark) 0xFFA8A8A8.toInt() else 0xFF666666.toInt(),
                align = align,
                mono = true
            )
        }
        return ops
    }

    // ---- 记录型 sink ----

    private sealed interface Op {
        data class Fill(val rect: RectI, val color: Int) : Op
        data class Photo(val src: RectI, val dst: RectI, val cornerRadius: Float) : Op
        data class Text(
            val text: String,
            val x: Float,
            val baseline: Float,
            val sizePx: Float,
            val color: Int,
            val align: TextAlign,
            val mono: Boolean
        ) : Op
    }

    private class RecordingSink : FrameSink {
        val ops = ArrayList<Op>()

        fun texts(): List<Op.Text> = ops.filterIsInstance<Op.Text>()

        override fun fill(rect: RectI, color: Int) {
            ops += Op.Fill(rect, color)
        }

        override fun photo(src: RectI, dst: RectI, cornerRadius: Float) {
            ops += Op.Photo(src, dst, cornerRadius)
        }

        override fun text(
            text: String,
            x: Float,
            baseline: Float,
            sizePx: Float,
            color: Int,
            align: TextAlign,
            mono: Boolean
        ) {
            ops += Op.Text(text, x, baseline, sizePx, color, align, mono)
        }
    }
}
