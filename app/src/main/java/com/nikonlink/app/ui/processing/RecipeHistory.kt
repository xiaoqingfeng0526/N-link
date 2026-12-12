package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe

/** Keep recipe snapshots only. A slider drag or typing burst is one edit. */
internal data class RecipeHistory(
    val current: FinishRecipe,
    private val past: List<FinishRecipe> = emptyList(),
    private val future: List<FinishRecipe> = emptyList(),
    private val lastControl: String? = null,
    private val lastTime: Long = 0,
) {
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()

    fun edit(next: FinishRecipe, time: Long, control: String? = null): RecipeHistory {
        if (current == next) return this
        val continuing = control != null && control == lastControl && time - lastTime in 0..450L
        val before = if (continuing) past else (past + current).takeLast(30)
        return RecipeHistory(next, before, lastControl = control, lastTime = time)
    }

    fun undo() = if (!canUndo) this else RecipeHistory(past.last(), past.dropLast(1), future + current)
    fun redo() = if (!canRedo) this else RecipeHistory(future.last(), past + current, future.dropLast(1))
}
