package com.nikonlink.app.camera.gallery.export

import android.graphics.Bitmap
import androidx.exifinterface.media.ExifInterface
import com.nikonlink.app.camera.gallery.studio.FrameCompiler
import com.nikonlink.app.camera.gallery.studio.FrameSpec
import com.nikonlink.app.camera.gallery.studio.PhotoComposer
import com.nikonlink.app.camera.gallery.studio.PhotoText
import java.io.File
import java.util.Locale

/**
 * 自产版式合成（PRD FR-50/51）：只画参数条 / 白边，不内置任何第三方模板、字体或商标。
 *
 * S1 起绘制改为 `camera/gallery/studio` 的槽位引擎：`FrameCompiler` 出纯数据图纸，
 * `PhotoComposer` 逐层执行。本对象只保留「旧枚举 → 槽位模型」的入口与 EXIF 摘要，
 * 旧三个版式的几何由 `studio.FramePresets` 逐值重建，`LegacyCompatTest` 钉住不变。
 *
 * - 字体用系统等宽（MONOSPACE），不打包字体文件，避开授权问题；
 * - 只读 EXIF 的机型/镜头/曝光参数，不读 GPS、不写回 EXIF；
 * - 返回新 Bitmap，不回收源图（调用方决定生命周期）。
 */
object ExportFrame {

    data class ExifSummary(
        val camera: String?,
        val lens: String?,
        val focal: String?,
        val aperture: String?,
        val shutter: String?,
        val iso: String?
    ) {
        val titleLine: String
            get() = listOfNotNull(clean(camera), clean(lens))
                .distinct()
                .joinToString("  ")
                .ifBlank { "N-Link" }

        val specLine: String
            get() = listOfNotNull(clean(focal), clean(aperture), clean(shutter), clean(iso)?.let { "ISO$it" })
                .joinToString("  ")
    }

    fun readExif(file: File): ExifSummary = runCatching {
        readExif(ExifInterface(file.absolutePath))
    }.getOrElse {
        ExifSummary(null, null, null, null, null, null)
    }

    fun readExif(e: ExifInterface): ExifSummary =
        ExifSummary(
            camera = clean(e.getAttribute(ExifInterface.TAG_MODEL)),
            lens = clean(e.getAttribute(ExifInterface.TAG_LENS_MODEL)),
            focal = focalText(e.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)),
            aperture = apertureText(e.getAttribute(ExifInterface.TAG_F_NUMBER)),
            shutter = clean(e.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)),
            iso = clean(e.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY))
        )
    /** [style] 为 NONE 时直接返回源图，不复制、不绘制。 */
    fun apply(src: Bitmap, style: ExportStyle, exif: ExifSummary): Bitmap {
        if (style == ExportStyle.NONE) return src
        return apply(src, style.toFrameSpec(), exif.toPhotoText())
    }

    /** 槽位模型入口：版式来自 `FramePresets`，也可由调用方按需 `.copy(...)` 组合。 */
    fun apply(src: Bitmap, spec: FrameSpec, text: PhotoText): Bitmap {
        val plan = FrameCompiler.compile(spec, src.width, src.height, text)
        return PhotoComposer.render(plan, src)
    }

    private fun rational(raw: String?): Double? {
        val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching {
            if (s.contains('/')) {
                val parts = s.split('/')
                parts[0].trim().toDouble() / parts[1].trim().toDouble()
            } else {
                s.toDouble()
            }
        }.getOrNull()
    }

    private fun focalText(raw: String?): String? {
        val v = rational(raw) ?: return null
        return if (v % 1.0 < 0.05) {
            String.format(Locale.US, "%.0fmm", v)
        } else {
            String.format(Locale.US, "%.1fmm", v)
        }
    }

    private fun apertureText(raw: String?): String? {
        val v = rational(raw) ?: return null
        val s = String.format(Locale.US, "%.1f", v).removeSuffix(".0")
        return "f/$s"
    }
}

/** 文件级函数：嵌套的 [ExportFrame.ExifSummary] 也要用，放在 object 内它访问不到。 */
private fun clean(raw: String?): String? {
    val s = raw?.trim().orEmpty()
    return s.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
}
