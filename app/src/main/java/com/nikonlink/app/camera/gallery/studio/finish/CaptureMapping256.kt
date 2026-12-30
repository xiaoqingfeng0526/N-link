package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.shaOfStream47
import kotlinx.coroutines.*

/** Capture, current edit and output policy are independent. Restoration writes no media. */
internal object CaptureMapping256 {
    fun toRaw(shot: FinishRecipe, aligned: () -> Boolean): FinishRecipe {
        val geometric = !shot.photoCrop.isIdentity || !shot.photoLocal.optics.neutral ||
            shot.photoLocal.masks.any { it.kind == LocalMaskKind.LINEAR || it.kind == LocalMaskKind.RADIAL }
        val plan = RawRecipe47.plan(shot, !geometric || aligned())
        // Capture templates put semantic commands last. Never silently reorder a resolved mask.
        require(plan.ordered.dropWhile { !it.kind.requiresRaster }.all { it.kind.requiresRaster })
        return plan.draft.copy(photoLocal = plan.draft.photoLocal.copy(
            masks = plan.ordered.filterNot { it.kind.requiresRaster }))
    }

    fun restore(current: FinishRecipe, snapshot: FinishRecipe): FinishRecipe =
        snapshot.copy(export = current.export, meta = snapshot.meta.copy(fingerprint = ""))

    suspend fun load(store: FinishStore, photo: StudioPhoto, expected: String?, raw: Boolean): FinishRecipe =
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext().job
            fun digest() = requireNotNull(store.context.contentResolver.openInputStream(photo.uri)) {
                "原片无法读取，请重新连接或下载。"
            }.use { shaOfStream47(it) { job.ensureActive() } }
            val sha = digest()
            require(expected == null || expected == sha) { "原片已变化，请重新打开照片。" }
            val shot = requireNotNull(store.captureRecipes256.read(photo.source, sha)) {
                "没有与当前原片匹配的拍摄配方。"
            }
            if (shot.automaticMasks.isEmpty()) {
                AutoMaskResolver.requireRenderable178(shot)
                return@withContext shot
            }
            require(shot.photoLocal.repairs.isEmpty() && shot.photoLocal.masks.none {
                it.kind.requiresRaster || it.kind == LocalMaskKind.BRUSH
            }) { "无法安全恢复混合蒙版，请重新确认选区。" }
            var lease: MaskEpochGuard12.Lease? = null
            val restored = AutoMaskResolver.resolve(store.context, store.io, photo, shot, {},
                requireRaw47 = raw) { lease = it }
            val expectedMasks = shot.automaticMasks.filter { it.parameters.affectsPixels }.map { it.parameters.kind }
            check(restored.photoLocal.masks.filter { it.kind.requiresRaster }.map { it.kind } == expectedMasks) {
                "未能恢复所有拍摄选区，已保留当前编辑。"
            }
            check(digest() == sha) { "处理期间原片已变化。" }
            AutoMaskResolver.checkLease12(lease)
            restored
        }
}
