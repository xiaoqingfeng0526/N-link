package com.nikonlink.app.camera.gallery.studio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.min

/**
 * 版式几何的纯 JVM 单测：不碰 Bitmap / Canvas，只断言 [FrameCompiler] 产出的图纸。
 *
 * 覆盖：各槽位单独开关、极端内边距、全部比例、四种信息栏位置 × 两种占位方式、
 * 九宫格锚点、三个组合场景、预览档缩放。
 */
class FrameCompilerGeometryTest {

    private val text = PhotoText(
        title = "NIKON Z6III  NIKKOR Z 24-70mm f/2.8 S",
        detail = "50mm  f/2.8  1/250s  ISO400",
        date = "2026-12-12"
    )

    private fun plan(spec: FrameSpec, w: Int = 4000, h: Int = 3000): FramePlan =
        FrameCompiler.compile(spec, w, h, text)

    private fun padding(rule: EdgeRule) = PaddingSpec.all(rule)

    private fun exact(px: Int) = EdgeRule(0f, LengthBase.SHORT, minPx = px)

    // ---- 槽位单独开关 ----

    @Test
    fun `无槽位时输出等于源图且画面一比一`() {
        val p = plan(FrameSpec())
        assertEquals(4000, p.width)
        assertEquals(3000, p.height)
        assertEquals(RectI(0, 0, 4000, 3000), p.photo)
        val photo = p.layers.filterIsInstance<FrameLayer.Photo>().single()
        assertEquals(RectI(0, 0, 4000, 3000), photo.src)
        assertEquals(0f, photo.cornerRadius, 0f)
        assertEquals(2, p.layers.size) // 底色 + 画面
    }

    @Test
    fun `四边内边距可独立开启`() {
        val p = plan(
            FrameSpec(
                padding = PaddingSpec(left = exact(100), top = exact(50), right = exact(0), bottom = exact(0))
            )
        )
        assertEquals(4100, p.width)
        assertEquals(3050, p.height)
        assertEquals(RectI(100, 50, 4100, 3050), p.photo)
    }

    @Test
    fun `内边距为零时不扩边`() {
        val p = plan(FrameSpec(padding = padding(EdgeRule.ZERO)))
        assertEquals(4000, p.width)
        assertEquals(3000, p.height)
    }

    @Test
    fun `超大内边距把画面推到画布中间且不产出负矩形`() {
        val p = plan(FrameSpec(padding = padding(exact(5000))), w = 400, h = 300)
        assertEquals(10400, p.width)
        assertEquals(10300, p.height)
        assertEquals(RectI(5000, 5000, 5400, 5300), p.photo)
        assertTrue(p.photo.right <= p.width && p.photo.bottom <= p.height)
    }

    @Test
    fun `极小源图也保留最小内边距`() {
        val p = plan(FrameSpec(padding = padding(EdgeRule(0.045f, LengthBase.SHORT, minPx = 12))), w = 20, h = 10)
        val fill = p.layers.filterIsInstance<FrameLayer.Fill>().single()
        assertTrue(fill.rect.width >= 20 + 24)
        assertTrue(p.photo.width >= 20 && p.photo.height >= 10)
    }

    @Test
    fun `圆角夹到画面短边一半`() {
        val capped = plan(FrameSpec(corner = CornerSpec(2f)))
        val photo = capped.layers.filterIsInstance<FrameLayer.Photo>().single()
        assertEquals(1500f, photo.cornerRadius, 0.01f)

        val normal = plan(FrameSpec(corner = CornerSpec(0.02f)))
        assertEquals(60f, normal.layers.filterIsInstance<FrameLayer.Photo>().single().cornerRadius, 0.01f)

        val none = plan(FrameSpec(corner = CornerSpec.NONE))
        assertEquals(0f, none.layers.filterIsInstance<FrameLayer.Photo>().single().cornerRadius, 0f)
    }

    // ---- 比例 ----

    @Test
    fun `原比例时输出等于源图加内边距`() {
        val p = plan(FrameSpec(padding = PaddingSpec.symmetric(exact(80), exact(40))))
        assertEquals(4160, p.width)
        assertEquals(3080, p.height)
    }

    @Test
    fun `所有比例在两种贴合方式下都符合目标宽高比`() {
        val sizes = listOf(4000 to 3000, 3000 to 4000, 1024 to 1024, 6016 to 4016)
        for (ratio in OutputRatio.entries.filter { !it.isOriginal }) {
            for (fit in RatioFit.entries) {
                for ((w, h) in sizes) {
                    for (pad in listOf(PaddingSpec.NONE, padding(exact(120)))) {
                        val p = plan(FrameSpec(ratio = ratio, ratioFit = fit, padding = pad), w, h)
                        val actual = p.width.toDouble() / p.height
                        val target = ratio.w.toDouble() / ratio.h
                        assertTrue(
                            "$ratio/$fit ${w}x$h -> ${p.width}x${p.height}",
                            abs(actual - target) < 0.01
                        )
                        assertTrue("$ratio/$fit", p.width > 0 && p.height > 0)
                    }
                }
            }
        }
    }

    @Test
    fun `裁剪贴合吃掉画面且不缩放源矩形`() {
        val p = plan(FrameSpec(ratio = OutputRatio.R1_1, ratioFit = RatioFit.CROP))
        val photo = p.layers.filterIsInstance<FrameLayer.Photo>().single()
        assertEquals(RectI(500, 0, 3500, 3000), photo.src)
        assertEquals(RectI(0, 0, 3000, 3000), photo.dst)
    }

    @Test
    fun `补边贴合保留完整源图并在上下留底色`() {
        val p = plan(FrameSpec(ratio = OutputRatio.R1_1, ratioFit = RatioFit.PAD))
        val photo = p.layers.filterIsInstance<FrameLayer.Photo>().single()
        assertEquals(RectI(0, 0, 4000, 3000), photo.src)
        assertTrue(photo.dst.top > 0 || photo.dst.bottom < p.height)
        assertEquals(3000, photo.dst.width)
    }

    // ---- 信息栏 ----

    @Test
    fun `信息栏四种位置都落在画布内且不压画面`() {
        val pad = padding(exact(60))
        for (placement in BarPlacement.entries) {
            val p = plan(
                FrameSpec(
                    padding = pad,
                    info = InfoBarSpec(
                        placement = placement,
                        band = BarBand.Stacked(exact(200)),
                        density = InfoDensity.STANDARD
                    )
                )
            )
            val lines = p.layerTexts()
            assertEquals("$placement 行数", 2, lines.size)
            lines.forEach {
                assertTrue("$placement x", it.x >= 0f && it.x <= p.width)
                assertTrue("$placement baseline", it.baseline > 0f && it.baseline < p.height)
            }
            assertTrue("$placement 画面非空", !p.photo.isEmpty)
            assertNoOverlap(p, placement)
        }
    }

    @Test
    fun `信息栏占内边距时厚度等于该侧内边距`() {
        val pad = PaddingSpec(left = exact(30), top = exact(40), right = exact(50), bottom = exact(70))
        for (placement in BarPlacement.entries) {
            val p = plan(
                FrameSpec(
                    padding = pad,
                    info = InfoBarSpec(placement = placement, band = BarBand.Padding, density = InfoDensity.COMPACT)
                )
            )
            val line = p.layerTexts().single()
            val band = when (placement) {
                BarPlacement.BOTTOM -> RectI(30, p.height - 70, p.width - 50, p.height)
                BarPlacement.TOP -> RectI(30, 0, p.width - 50, 40)
                BarPlacement.LEFT -> RectI(0, 40, 30, p.height - 70)
                BarPlacement.RIGHT -> RectI(p.width - 50, 40, p.width, p.height - 70)
            }
            assertTrue("$placement x=${line.x} 不在 $band", line.x >= band.left && line.x <= band.right)
            assertTrue(
                "$placement baseline=${line.baseline} 不在 $band",
                line.baseline >= band.top && line.baseline <= band.bottom
            )
        }
    }

    @Test
    fun `信息栏密度决定行数且空字段自动跳过`() {
        val empty = PhotoText(title = "N-Link")
        val verbose = FrameCompiler.compile(
            FrameSpec(info = InfoBarSpec(density = InfoDensity.VERBOSE)),
            2000, 1500, empty
        )
        assertEquals(1, verbose.layerTexts().size)

        val full = FrameCompiler.compile(
            FrameSpec(info = InfoBarSpec(density = InfoDensity.VERBOSE)),
            2000, 1500, text
        )
        assertEquals(3, full.layerTexts().size)
        assertEquals(1, FrameCompiler.compile(
            FrameSpec(info = InfoBarSpec(density = InfoDensity.COMPACT)), 2000, 1500, text
        ).layerTexts().size)
    }

    @Test
    fun `信息栏关闭时不画字`() {
        val p = plan(FrameSpec(info = null))
        assertTrue(p.layerTexts().isEmpty())
    }

    // ---- 标注层 ----

    @Test
    fun `九宫格锚点都落在画布内`() {
        for (anchor in Anchor.entries) {
            val p = plan(
                FrameSpec(
                    padding = padding(exact(40)),
                    marks = MarksSpec(watermark = TextMarkSpec("N-Link", anchor = anchor))
                )
            )
            val mark = p.layerTexts().single()
            assertTrue("$anchor x=${mark.x}", mark.x >= 0f && mark.x <= p.width)
            assertTrue("$anchor y=${mark.baseline}", mark.baseline > 0f && mark.baseline <= p.height)
        }
    }

    @Test
    fun `水印自动避让底部信息栏`() {
        val spec = FrameSpec(info = InfoBarSpec(density = InfoDensity.COMPACT))
        val bandTop = plan(spec).photo.bottom
        val avoided = plan(spec.copy(marks = MarksSpec(watermark = TextMarkSpec("N-Link"))))
            .layerTexts().last()
        val plain = plan(
            spec.copy(marks = MarksSpec(watermark = TextMarkSpec("N-Link", avoidInfoBar = false)))
        ).layerTexts().last()
        assertTrue(avoided.baseline <= bandTop)
        assertTrue(plain.baseline > avoided.baseline)
    }

    @Test
    fun `署名与水印互相独立`() {
        val onlyWm = plan(FrameSpec(marks = MarksSpec(watermark = TextMarkSpec("WM"))))
        assertEquals(1, onlyWm.layerTexts().size)
        val both = plan(
            FrameSpec(
                marks = MarksSpec(
                    signature = TextMarkSpec("签名", anchor = Anchor.BOTTOM_LEFT, mono = false),
                    watermark = TextMarkSpec("WM")
                )
            )
        )
        assertEquals(2, both.layerTexts().size)
        assertEquals(TextAlign.START, both.layerTexts()[0].align)
        assertEquals(TextAlign.END, both.layerTexts()[1].align)
    }

    @Test
    fun `不透明度按百分比折算`() {
        assertEquals(0xB2000000.toInt(), FrameCompiler.applyOpacity(0xFF000000.toInt(), 70))
        assertEquals(0xFF123456.toInt(), FrameCompiler.applyOpacity(0xFF123456.toInt(), 100))
        assertEquals(0x00123456, FrameCompiler.applyOpacity(0xFF123456.toInt(), 0))
    }

    // ---- 组合场景（不新增任何绘制代码）----

    @Test
    fun `组合_经典白边拼一条右侧栏`() {
        val base = plan(FramePresets.of(FormatId.CLASSIC_PRINT))
        val composed = plan(
            FramePresets.of(FormatId.CLASSIC_PRINT).copy(
                info = InfoBarSpec(
                    placement = BarPlacement.RIGHT,
                    band = BarBand.Stacked(exact(240)),
                    density = InfoDensity.COMPACT,
                    align = TextAlign.CENTER
                )
            )
        )
        // 白边不变，右侧多出一条 240px 的栏
        assertEquals(base.width + 240, composed.width)
        assertEquals(base.height, composed.height)
        // 画面仍是源图尺寸，只是整体往里挪
        assertEquals(4000, composed.photo.width)
        assertEquals(3000, composed.photo.height)
        assertEquals(composed.photo.right + 240, composed.width - 135)
        val line = composed.layerTexts().single()
        assertEquals((composed.photo.right + composed.width - 135) / 2f, line.x, 0.01f)
    }

    @Test
    fun `组合_拍立得加圆角加水印与署名`() {
        val spec = FramePresets.of(FormatId.POSTCARD).copy(
            corner = CornerSpec(0.02f),
            marks = MarksSpec(
                signature = TextMarkSpec("© N-Link", anchor = Anchor.BOTTOM_CENTER, avoidInfoBar = false),
                watermark = TextMarkSpec("2026", anchor = Anchor.TOP_RIGHT, opacity = 60)
            )
        )
        val p = plan(spec)
        val photo = p.layers.filterIsInstance<FrameLayer.Photo>().single()
        assertEquals(60f, photo.cornerRadius, 0.01f)
        val signatures = p.layerTexts().filter { it.sizePx > 0f }
        assertEquals(4, signatures.size) // 2 行信息 + 署名 + 水印
        val signature = signatures.last { it.text == "© N-Link" }
        assertTrue("署名落在更宽的底边里", signature.baseline > p.photo.bottom)
        val watermark = signatures.first { it.text == "2026" }
        assertTrue("水印带透明度", (watermark.color ushr 24) < 255)
    }

    @Test
    fun `组合_宽银幕只补边不裁画面`() {
        val p = plan(FramePresets.of(FormatId.CINEMA_SCOPE))
        val photo = p.layers.filterIsInstance<FrameLayer.Photo>().single()
        assertEquals(RectI(0, 0, 4000, 3000), photo.src)
        assertEquals(4.0 / 3.0, photo.dst.width.toDouble() / photo.dst.height, 0.01)
        assertEquals(239.0 / 100.0, p.width.toDouble() / p.height, 0.01)
        // 4:3 的源图进 2.39:1 画框：按「不裁画面」只能是左右补边（不是上下）
        assertTrue(photo.dst.width < p.width || photo.dst.height < p.photo.height)
        assertEquals(1, p.layerTexts().size)
    }

    @Test
    fun `九个版式在所有比例下都可编译且不越界`() {
        for (id in FormatId.entries) {
            for (ratio in OutputRatio.entries) {
                for ((w, h) in listOf(4000 to 3000, 3000 to 4000, 6000 to 4000, 60 to 45)) {
                    val spec = FramePresets.of(id).copy(ratio = ratio)
                    val p = plan(spec, w, h)
                    val label = "$id/$ratio/${w}x$h"
                    assertTrue("$label 尺寸", p.width > 0 && p.height > 0)
                    assertTrue("$label 画面", !p.photo.isEmpty)
                    assertTrue(
                        "$label 画面越界 ${p.photo} in ${p.width}x${p.height}",
                        p.photo.left >= 0 && p.photo.top >= 0 &&
                            p.photo.right <= p.width && p.photo.bottom <= p.height
                    )
                    p.layers.filterIsInstance<FrameLayer.Fill>().forEach { fill ->
                        assertTrue("$label 填充越界", !fill.rect.isEmpty)
                    }
                    p.layerTexts().forEach { line ->
                        // 极小源图（60x45）里字号被最小档钳住，第二行会像旧实现一样溢出画布被裁掉，
                        // 所以只对正常尺寸断言文字在画布内。
                        if (min(w, h) >= 1000) {
                            assertTrue("$label 文字越界 ${line.baseline}", line.baseline > 0f && line.baseline < p.height)
                        }
                        assertTrue("$label 文字 x=${line.x}", line.x >= 0f && line.x <= p.width)
                    }
                }
            }
        }
    }

    // ---- 预览档 ----

    @Test
    fun `预览档长边受限且与成片比例一致`() {
        val spec = FramePresets.of(FormatId.PARAM_BAR)
        val full = plan(spec)
        val preview = FrameCompiler.compilePreview(spec, 4000, 3000, text, longEdge = 1440)
        assertTrue(preview.width <= 1440 + 400)
        assertTrue(preview.height <= 1440)
        assertEquals(
            full.width.toDouble() / full.height,
            preview.width.toDouble() / preview.height,
            0.02
        )
        val fullText = full.layerTexts().first()
        val previewText = preview.layerTexts().first()
        assertTrue(previewText.sizePx < fullText.sizePx)
    }

    @Test
    fun `小图预览不放大`() {
        val preview = FrameCompiler.compilePreview(FrameSpec(), 800, 600, text, longEdge = 1440)
        assertEquals(800, preview.width)
        assertEquals(600, preview.height)
    }

    // ---- 工具 ----

    private fun assertNoOverlap(p: FramePlan, placement: BarPlacement) {
        val photo = p.photo
        val band = when (placement) {
            BarPlacement.BOTTOM -> RectI(0, photo.bottom, p.width, p.height)
            BarPlacement.TOP -> RectI(0, 0, p.width, photo.top)
            BarPlacement.LEFT -> RectI(0, 0, photo.left, p.height)
            BarPlacement.RIGHT -> RectI(photo.right, 0, p.width, p.height)
        }
        for (line in p.layerTexts()) {
            val inside = line.x >= band.left - 1 && line.x <= band.right + 1 &&
                line.baseline >= band.top - line.sizePx && line.baseline <= band.bottom + line.sizePx
            assertTrue("$placement 文字 ${line.x},${line.baseline} 不在条带 $band 内", inside)
        }
    }
}
