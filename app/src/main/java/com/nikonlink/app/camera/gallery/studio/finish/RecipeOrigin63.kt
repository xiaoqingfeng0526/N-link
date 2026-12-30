package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.data.PhotoEdit

/** Resolving a stored recipe must not rewrite the row or advance its revision. */
internal fun PhotoEdit?.editorRecipe63(): FinishRecipe = this?.value() ?: FinishRecipe()

/** Drafting from Original starts a new edit. Do not alter original delivery or saved presets. */
internal fun AutoStudio.editorSeed63(resolved: FinishRecipe?): FinishRecipe =
    if (source == StudioSource.ORIGINAL || resolved == null) FinishRecipe.fresh63() else resolved
