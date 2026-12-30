package com.nikonlink.app.camera.gallery.studio

import kotlin.math.max
import kotlin.math.min

/**
 * 出片版式的**槽位模型**（S1）。
 *
 * 一个版式 = [FrameSpec] 的一个实例：内边距 / 比例 / 底色 / 圆角 / 信息栏 / 署名水印，
 * 每个槽位都是独立可空对象，组合出来的观感由 [FrameCompiler] 统一折算成
 * [FramePlan]，再由 `PhotoComposer` 按层执行。
 *
 * 新增一种版式 = 在 [FramePresets] 里加一条 `FrameSpec` 字面量；绘制与几何一行都不用改。
 * 只有在需要**新机制**（比如渐变底、图案底）时才扩槽位类型。
 *
 * 本文件不允许 import `android.*`：几何必须能跑纯 JVM 单测。
 */

/** 版式标识。只用于持久化与 UI 选中态；渲染只看 [FrameSpec] 的槽位，不按 id 分派。 */
enum class FormatId(val displayName: String) {
    CLEAN_CANVAS("纯净画布"),
    NIKON_ULTRA("尼康影像"),
    NIKON_STRIP("极简铭牌"),
    PARAM_BAR("参数条"),
    CLASSIC_PRINT("经典白边"),
    POSTCARD("拍立得"),
    EDITORIAL("杂志内页"),
    DARK_FILM("暗房铭牌"),
    GALLERY("展墙"),
    CINEMA_SCOPE("宽银幕"),
    SWISS_GRID("瑞士网格"),
    SIDE_NOTES("侧栏手记"),
    MUSEUM("博物馆卡纸"),
    FILM_CARD("圆角影卡")
}

/**
 * 输出比例。[ORIGINAL] 表示跟随源图（不裁不放）；其余是目标画布宽高比。
 *
 * 宽高比是几何里唯一的「硬约束」，见 [FrameCompiler]：先按目标比例把内容框收进可用区，
 * 再决定是裁源图（[RatioFit.CROP]）还是补底色（[RatioFit.PAD]）。
 */
enum class OutputRatio(val w: Int, val h: Int) {
    ORIGINAL(0, 0),
    R1_1(1, 1),
    R4_5(4, 5),
    R5_4(5, 4),
    R3_2(3, 2),
    R2_3(2, 3),
    R16_9(16, 9),
    R239_1(239, 100),
    R3_4(3, 4),
    R9_16(9, 16);

    val isOriginal: Boolean get() = this == ORIGINAL
}

/** 比例与源图不一致时：裁掉多余画面，还是留底色（信箱/画框）。 */
enum class RatioFit { CROP, PAD }

/** 底色。当前只有纯色；渐变/模糊底等以后扩成新的子类型即可，渲染层按类型加分支。 */
sealed interface Backdrop {
    data class Solid(val color: Int) : Backdrop
}

/**
 * 配色：底色 + 两档文字色 + 分隔线色。颜色是 ARGB [Int]，不依赖 `android.graphics.Color`。
 * 明暗两套与旧版式逐值对齐（见 [FramePalette.LIGHT] / [FramePalette.DARK]）。
 */
data class FramePalette(
    val backdrop: Backdrop,
    val title: Int,
    val detail: Int,
    val separator: Int
) {
    companion object {
        /** 旧 `WHITE_BORDER`：白底 #FFFFFF / 标题 #2A2A2A / 参数 #666666。 */
        val LIGHT = FramePalette(
            backdrop = Backdrop.Solid(0xFFFFFFFF.toInt()),
            title = 0xFF2A2A2A.toInt(),
            detail = 0xFF666666.toInt(),
            separator = 0xFFDDDDDD.toInt()
        )

        /** 旧 `PARAM_BAR`：深底 #101010 / 标题 #F2F2F2 / 参数 #A8A8A8。 */
        val DARK = FramePalette(
            backdrop = Backdrop.Solid(0xFF101010.toInt()),
            title = 0xFFF2F2F2.toInt(),
            detail = 0xFFA8A8A8.toInt(),
            separator = 0xFF3A3A3A.toInt()
        )
    }
}

/** 内边距/条厚按哪条边取比例。旧版式用到了 SHORT（白边）与 HEIGHT（参数条）。 */
enum class LengthBase { SHORT, LONG, WIDTH, HEIGHT }

/** 内边距的四条边。顺序固定为左/上/右/下，与 [Edges] 的字段一致。 */
enum class EdgeSide { LEFT, TOP, RIGHT, BOTTOM }

/**
 * 下限来源。[TimesSide] 用来表达「下边距至少是侧边距的 2 倍」这类旧规则；
 * 它引用的边按**第一轮**（只算绝对值下限）的结果取值，因此只支持一层引用。
 */
sealed interface EdgeFloor {
    data object None : EdgeFloor
    data class Px(val px: Int) : EdgeFloor
    data class TimesSide(val side: EdgeSide, val factor: Float) : EdgeFloor
}

/**
 * 一条边（或一条信息栏厚度）的取值规则：`比例 × 基准边`，再夹到可读区间。
 *
 * 例：`EdgeRule(0.045f, SHORT, minPx = 12)` = 短边 4.5%，但不小于 12px。
 * 分辨率越大观感越一致，小图也不会被夹成 0——这是旧 [FrameLayoutMath] 的核心思想，照搬。
 */
data class EdgeRule(
    val fraction: Float,
    val base: LengthBase = LengthBase.SHORT,
    val minPx: Int = 0,
    val maxPx: Int = Int.MAX_VALUE,
    val floor: EdgeFloor = EdgeFloor.None
) {
    /** 按输出画布尺寸求像素值；[pxScale] 供预览档整体缩放钳位阈值（成片传 1f）。 */
    fun resolve(width: Int, height: Int, pxScale: Float = 1f, resolved: IntArray? = null): Int {
        val reference = when (base) {
            LengthBase.SHORT -> min(width, height)
            LengthBase.LONG -> max(width, height)
            LengthBase.WIDTH -> width
            LengthBase.HEIGHT -> height
        }
        var value = (reference * fraction).toInt()
        val low = (minPx * pxScale).toInt()
        val high = if (maxPx == Int.MAX_VALUE) Int.MAX_VALUE else (maxPx * pxScale).toInt()
        value = value.coerceIn(low, max(low, high))
        value = when (val f = floor) {
            EdgeFloor.None -> value
            is EdgeFloor.Px -> max(value, (f.px * pxScale).toInt())
            is EdgeFloor.TimesSide -> {
                val other = resolved?.getOrNull(f.side.ordinal) ?: 0
                max(value, (other * f.factor).toInt())
            }
        }
        return max(value, 0)
    }

    companion object {
        val ZERO = EdgeRule(0f, LengthBase.SHORT)
    }
}

/** 解算后的四条边，单位输出像素。 */
data class Edges(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun horizontal(): Int = left + right
    fun vertical(): Int = top + bottom

    companion object {
        val NONE = Edges(0, 0, 0, 0)
    }
}

/**
 * 画布内边距：四条边各一条 [EdgeRule]，互不绑定（旧实现只能整体一个值）。
 * 「白边」= 四边同一条规则；「拍立得」= 下边单独加宽。
 */
data class PaddingSpec(
    val left: EdgeRule = EdgeRule.ZERO,
    val top: EdgeRule = EdgeRule.ZERO,
    val right: EdgeRule = EdgeRule.ZERO,
    val bottom: EdgeRule = EdgeRule.ZERO
) {
    fun ruleFor(side: EdgeSide): EdgeRule = when (side) {
        EdgeSide.LEFT -> left
        EdgeSide.TOP -> top
        EdgeSide.RIGHT -> right
        EdgeSide.BOTTOM -> bottom
    }

    /** 两轮解算：先算绝对值下限，再套 [EdgeFloor.TimesSide]（引用第一轮结果）。 */
    fun resolve(width: Int, height: Int, pxScale: Float = 1f): Edges {
        val first = IntArray(EdgeSide.entries.size) { i ->
            ruleFor(EdgeSide.entries[i]).resolve(width, height, pxScale)
        }
        val second = IntArray(EdgeSide.entries.size) { i ->
            ruleFor(EdgeSide.entries[i]).resolve(width, height, pxScale, first)
        }
        return Edges(
            left = second[EdgeSide.LEFT.ordinal],
            top = second[EdgeSide.TOP.ordinal],
            right = second[EdgeSide.RIGHT.ordinal],
            bottom = second[EdgeSide.BOTTOM.ordinal]
        )
    }

    companion object {
        val NONE = PaddingSpec()

        fun all(rule: EdgeRule) = PaddingSpec(rule, rule, rule, rule)

        fun symmetric(horizontal: EdgeRule, vertical: EdgeRule) =
            PaddingSpec(horizontal, vertical, horizontal, vertical)
    }
}

/** 画面圆角：`比例 × 基准边`，再夹到画面短边的一半（超过就成椭圆了）。 */
data class CornerSpec(
    val fraction: Float,
    val base: LengthBase = LengthBase.SHORT,
    val minPx: Int = 0
) {
    fun resolve(photoWidth: Int, photoHeight: Int, pxScale: Float = 1f): Float {
        val reference = when (base) {
            LengthBase.SHORT -> min(photoWidth, photoHeight)
            LengthBase.LONG -> max(photoWidth, photoHeight)
            LengthBase.WIDTH -> photoWidth
            LengthBase.HEIGHT -> photoHeight
        }
        val raw = max((reference * fraction).toFloat(), (minPx * pxScale).toFloat())
        return raw.coerceIn(0f, min(photoWidth, photoHeight) / 2f)
    }

    companion object {
        val NONE = CornerSpec(0f)
    }
}

/** 信息栏贴哪条边。 */
enum class BarPlacement { TOP, BOTTOM, LEFT, RIGHT }

/**
 * 信息栏的「占位」方式：
 * - [Stacked]：在画面外侧挤出一条新条带（参数条、宽银幕字幕条）；
 * - [Padding]：直接占用该侧的内边距，不再额外占位（白边版式的底边文字）。
 *
 * 两条旧版式正好各占一种，所以这个分支是兼容性必需，不是设计花活。
 */
sealed interface BarBand {
    data class Stacked(val thickness: EdgeRule) : BarBand
    data object Padding : BarBand
}

/** 信息栏密度（= 默认显示几行）。字段可用 [InfoBarSpec.fields] 覆盖。 */
enum class InfoDensity { COMPACT, STANDARD, VERBOSE }

/** 信息栏字段。字符串由 [PhotoText] 提供，缺项自动跳过（与旧实现一致）。 */
enum class InfoField { TITLE, SPEC, DATE, FILENAME, LENS }

/**
 * 信息栏（EXIF 铭牌）：位置 / 占位方式 / 厚度 / 密度 / 字段 / 对齐。
 *
 * 默认值刻意与旧 `PARAM_BAR` 对齐；白边版式只需改 [band] 与字号档。
 */
data class InfoBarSpec(
    val placement: BarPlacement = BarPlacement.BOTTOM,
    val band: BarBand = BarBand.Stacked(EdgeRule(0.10f, LengthBase.HEIGHT, minPx = 72, maxPx = 280)),
    val density: InfoDensity = InfoDensity.STANDARD,
    /** 非空则覆盖 [density] 的默认字段（顺序即行序）。 */
    val fields: List<InfoField> = emptyList(),
    val align: TextAlign = TextAlign.START,
    /** 第二行起的对齐；null = 与 [align] 同。杂志版式用它做「左标题 / 右参数」。 */
    val detailAlign: TextAlign? = null,
    /** 文字距条带起点的比例（旧参数条是 4% 条长）。 */
    val inset: Float = 0.04f,
    /** 字号 = 条厚 × 该比例，再夹到 [textMinPx]..[textMaxPx]。 */
    val textScale: Float = 0.26f,
    val textMinPx: Int = 16,
    val textMaxPx: Int = 44,
    /** 第二行起字号 = 首行 × 该比例。 */
    val secondaryScale: Float = 0.82f,
    /** 行距 = 首行字号 × 该比例。 */
    val lineSpacing: Float = 1.30f,
    /** 在条带内侧画一条分隔线（暗房铭牌 / 瑞士网格用）。 */
    val separator: Boolean = false,
    val sideNotes: Boolean = false,
)

/** 九宫格锚点（署名/水印用）。 */
enum class Anchor { TOP_LEFT, TOP_CENTER, TOP_RIGHT, MIDDLE_LEFT, CENTER, MIDDLE_RIGHT, BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT }

/**
 * 一个可独立开关的文字标记（署名 / 浮层水印）。
 *
 * 与信息栏完全解耦：可以只要版式不要水印，也可以只换水印不动版式
 * （竞品的 `ps_preset_scope_watermark` 就是靠这种独立性做到的）。
 */
data class TextMarkSpec(
    val text: String,
    val anchor: Anchor = Anchor.BOTTOM_RIGHT,
    /** 字号 = 输出短边 × 该比例。 */
    val sizePct: Float = 0.030f,
    val opacity: Int = 100,
    /** 距锚点边的比例（相对输出短边）。 */
    val insetPct: Float = 0.025f,
    val mono: Boolean = false,
    /** 底边锚点遇到底部信息栏时自动让位到条带之上。 */
    val avoidInfoBar: Boolean = true
) {
    val enabled: Boolean get() = text.isNotBlank()
}

/**
 * 标注层：每个子对象独立可空、独立开关。
 *
 * 刻意**没有**「官方印记」这一项：方案里留了位，但任何厂商商标都不能由我们内置，
 * 要做也只能在用户提供素材时作为 [TextMarkSpec] 的图片版（`ImageMark`）另行评估。
 */
data class MarksSpec(
    val signature: TextMarkSpec? = null,
    val watermark: TextMarkSpec? = null
)

/** 版式文本内容（纯数据；由 EXIF 摘要映射而来，渲染层不碰 EXIF）。 */
data class PhotoText(
    val title: String = "N-Link",
    val detail: String = "",
    val date: String = "",
    val filename: String = "",
    val lens: String = ""
) {
    fun forField(field: InfoField): String = when (field) {
        InfoField.TITLE -> title
        InfoField.SPEC -> detail
        InfoField.DATE -> date
        InfoField.FILENAME -> filename
        InfoField.LENS -> lens
    }
}

/**
 * 一个版式的完整描述。字段全部有默认值，所以「纯净画布」= `FrameSpec()`。
 *
 * 组合示例（不新增任何代码）：
 * - 白边 + 右侧栏：`FramePresets.of(CLASSIC_PRINT).copy(info = InfoBarSpec(placement = RIGHT, band = Stacked(...)))`
 * - 圆角 + 拍立得 + 水印：`FramePresets.of(POSTCARD).copy(corner = CornerSpec(0.02f), marks = MarksSpec(watermark = ...))`
 */
data class FrameSpec(
    val ratio: OutputRatio = OutputRatio.ORIGINAL,
    val ratioFit: RatioFit = RatioFit.CROP,
    val palette: FramePalette = FramePalette.LIGHT,
    val padding: PaddingSpec = PaddingSpec.NONE,
    val corner: CornerSpec? = null,
    val info: InfoBarSpec? = null,
    val marks: MarksSpec = MarksSpec()
) {
    val hasBottomBar: Boolean get() = info?.placement == BarPlacement.BOTTOM
    val supportedRatios: Set<OutputRatio>
        get() = if (ratio == OutputRatio.R239_1) setOf(OutputRatio.ORIGINAL, ratio) else OutputRatio.entries.toSet()
}
