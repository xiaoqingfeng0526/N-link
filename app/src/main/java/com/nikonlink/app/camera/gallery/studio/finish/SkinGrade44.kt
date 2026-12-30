package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import com.nikonlink.portrait.api.CancelSignal
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Outcome
import com.nikonlink.portrait.api.RectPx
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import com.nikonlink.portrait.pixelmaster.SkinGuard44
import org.nlink.portrait.Faces
import org.nlink.portrait.OrtOps
import java.io.FileNotFoundException
import java.util.BitSet
import kotlin.math.abs

/** One preview worker or one export ticket owns these regions. No global cache or live ORT session. */
internal class SkinGrade44 private constructor(
    private val uri: Uri,
    private val owner: SkinGuard44.Owner,
    private val w: Int, private val h: Int,
    private val regions: List<Faces.Region>,
    private val occlusion: BitSet,
    private val field: SkinGuard44
) {
    // Set once by fromRegions53 before this instance is shared, like shapeRows.
    @Volatile private var anchor180:String? = null
    val info = owner.frame.sourceSha256 to PixelMasterEngine.catalog24(owner.frame, w, h, regions)
    private val top = regions.minOfOrNull { it.rect.top } ?: 0
    private val bottom = regions.maxOfOrNull { it.rect.bottom } ?: 0
    private val left = regions.minOfOrNull { it.rect.left } ?: 0
    private val right = regions.maxOfOrNull { it.rect.right } ?: 0

    companion object {

        fun checkRecipe(recipe: FinishRecipe) {
            if (recipe.color.skinGuard?.active != true) return
            val why = SkinProtection.reason(recipe)
            if (why != null) throw BaseColorUnavailable(BaseColorUnavailable.Reason.UNSUPPORTED, why)
        }

        fun preflight(context: Context, recipe: FinishRecipe) {
            checkRecipe(recipe)
            if (recipe.color.skinGuard?.active != true) return
            val root = PortraitHost.root(context)
            try {
                OrtOps.verify(root,org.nlink.portrait.YuNet185.preferred(root))
                OrtOps.verify(root,"segformer_b0")
            } catch (_: FileNotFoundException) {
                throw PortraitHost.Unavailable(Outcome.MODEL_MISSING, "肤色保护需要导入人脸检测和皮肤解析模型")
            } catch (failure: java.io.IOException) {
                throw PortraitHost.Unavailable(Outcome.MODEL_CORRUPT, "肤色保护模型校验失败，请重新导入")
            }
        }

        internal fun fromRegions53(
            uri: Uri, frame: FrameKey, epoch: Long, width: Int, height: Int,
            found: List<Faces.Region>, occlusion: BitSet, effect: SkinProtection,
            cancel: CancelSignal, trackShapeRows: Boolean
        ): SkinGrade44 {
            val owner = SkinGuard44.Owner(frame, epoch, effect.selection(), effect.selectedSource)
            val field = SkinGuard44.fromRegions(owner, width, height, found, true, cancel, occlusion)
            return SkinGrade44(uri, owner, width, height, found, occlusion, field).also {
                effect.checkFaces180(it.info.first,it.info.second)
                it.anchor180=effect.anchor180
                if (trackShapeRows) it.shapeRows = SkinShapeRows53(frame.width, frame.height)
                it.checkEpoch()
            }
        }

        internal fun checkBorrowed53(
            source: FinishIo.Decoded, uri: Uri, sha: String, isExport: Boolean, hasShape: Boolean
        ) {
            val b = source.bitmap
            val sw = source.sourceWidth
            val sh = source.sourceHeight
            require(isExport && hasShape && source.sourceUri == uri && source.editorSourceSha == sha &&
                !source.editorOffline && source.rawPreview == null && !source.rawDeveloped && source.editorRawInfo == null &&
                source.photo.filename.substringAfterLast('.', "").lowercase() in setOf("jpg","jpeg") &&
                source.originalOrientation in 1..8 && sw > 0 && sh > 0 &&
                !b.isRecycled && b.config == Bitmap.Config.ARGB_8888 && b.colorSpace?.isSrgb == true &&
                (Build.VERSION.SDK_INT < 34 || !b.hasGainmap()) &&
                b.width in 1..minOf(sw,2048) && b.height in 1..minOf(sh,2048) &&
                abs(b.width.toLong()*sh - b.height.toLong()*sw) <= 2L*maxOf(sw,sh)) {
                "塑形与肤色保护需要同一张已转正的 SDR JPEG 原片分析图"
            }
        }

        fun prepare(
            context: Context, uri: Uri, name: String, recipe: FinishRecipe, sha: String,
            previous: SkinGrade44?, checkpoint: () -> Unit, isExport52: Boolean = false,
            borrowedShape53: FinishIo.Decoded? = null, decode: () -> FinishIo.Decoded
        ): SkinGrade44 {
            checkRecipe(recipe)
            require(name.endsWith(".jpg", true) || name.endsWith(".jpeg", true)) {
                "肤色保护暂仅支持已连接原片的 SDR JPEG"
            }
            require(!isExport52 || previous == null) { "导出不能借用预览的肤色保护会话" }
            val effect = requireNotNull(recipe.color.skinGuard)
            val shape = recipe.color.reshape?.let(ReshapeHistory48::decode)
            require(shape == null || shape.source == "auto" || shape.source == sha) {
                "塑形记录不属于当前照片，请重新选择人物"
            }
            require(effect.target != Target.SELECTED_THIS_IMAGE || effect.selectedSource == sha) {
                "所选人脸不属于这张照片，请重新选择"
            }
            borrowedShape53?.let { checkBorrowed53(it, uri, sha, isExport52, shape != null) }
            checkpoint()
            val epoch = PortraitHost.exportModelGeneration12()
            val cancel = CancelSignal { checkpoint(); Thread.currentThread().isInterrupted }
            fun capture(frame: FrameKey, width: Int, height: Int, found: List<Faces.Region>, occlusion: BitSet): SkinGrade44 {
                val identity = SkinGuard44.Owner(frame, epoch, effect.selection(), effect.selectedSource)
                if (previous?.uri == uri && previous.owner == identity && previous.regions === found && previous.anchor180 == effect.anchor180)
                    return previous
                val trackShape = isExport52 && shape != null && recipe.export.sizeMode == SizeMode.SOURCE
                return fromRegions53(uri, frame, epoch, width, height, found, occlusion, effect, cancel, trackShape).also {
                    if (isExport52 && recipe.color.portrait?.let { p -> p.active && p.nativeTexture } == true)
                        it.originalRows = SkinRows52(frame.width, frame.height)
                    it.checkEpoch()
                }
            }
            if (previous != null && previous.uri == uri && previous.owner.modelGeneration == epoch &&
                previous.owner.frame.sourceSha256 == sha) {
                return capture(previous.owner.frame, previous.w, previous.h, previous.regions, previous.occlusion)
            }
            preflight(context, recipe)
            val source = borrowedShape53 ?: decode()
            val b = source.bitmap
            val generation = b.generationId
            try {
                require(!source.editorOffline && source.sourceUri == uri && b.colorSpace?.isSrgb == true &&
                    b.width in 1..2048 && b.height in 1..2048 &&
                    (Build.VERSION.SDK_INT < 34 || !b.hasGainmap())) { "肤色保护需要原片的 SDR sRGB 分析图" }
                val frame = FrameKey(sha, source.sourceWidth, source.sourceHeight, source.originalOrientation,
                    "optics-off", PortraitHost.ANALYSIS)
                val found = OrtOps(PortraitHost.root(context)).use { ops ->
                    Faces.detect(ops, b, Faces.Stop { cancel.isCanceled() })
                }
                if (PortraitHost.digest(context, uri, checkpoint) != sha)
                    throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH, "原片已变化，请重新打开")
                val areas = found.map { it.rect.run { RectPx(left, top, width(), height()) } }
                val occlusion = SkinGuard44.occlusions(b.width, b.height, areas, cancel) { left, y, row ->
                    b.getPixels(row, 0, row.size, left, y, row.size, 1)
                }
                check(!b.isRecycled && b.generationId == generation) { "肤色保护分析图已变化" }
                return capture(frame, b.width, b.height, found, occlusion)
            } finally { if (borrowedShape53 == null) b.recycle() }
        }
    }

    // A prepared export may enter the same graph twice after a GPU failure.
    // An earlier, discarded pass cannot qualify an unprotected retry.
    @Volatile private var visited = false
    private var originalRows: SkinRows52? = null
    private var shapeRows: SkinShapeRows53? = null
    fun restart() {
        visited = false
        shapeRows?.clear()
        originalRows?.clear()
    }
    internal fun checkCoverage53() {
        check(visited) { "当前导出路径未应用肤色保护，已取消保存" }
        check(originalRows?.complete() != false) { "原尺度磨皮后的肤色保护未覆盖完整原图，已取消保存" }
        check(shapeRows?.complete() != false) { "塑形前的肤色保护未覆盖原图，已取消保存" }
    }
    fun verifyExport(context: Context, checkpoint: () -> Unit) {
        checkCoverage53()
        verifySource45(context,checkpoint)
    }
    fun verifySource45(context: Context, checkpoint: () -> Unit) {
        if (PortraitHost.digest(context, uri, checkpoint) != owner.frame.sourceSha256)
            throw BaseColorUnavailable(BaseColorUnavailable.Reason.SOURCE_MISMATCH, "原片已变化，请重新打开")
        checkEpoch()
    }

    private fun checkEpoch() {
        if (owner.modelGeneration != PortraitHost.exportModelGeneration12())
            throw PortraitHost.Unavailable(Outcome.MODEL_CORRUPT, "肤色保护模型已变更，请重新打开照片")
    }

    /** Share geometry only with the same neutral analysis image used to prepare the portrait fields. */
    fun borrow(frame: FrameKey, generation: Long, width: Int, height: Int): List<Faces.Region> {
        checkEpoch()
        require(frame == owner.frame && generation == owner.modelGeneration && width == w && height == h) {
            "人像分析与肤色保护的原片或坐标不一致"
        }
        return regions
    }

    /** Called after Aes/static base and the photographic look, before global tone and local masks.
     * Reads the ungraded reference; writes the private graded bitmap only within the detector bounds. */
    fun apply(
        effect: SkinProtection, before: Bitmap, graded: Bitmap,
        x: Int, y: Int, width: Int, height: Int, checkpoint: () -> Unit
    ) {
        checkEpoch()
        require(anchor180 == effect.anchor180 && owner.selection == effect.selection() && owner.selectedSource == effect.selectedSource)
        require(before.width == graded.width && before.height == graded.height &&
            x >= 0 && y >= 0 && x.toLong()+before.width <= width && y.toLong()+before.height <= height)
        require(abs(width.toLong()*owner.frame.height - height.toLong()*owner.frame.width) <=
            2L * maxOf(owner.frame.width, owner.frame.height)) { "肤色保护要求未裁剪的同向画面" }
        fun completed() {
            checkpoint()
            checkEpoch()
            if ((originalRows != null || shapeRows != null) && ExportPerf.current()?.aesGpuPass == "Guide") return
            shapeRows?.record(x, y, before.width, before.height, width, height)
            originalRows?.record(x, y, before.width, before.height, width, height)
            visited = true
        }
        // Shape color is always an active CUBE or Aes pass. An alias cannot supply a
        // trustworthy post-retouch reference, even if its dimensions happen to match.
        require(shapeRows == null || before !== graded) { "塑形前缺少独立的调色前参照" }
        if (regions.isEmpty() || before === graded) return completed()
        require(graded.isMutable && before.colorSpace?.isSrgb == true && graded.colorSpace?.isSrgb == true)
        val x0 = maxOf(x, (left.toLong()*width/w).toInt())
        val x1 = minOf(x+graded.width, ((right.toLong()*width+w-1)/w).toInt())
        val y0 = maxOf(y, (top.toLong()*height/h).toInt())
        val y1 = minOf(y+graded.height, ((bottom.toLong()*height+h-1)/h).toInt())
        if (x0 >= x1 || y0 >= y1) return completed()
        val mode = when (effect.mode) {
            SkinProtectionMode.CHROMA -> SkinGuard44.Mode.CHROMA
            SkinProtectionMode.RESTORE -> SkinGuard44.Mode.RESTORE
        }
        val cols = x1 - x0
        val rows = minOf(y1-y0, (131072/cols).coerceIn(1,64))
        val src = IntArray(cols * rows)
        val dst = IntArray(src.size)
        val cancel = CancelSignal { checkpoint(); Thread.currentThread().isInterrupted }
        for (j in y0 until y1 step rows) {
            checkpoint()
            val n = minOf(rows, y1-j)
            val rect = RectPx(x0, j, cols, n)
            val bx = x0 - x
            val by = j - y
            before.getPixels(src, 0, cols, bx, by, cols, n)
            graded.getPixels(dst, 0, cols, bx, by, cols, n)
            fun view(a: IntArray) = SkinGuard44.Packed(a, cols, n, rect)
            val count = field.applyBand(owner, view(src), view(dst), mode, effect.strength, cancel, width, height)
            if (count > 0) graded.setPixels(dst, 0, cols, bx, by, cols, n)
        }
        completed()
    }
}

/** For SOURCE JPEG only. Account for overlapping halo rows and out-of-order strips without
 * equating a preview, partial-width tile or a repeated row with completed original pixels. */
internal class SkinRows52(private val width: Int, private val height: Int) {
    private val rows = BitSet()
    init { require(width > 0 && height > 0) }

    @Synchronized fun record(x: Int, top: Int, cols: Int, count: Int, gridWidth: Int, gridHeight: Int) {
        if (gridWidth != width || gridHeight != height || x != 0 || cols != width) return
        require(top >= 0 && count > 0 && count <= height - top)
        rows.set(top, top + count)
    }

    @Synchronized fun clear() = rows.clear()
    @Synchronized fun complete() = rows.nextClearBit(0) >= height
}

/** ReshapeRows31.portraitReader consumes every upright input row exactly once before inverse
 * sampling, including rows not touched by the mesh. Distinct from the overlapping JPEG route. */
internal class SkinShapeRows53(private val width: Int, private val height: Int) {
    private var next = 0
    init { require(width > 0 && height > 0) }
    fun record(x: Int, top: Int, cols: Int, count: Int, gridWidth: Int, gridHeight: Int) {
        require(width == gridWidth && height == gridHeight && x == 0 && cols == width &&
            top == next && count > 0 && count <= height - top) { "塑形前肤色保护的图带坐标不连续" }
        next += count
    }
    fun clear() { next = 0 }
    fun complete() = next == height
}
