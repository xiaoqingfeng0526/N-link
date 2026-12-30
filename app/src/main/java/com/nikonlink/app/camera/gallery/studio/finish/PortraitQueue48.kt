package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Outcome
import com.nikonlink.app.shared.data.StudioDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Reuse the durable paused state so a blocked QUICK keeps its FULL partner parked. */
internal object PortraitQueue48 {
    const val PREFIX="人像模型待处理 · "
    fun reason(error:Exception):String? = when(error) {
        is BaseColorUnavailable -> error.message ?: "底色待处理"
        is PortraitHost.Unavailable -> when(error.outcome) {
            Outcome.MODEL_MISSING, Outcome.MODEL_CORRUPT -> PREFIX+error.message
            else -> null
        }
        else -> null
    }

    /** Register once per store. The first values also cover an install that completed
     * just before process death. UI notifications only call Job.start again. */
    fun watch53(scope: CoroutineScope, portrait: StateFlow<Long>, person: StateFlow<Long>, wake: () -> Unit) =
        scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            combine(portrait, person) { a, b -> a to b }.collect { wake() }
        }

    /** A body-shape edit uses the separate PERSON model. Body retouch is an ordinary
     * portrait step which may instead need selfie6. Keep these readiness keys distinct. */
    private data class Inputs53(val effects: List<Triple<String,String,String>>,
                                val shapeNeedsPerson: Boolean?, val skin: Boolean)
    private fun inputs53(recipe: FinishRecipe): Inputs53? {
        val color = recipe.color
        val effects = color.portrait?.takeIf { it.active }?.steps.orEmpty()
            .map { Triple(it.algorithm, it.revision, it.models) }
        val shape = color.reshape?.let { ReshapeHistory48.needsPerson(ShapeRender48.validate(recipe)) }
        val skin = color.skinGuard?.active == true
        if (skin) SkinGrade44.checkRecipe(recipe)
        if (effects.isEmpty() && shape == null && !skin) return null
        return Inputs53(effects, shape, skin)
    }

    fun verify53(context: android.content.Context, recipe: FinishRecipe) {
        if (recipe.color.reshape != null) ShapeRender48.preflight(context, recipe)
        if (recipe.color.skinGuard?.active == true) SkinGrade44.preflight(context, recipe)
        recipe.color.portrait?.takeIf { it.active }?.let { PortraitHost.preflight(context, it) }
    }

    suspend fun resumeReady53(
        dao: StudioDao, lane: CoroutineDispatcher, current: () -> Boolean,
        verify: (FinishRecipe) -> Unit, wake: () -> Unit
    ) {
        // Load only the light projection up front. Never hash models on the DAO lane.
        val checked = mutableMapOf<Inputs53,Boolean>()
        for (row in dao.queueRows47().first()) {
            currentCoroutineContext().ensureActive()
            if (!current()) return
            if (row.state != "blocked_base" || !row.failure.startsWith(PREFIX)) continue
            val saved = dao.job(row.ticket) ?: continue
            if (saved.state != row.state || saved.failure != row.failure) continue
            val ready = try {
                val recipe = saved.value()
                val key = inputs53(recipe) ?: continue
                if (checked.size >= 64) checked.clear()
                checked.getOrPut(key) {
                    try { verify(recipe); true }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { false }
                }
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { false }
              catch (_: LinkageError) { false }
            if (ready) withContext(lane) {
                if (current() && dao.job(row.ticket) == saved) {
                    dao.retry(row.ticket)
                    wake()
                }
            }
        }
    }
}
