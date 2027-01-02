package com.nikonlink.app.camera.gallery.studio.finish

/**
 * 一个完整的「出片配方」。四层各自可序列化、可单独套用。
 *
 * 纪律：
 *  - 不要把它压成一个扁平 Map（竞品就是这么干的，结果无法分层套用）
 *  - 所有字段都要有默认值，反序列化时缺字段不能崩
 *  - 加字段可以，删字段要升 [version]
 */
data class FinishRecipe(
    val version: Int = 1,
    val color: ColorLayer = ColorLayer(),
    val layout: LayoutLayer = LayoutLayer(),
    val marks: MarksLayer = MarksLayer(),
    val export: ExportLayer = ExportLayer(),
    val meta: RecipeMeta = RecipeMeta(),
    // Versioned, optional photo-local coordinates; omitted from old recipes and preset payloads.
    val photoCrop: PhotoCrop = PhotoCrop(),
    val photoLocal: PhotoLocal = PhotoLocal(),
    val automaticMasks: List<AutoMaskCommand> = emptyList(),
    // Random, device-local enrollment generation only. Never a name, embedding or face id.
    val peopleRevision282: String? = null,
) {
    init { require(peopleRevision282==null || peopleRevision282.matches(Regex("[a-f0-9]{32}")))
        require(automaticMasks.size<=4 && automaticMasks.map{it.parameters.kind}.distinct().size==automaticMasks.size) }
    companion object {
        /** 当前引擎版本。反序列化遇到更高的版本要拒绝，不要静默降级。 */
        const val CURRENT_VERSION = 1
        fun fresh63() = FinishRecipe()
    }
}

data class RecipeMeta(
    val displayName: String = "默认配方",
    /** 稳定的配方指纹，用于成品文件名去重。只由影响像素的字段算出。 */
    val fingerprint: String = "",
    val createdAt: Long = 0L,
)

// ---------------------------------------------------------------- 色彩层

data class ColorLayer(
    val source: ColorSource = ColorSource.NONE,
    /** 仅 source == BUILTIN 时有意义 */
    val filter: BuiltinFilter = BuiltinFilter.NONE,
    /** 0f..1f，仅 BUILTIN 时有意义 */
    val filterIntensity: Float = 1f,
    /** 仅 source == NP3 时有意义 */
    val np3: Np3Ref? = null,
    /** 仅 source == CUBE 时有意义，指向 filesDir 下的缓存文件 */
    val cubePath: String? = null,
    val cubeSha256: String = "",
    val crossModel: Boolean = false,
    val adjust: Adjust = Adjust(),
    val develop: DevelopColor = DevelopColor(),
    val detail: DevelopDetail = DevelopDetail(),
    val finishing: DevelopFinish = DevelopFinish(),
    val rawDevelop: RawDevelopMode = RawDevelopMode.LINEAR,
    val portrait: PortraitLayer? = null,
    val staticBase: StaticColorBase? = null,
    val aes: AesLook? = null,
    val skinGuard: SkinProtection? = null,
    val reshape: String? = null,
)

enum class ColorSource {
    /** 不套色彩，只用三项调整 */
    NONE,

    /** 内置滤镜（6 款） */
    BUILTIN,

    /** 尼康 NP3 配方：曲线精确、参数近似 */
    NP3,

    /** .cube 3D LUT：明确是「模拟效果」 */
    CUBE,
}

enum class BuiltinFilter {
    NONE,               // 相机原色
    WARM_FILM,          // 暖调胶片
    COOL_CYAN,          // 冷调青蓝
    LOW_CONTRAST_FADE,  // 低反差褪色
    MONO_SILVER,        // 银盐黑白
    EDITORIAL_VIVID,    // 杂志浓郁
}

/** 三项调整。范围 -1f..+1f，默认 0f。 */
data class Adjust(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val basic: BasicAdjust = BasicAdjust(),
) {
    val isLegacyNeutral get() = brightness == 0f && contrast == 0f && saturation == 0f
    val isNeutral get() = isLegacyNeutral && basic.isNeutral
}

data class Np3Ref(
    val path: String,
    val sha256: String,
    val displayName: String,
    /** 该文件里是否带 257 点曲线（392 字节的纯参数版没有） */
    val hasCurve: Boolean,
)

// ---------------------------------------------------------------- 版式层

data class LayoutLayer(
    /** 已有枚举，在 camera/gallery/export/ExportStyle.kt 或 studio/FrameSpec.kt 里 */
    val formatId: String = "NONE",
    val ratio: OutputRatio = OutputRatio.ORIGINAL,
    val tone: CanvasTone = CanvasTone.LIGHT,
    val rounded: Boolean = false,
    val infoLevel: InfoLevel = InfoLevel.STANDARD,
    /** 版式私有参数，例如细节放大镜的焦点（归一化 0f..1f） */
    val privateParams: Map<String, String> = emptyMap(),
)

enum class OutputRatio { ORIGINAL, R1_1, R3_4, R4_5, R9_16 }
enum class CanvasTone { LIGHT, DARK }
enum class InfoLevel { STANDARD, WITH_LENS }

// ---------------------------------------------------------------- 标注层

/**
 * 五个标注对象各自独立。竞品做对的地方就在这里：
 * 水印是独立序列化对象，不是版式函数里的坐标常量，
 * 所以才能做到「只换水印、保留版式与滤镜」。
 *
 * 机身标志留在各版式内，由版式单独开关。
 */
data class MarksLayer(
    val signature: SignatureMark? = null,
    val watermark: WatermarkMark? = null,
    val stamp: StampMark? = null,
    /** EXIF 铭牌是否显示；密度由 [LayoutLayer.infoLevel] 控制 */
    val exifPlate: Boolean = false,
)

data class SignatureMark(
    val text: String = "",
    /** 字体标识；缺失时要回退到默认字体，不许崩 */
    val fontId: String = "default",
    val sizePercent: Float = 3f,
    val opacity: Float = 1f,
    val anchor: Anchor = Anchor.BOTTOM_RIGHT,
    val insetPercent: Float = 4f,
)

data class WatermarkMark(
    val text: String = "",
    /** 支持变量：{year} {date} {camera} {lens} {focal} {aperture} {shutter} {iso} */
    val fontId: String = "default",
    val sizePercent: Float = 4f,
    val opacity: Float = 0.6f,
    val anchor: Anchor = Anchor.BOTTOM_LEFT,
    val insetPercent: Float = 4f,
    val shadow: Boolean = true,
    /** 自由定位时使用，归一化 0f..1f；anchor == FREE 才生效 */
    val freeX: Float = 0.5f,
    val freeY: Float = 0.5f,
)

data class StampMark(
    val imageUri: String = "",
    val anchor: Anchor = Anchor.BOTTOM_RIGHT,
    val sizePercent: Float = 8f,
    val opacity: Float = 1f,
    val insetPercent: Float = 4f,
    val freeX: Float = 0.5f,
    val freeY: Float = 0.5f,
)

enum class Anchor {
    TOP_LEFT, TOP_CENTER, TOP_RIGHT,
    CENTER_LEFT, CENTER, CENTER_RIGHT,
    BOTTOM_LEFT, BOTTOM_CENTER, BOTTOM_RIGHT,
    FREE,
}

// ---------------------------------------------------------------- 导出层

enum class StillFormat129 { JPEG, PNG }

data class ExportLayer(
    val sizeMode: SizeMode = SizeMode.SOCIAL,
    val detailMode: DetailMode = DetailMode.STANDARD,
    val jpegQuality: Int = 92,
    val stripGps: Boolean = true,
    val stripSerial: Boolean = true,
    val toDownloads: Boolean = false,
    val stripCaptureMetadata: Boolean = false,
    val ultraHdr: Boolean = false,
    val hdrHighlights: Float = 0f,
    val format: StillFormat129 = StillFormat129.JPEG,
    internal val pendingOutput154:Boolean = false,
) {
    init { require(hdrHighlights.isFinite() && hdrHighlights in -100f..100f) }
}

enum class SizeMode {
    /** 长边 2560px */
    SOCIAL,

    /** 源图可用尺寸，上限 8256px，绝不放大 */
    SOURCE,
}

enum class DetailMode { STANDARD, FINE }
