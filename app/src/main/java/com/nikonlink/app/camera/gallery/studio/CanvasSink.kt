package com.nikonlink.app.camera.gallery.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface

/**
 * [FramePlan] 的绘制出口。抽成接口只为一件事：**让绘制指令可被记录**。
 *
 * 几何在 [FrameCompiler] 里已经是纯函数；剩下「有没有画对」靠这个接口在单测里录指令流
 * （纯 JVM，不需要 Robolectric / Bitmap），也方便预览档换成降采样实现。
 */
interface FrameSink {
    fun fill(rect: RectI, color: Int)
    fun photo(src: RectI, dst: RectI, cornerRadius: Float)
    fun text(
        text: String,
        x: Float,
        baseline: Float,
        sizePx: Float,
        color: Int,
        align: TextAlign,
        mono: Boolean
    )
}

/**
 * 真正画到 [Canvas] 上。
 *
 * 两处**刻意**与旧 `ExportFrame` 保持同一 API 的分支（兼容性靠它们成立）：
 * - 整张画布填色走 `drawColor`，不是 `drawRect`；
 * - 全图 1:1 且无圆角时走 `drawBitmap(bitmap, x, y, null)`，不是 `drawBitmap(bitmap, src, dst, paint)`。
 */
class AndroidFrameSink(
    private val canvas: Canvas,
    private val bitmap: Bitmap,
    private val plateTypeface: Typeface? = null,
    private val plateWidth: Float = canvas.width.toFloat(),
) : FrameSink {

    private val fillPaint = Paint()
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun fill(rect: RectI, color: Int) {
        val coversAll = rect.left <= 0 && rect.top <= 0 &&
            rect.right >= bitmap.width && rect.bottom >= bitmap.height
        if (coversAll) {
            canvas.drawColor(color)
        } else {
            fillPaint.color = color
            canvas.drawRect(
                rect.left.toFloat(),
                rect.top.toFloat(),
                rect.right.toFloat(),
                rect.bottom.toFloat(),
                fillPaint
            )
        }
    }

    override fun photo(src: RectI, dst: RectI, cornerRadius: Float) {
        val fullSrc = src.left <= 0 && src.top <= 0 &&
            src.right >= bitmap.width && src.bottom >= bitmap.height
        if (fullSrc && cornerRadius <= 0f && dst.width == bitmap.width && dst.height == bitmap.height) {
            // 与旧实现逐像素一致的 1:1 贴图（不做任何重采样）
            canvas.drawBitmap(bitmap, dst.left.toFloat(), dst.top.toFloat(), null)
            return
        }
        val srcRect = Rect(src.left, src.top, src.right, src.bottom)
        val dstRect = RectF(dst.left.toFloat(), dst.top.toFloat(), dst.right.toFloat(), dst.bottom.toFloat())
        if (cornerRadius <= 0f) {
            canvas.drawBitmap(bitmap, srcRect, dstRect, bitmapPaint)
            return
        }
        path.reset()
        path.addRoundRect(dstRect, cornerRadius, cornerRadius, Path.Direction.CW)
        val saved = canvas.save()
        canvas.clipPath(path)
        canvas.drawBitmap(bitmap, srcRect, dstRect, bitmapPaint)
        canvas.restoreToCount(saved)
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
        textPaint.typeface = if (mono) plateTypeface ?: MONO else SERIF
        textPaint.textSize = sizePx
        if (plateTypeface != null) {
            val room = when (align) {
                TextAlign.START -> canvas.width - x
                TextAlign.END -> x
                TextAlign.CENTER -> 2 * minOf(x, canvas.width - x)
            }
            val maxWidth = minOf(plateWidth, room * .96f).coerceAtLeast(1f)
            textPaint.textSize *= minOf(1f, maxWidth / textPaint.measureText(text).coerceAtLeast(1f))
        }
        textPaint.color = color
        textPaint.textAlign = when (align) {
            TextAlign.START -> Paint.Align.LEFT
            TextAlign.CENTER -> Paint.Align.CENTER
            TextAlign.END -> Paint.Align.RIGHT
        }
        canvas.drawText(text, x, baseline, textPaint)
    }

    private companion object {
        /** 系统等宽，不打包字体（旧实现的取舍，S1 沿用）。 */
        val MONO: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)

        /** 署名用系统衬线：不引入 ttf 也能有「手写感」的近似。 */
        val SERIF: Typeface = Typeface.create("serif", Typeface.NORMAL)
    }
}
