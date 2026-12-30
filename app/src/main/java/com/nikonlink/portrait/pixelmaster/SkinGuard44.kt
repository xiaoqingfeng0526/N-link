package com.nikonlink.portrait.pixelmaster

import com.nikonlink.portrait.api.CancelSignal
import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.MappedRgb8
import com.nikonlink.portrait.api.RectPx
import com.nikonlink.portrait.api.Selection
import com.nikonlink.portrait.api.Target
import org.nlink.portrait.Faces
import java.util.BitSet
import kotlin.math.min
import kotlin.math.roundToInt

/** Clip a veto to a mapped strip. Even partial coverage by the other face
 * counts. Use exact half-open edges, including for downscaled crops. */
internal fun RectPx.vetoInBand(strip: RectPx, w: Int, h: Int): RectPx? {
    val x0 = maxOf(left, strip.left) - strip.left
    val y0 = maxOf(top, strip.top) - strip.top
    val x1 = minOf(right, strip.right) - strip.left
    val y1 = minOf(bottom, strip.bottom) - strip.top
    if (x0 >= x1 || y0 >= y1) return null
    val l = (x0.toLong() * w / strip.width).toInt()
    val t = (y0.toLong() * h / strip.height).toInt()
    val r = ((x1 * w + strip.width - 1) / strip.width).toInt()
    val b = ((y1 * h + strip.height - 1) / strip.height).toInt()
    return RectPx(l, t, r-l, b-t)
}

/**
 * Facial protection for an SDR sRGB grade. Both images must already have the same portrait
 * corrections and geometry. Capture while the detection owner is alive. Only the matte,
 * row bounds, excluded boxes and immutable selection survive. Never publish a partially canceled strip.
 */
internal class SkinGuard44 private constructor(
    private val identity: Owner,
    private val width: Int,
    private val height: Int,
    private val matte: ByteArray,
    private val excluded: Array<RectPx>
) {
    enum class Mode { CHROMA, RESTORE }

    /** A new source, geometry, model generation or per-photo selection invalidates this field. */
    data class Owner(
        val frame: FrameKey,
        val modelGeneration: Long,
        val selection: Selection,
        val selectedSource: String = ""
    ) {
        init {
            require(modelGeneration >= 0)
            if (selection.strategy == Target.SELECTED_THIS_IMAGE) {
                require(selectedSource == frame.sourceSha256 && selection.faceIds.isNotEmpty())
            } else require(selectedSource.isEmpty())
        }
    }

    /** Face bounds use the original frame. The alpha rectangle is in the detector image. */
    data class Skin(val face: Face, val roi: RectPx, val alpha: ByteArray)

    /** Straight ARGB, offset and rowStride are in pixels. Destination alpha is preserved. */
    class Packed(
        val data: IntArray, val width: Int, val height: Int, val sourceRect: RectPx,
        val rowStride: Int = width, val offset: Int = 0
    ) {
        init {
            require(width > 0 && height > 0 && rowStride >= width && offset >= 0)
            require(offset.toLong() + (height - 1L) * rowStride + width <= data.size)
        }
    }

    private val left = IntArray(height) { width }
    private val right = IntArray(height)
    val retainedArrayBytes get() = matte.size + 8L * height + 8L * excluded.size

    companion object {
        /** Pass all accepted faces from Faces.detect, before filtering PixelMaster targets. */
        fun fromRegions(
            owner: Owner, width: Int, height: Int, regions: List<Faces.Region>,
            completeCatalog: Boolean, cancel: CancelSignal, occlusion: BitSet? = null
        ): SkinGuard44 {
            require(completeCatalog) { "肤色保护需要完整的人脸目录" }
            require(width in 1..2048 && height in 1..2048 && regions.size <= 16)
            checkStop(cancel)
            val catalog = PixelMasterEngine.catalog24(owner.frame, width, height, regions)
            val skins = regions.mapIndexed { i, r ->
                val box = r.rect
                Skin(catalog[i], RectPx(box.left, box.top, box.width(), box.height()), r.alpha)
            }
            return capture(owner, width, height, skins, cancel, occlusion)
        }

        fun capture(
            owner: Owner, width: Int, height: Int, allFaces: List<Skin>, cancel: CancelSignal, occlusion: BitSet? = null
        ): SkinGuard44 {
            require(width in 1..2048 && height in 1..2048 && allFaces.size <= 16)
            checkStop(cancel)
            val selection = owner.selection.copy(faceIds = owner.selection.faceIds.toList())
            val frozen = owner.copy(selection = selection)
            val bounds = RectPx(0, 0, width, height)
            val catalog = HashSet<Int>()
            for (s in allFaces) {
                require(s.face.id >= 0 && catalog.add(s.face.id) && s.face.confidence in 0f..1f)
                require(owner.frame.bounds.contains(s.face.bounds) && bounds.contains(s.roi))
                require(s.alpha.size == s.roi.width * s.roi.height)
            }
            val chosen = when (selection.strategy) {
                Target.ALL_RELIABLE -> catalog
                Target.MAIN_FACE -> allFaces.maxByOrNull {
                    it.face.bounds.width.toLong() * it.face.bounds.height
                }?.let { setOf(it.face.id) } ?: emptySet()
                Target.SELECTED_THIS_IMAGE -> {
                    require(catalog.containsAll(selection.faceIds)) { "可用人脸已变化，请重新选择" }
                    selection.faceIds.toSet()
                }
            }
            val result = ByteArray(width * height)
            // A missed beard, eye or occluder in another person's matte is not free skin.
            // Exclude the whole unselected detector crop, including holes in its confidence.
            for (pass in 0..1) for (region in allFaces) {
                val picked = region.face.id in chosen
                if (picked != (pass == 0)) continue
                val rect = region.roi
                for (y in 0 until rect.height) {
                    checkStop(cancel)
                    val offset = (rect.top + y) * width + rect.left
                    for (x in 0 until rect.width) {
                        val a = region.alpha[y * rect.width + x].toInt() and 255
                        val i = offset + x
                        if (!picked) result[i] = 0
                        else if (a > (result[i].toInt() and 255) && occlusion?.get(i) != true)
                            result[i] = a.toByte()
                    }
                }
            }
            val excluded = allFaces.filterNot { it.face.id in chosen }.map { it.roi }
                .sortedBy { it.left }.toTypedArray()
            val field = SkinGuard44(frozen, width, height, result, excluded)
            for (y in 0 until height) {
                checkStop(cancel)
                val at = y * width
                var x = 0
                while (x < width && result[at + x].toInt() == 0) x++
                field.left[y] = x
                if (x == width) continue
                x = width
                while (result[at + x - 1].toInt() == 0) x--
                field.right[y] = x
            }
            checkStop(cancel)
            return field
        }

        /** Suppress thin dark hair and beard lines inside semantic skin. Opposing samples
         * must both be lighter, so a gradual backlight or a dark complexion is not a veto.
         * Read complete proxy rows once per face, never render-strip neighbors. */
        internal fun occlusions(
            width: Int, height: Int, areas: List<RectPx>, cancel: CancelSignal,
            readRow: (Int, Int, IntArray) -> Unit
        ): BitSet {
            require(width in 1..2048 && height in 1..2048)
            val veto = BitSet()
            for (box in areas) {
                checkStop(cancel)
                require(RectPx(0, 0, width, height).contains(box))
                val radius = (min(box.width, box.height) / 80).coerceIn(1, 5)
                val diameter = 2 * radius + 1
                if (min(box.width, box.height) < diameter) continue
                val rows = Array(diameter) { IntArray(box.width) }
                for (y in 0 until box.height) {
                    checkStop(cancel)
                    val next = rows[y % diameter]
                    readRow(box.left, box.top + y, next)
                    for (x in next.indices) {
                        val c = next[x]
                        next[x] = ((c ushr 16 and 255) + 2 * (c ushr 8 and 255) + (c and 255)) / 4
                    }
                    if (y < 2 * radius) continue
                    val prior = rows[(y + 1) % diameter]
                    val row = rows[(y - radius) % diameter]
                    val index = (box.top + y - radius) * width + box.left
                    for (x in radius until box.width - radius) {
                        val limit = row[x] + 32
                        if ((row[x-radius] > limit && row[x+radius] > limit) ||
                            (prior[x] > limit && next[x] > limit) ||
                            (prior[x-radius] > limit && next[x+radius] > limit) ||
                            (prior[x+radius] > limit && next[x-radius] > limit)) veto.set(index+x)
                    }
                }
            }
            checkStop(cancel)
            return veto
        }

        private fun checkStop(cancel: CancelSignal) {
            if (cancel.isCanceled() || Thread.currentThread().isInterrupted)
                throw InterruptedException("skin protection canceled")
        }

        private fun luma(r: Int, g: Int, b: Int) = (13933 * r + 46871 * g + 4732 * b) / 65536f
        private fun room(y: Float, c: Float) = when {
            c > 0f -> (255f - y) / c
            c < 0f -> -y / c
            else -> 1f
        }

        private fun channel(from: Int, target: Float, amount: Float) =
            (from + (target - from) * amount).roundToInt().coerceIn(0, 255)

        private fun blend(before: Int, after: Int, mode: Mode, amount: Float): Int {
            val r = before ushr 16 and 255
            val g = before ushr 8 and 255
            val b = before and 255
            val dr = after ushr 16 and 255
            val dg = after ushr 8 and 255
            val db = after and 255
            var tr = r.toFloat()
            var tg = g.toFloat()
            var tb = b.toFloat()
            if (mode == Mode.CHROMA) {
                val original = luma(r, g, b)
                val target = luma(dr, dg, db)
                val cr = r - original
                val cg = g - original
                val cb = b - original
                // Preserve graded Y' and shrink chroma uniformly only if a channel would clip.
                val gain = min(1f, min(room(target, cr), min(room(target, cg), room(target, cb))))
                tr = target + cr * gain
                tg = target + cg * gain
                tb = target + cb * gain
            }
            return (after and 0xff000000.toInt()) or (channel(dr, tr, amount) shl 16) or
                (channel(dg, tg, amount) shl 8) or channel(db, tb, amount)
        }

        private fun rgb(p: ByteArray, i: Int) = ((p[i].toInt() and 255) shl 16) or
            ((p[i + 1].toInt() and 255) shl 8) or (p[i + 2].toInt() and 255)
    }

    /** Counts supported pixels, including those unchanged by rounding. */
    fun apply(
        owner: Owner, before: MappedRgb8, graded: MappedRgb8, mode: Mode, strength: Float, cancel: CancelSignal
    ): Int {
        val src = before.pixels
        val dst = graded.pixels
        require(before.sourceRect == graded.sourceRect && src.data !== dst.data)
        require(src.width == dst.width && src.height == dst.height)
        return visit(owner, graded.sourceRect, dst.width, dst.height, strength, cancel) { x, y, amount ->
            val i = src.offset + y * src.rowStride + x * 3
            val j = dst.offset + y * dst.rowStride + x * 3
            val color = blend(rgb(src.data, i), rgb(dst.data, j), mode, amount)
            dst.data[j] = (color ushr 16).toByte()
            dst.data[j + 1] = (color ushr 8).toByte()
            dst.data[j + 2] = color.toByte()
        }
    }

    fun apply(
        owner: Owner, before: Packed, graded: Packed, mode: Mode, strength: Float, cancel: CancelSignal
    ): Int = applyBand(owner, before, graded, mode, strength, cancel, owner.frame.width, owner.frame.height)

    /** Explicit raster grid for a resized, unwarped output. sourceRect is in this grid. */
    fun applyBand(
        owner: Owner, before: Packed, graded: Packed, mode: Mode, strength: Float,
        cancel: CancelSignal, renderWidth: Int, renderHeight: Int
    ): Int {
        require(before.sourceRect == graded.sourceRect && before.data !== graded.data)
        require(before.width == graded.width && before.height == graded.height)
        return visit(owner, graded.sourceRect, graded.width, graded.height, strength, cancel, renderWidth, renderHeight) { x, y, amount ->
            val i = before.offset + y * before.rowStride + x
            val j = graded.offset + y * graded.rowStride + x
            graded.data[j] = blend(before.data[i], graded.data[j], mode, amount)
        }
    }

    private inline fun visit(
        owner: Owner, rect: RectPx, w: Int, h: Int, strength: Float, cancel: CancelSignal,
        renderWidth: Int = owner.frame.width, renderHeight: Int = owner.frame.height,
        emit: (Int, Int, Float) -> Unit
    ): Int {
        require(identity == owner && RectPx(0, 0, renderWidth, renderHeight).contains(rect))
        require(strength in 0f..1f)
        checkStop(cancel)
        if (strength == 0f) return 0
        val sx = rect.width.toDouble() / w
        val sy = rect.height.toDouble() / h
        val ix = width.toDouble() / renderWidth
        val iy = height.toDouble() / renderHeight
        // Nearest-center sampling alone leaks at fractional edges. Project
        // excluded boxes to this raster, keeping the left-to-right ordering.
        val veto = if (excluded.isEmpty()) emptyList() else {
            val proxy = RectPx(0, 0, width, height)
            val full = rect.width == renderWidth && rect.height == renderHeight
            excluded.mapNotNull { box ->
                if (full) box.vetoInBand(proxy, w, h)
                else box.vetoInBand(proxy, renderWidth, renderHeight)?.vetoInBand(rect, w, h)
            }
        }
        var covered = 0
        for (y in 0 until h) {
            checkStop(cancel)
            val cy = (rect.top + (y + .5) * sy) * iy
            val line = cy.toInt().coerceIn(0, height - 1)
            if (left[line] >= right[line]) continue
            val start = ((left[line] / ix - rect.left) / sx - 1).toInt().coerceIn(0, w)
            val end = ((right[line] / ix - rect.left) / sx + 2).toInt().coerceIn(0, w)
            val fy = (cy - .5).coerceIn(0.0, (height - 1).toDouble())
            val y0 = fy.toInt()
            val r0 = y0 * width
            val r1 = min(y0 + 1, height - 1) * width
            val q = (fy - y0).toFloat()
            var next = 0
            var skipUntil = 0
            for (x in start until end) {
                while (next < veto.size && veto[next].left <= x) {
                    val box = veto[next++]
                    if (y >= box.top && y < box.bottom) skipUntil = maxOf(skipUntil, box.right.toInt())
                }
                if (x < skipUntil) continue
                val cx = (rect.left + (x + .5) * sx) * ix
                // Never extend a nonzero weight outside nearest semantic support.
                if (matte[line * width + cx.toInt().coerceIn(0, width - 1)].toInt() == 0) continue
                val fx = (cx - .5).coerceIn(0.0, (width - 1).toDouble())
                val x0 = fx.toInt()
                val x1 = min(x0 + 1, width - 1)
                val p = (fx - x0).toFloat()
                val a = matte[r0 + x0].toInt() and 255
                val b = matte[r0 + x1].toInt() and 255
                val c = matte[r1 + x0].toInt() and 255
                val d = matte[r1 + x1].toInt() and 255
                val top = a + (b - a) * p
                val bottom = c + (d - c) * p
                emit(x, y, strength * (top + (bottom - top) * q) / 255f)
                covered++
            }
        }
        checkStop(cancel)
        return covered
    }
}
