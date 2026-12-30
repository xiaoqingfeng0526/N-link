package com.nikonlink.app.camera.gallery.studio.finish

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Pass the original sources, not the URIs of their exported copies. IO dispatcher. */
internal suspend fun FinishStore.syncFilm169(sources: List<String>, recipe: FinishRecipe, scope: RecipeScope) {
    val caller = currentCoroutineContext()
    syncFilmChecked169(sources, recipe, scope) { caller.ensureActive() }
}

internal fun FinishStore.syncFilmChecked169(sources: List<String>, recipe: FinishRecipe,
    scope: RecipeScope, checkpoint: () -> Unit) {
    checkpoint()
    val targets = sources.distinct()
    if (targets.isEmpty()) return
    val sendsOutput = scope == RecipeScope.EXPORT_ONLY || scope == RecipeScope.ALL
    if (sendsOutput && recipe.export.format != StillFormat129.PNG) {
        studio.sync(targets, recipe, scope)
        return
    }

    fun reject(index: Int, reason: String): Nothing =
        throw IllegalArgumentException("未同步任何照片。第 " + (index + 1) + " 张原片：" + reason)

    // No provider I/O under the database lock. A numeric content URI may resolve to a NEF.
    // Do not validate the donor's non-export layers for EXPORT_ONLY.
    val output = FinishRecipe.fresh63().copy(export = recipe.export)
    if (sendsOutput) targets.forEachIndexed { index, source ->
        checkpoint()
        val p = filmPhoto(source)
        val name = p.name.ifBlank { files.name(p.uri) }
        try {
            io.admitStill139(output, p.uri, name, quick = false, automatic = false)
        } catch (e: BaseColorUnavailable) {
            reject(index, e.message ?: "不能导出 PNG。")
        }
    }
    // Keep the DAO's actual merge, rating, revision and target-specific identity rules.
    // Validate each resulting recipe inside one outer transaction, including retained crop
    // and local edits. Original identity, dimensions and current budgets are checked at export.
    database.runInTransaction {
        targets.forEachIndexed { index, source ->
            checkpoint()
            studio.sync(listOf(source), recipe, scope)
            val merged = checkNotNull(studio.get(source)).value()
            // Partial sync keeps the target format. The donor may be JPEG even
            // when this target requires the streaming PNG renderer.
            if (merged.export.format != StillFormat129.PNG) {
                if (sendsOutput) reject(index, "未能保存 PNG 规格。")
                return@forEachIndexed
            }
            merged.stillProblem129(nef = true, quick = false, automatic = false)?.let { reject(index, it) }
            if (merged.color.rawDevelop != RawDevelopMode.LINEAR)
                reject(index, "当前机内 RAW 校准无法按原尺寸完整分带。")
            JpegStreaming.unsupported(merged.pngBands182(true))?.let { reject(index, it) }
        }
        checkpoint()
    }
}
