package com.nikonlink.app.camera.gallery.studio.finish

internal enum class StudioSource(val label: String) {
    FIXED("固定预设"), CURRENT("当前效果"), PREVIOUS("沿用上一张"), ORIGINAL("原图"),
}

internal data class AutoStudio(
    val enabled: Boolean = false,
    val source: StudioSource = StudioSource.CURRENT,
    val fixed: FinishRecipe? = null,
    val output: ExportLayer = ExportLayer(),
    val delivery: AutoDelivery11 = AutoDelivery11.LEGACY,
    // A removed source is not a fallback to CURRENT. No selected source until an explicit choice.
    val unresolvedSource197: Boolean = false,
) {
    fun recipe(current: FinishRecipe, previous: FinishRecipe?): FinishRecipe? =
        if (enabled) preview(current, previous) else null

    /** One source resolution, independent of whether camera admission is enabled. */
    fun preview(current: FinishRecipe, previous: FinishRecipe?): FinishRecipe? =
        if (unresolvedSource197) null else when (source) {
            StudioSource.FIXED -> fixed
            StudioSource.CURRENT -> current
            StudioSource.PREVIOUS -> previous
            StudioSource.ORIGINAL -> FinishRecipe()
        }?.let { r->r.copy(peopleRevision282=null,export=output,color=r.color.portableColor44()) }

    fun choose(next: StudioSource, preset: FinishRecipe? = null): AutoStudio =
        if (next == StudioSource.FIXED && preset == null) this
        else copy(source = next, fixed = preset ?: fixed, unresolvedSource197 = false)
}

/** A preset moves effects to another frame. Never copy a photo's identity or face IDs. */
internal fun FinishRecipe.portablePreset24(name:String,now:Long):FinishRecipe =
    copy(peopleRevision282=null,photoCrop=PhotoCrop(),photoLocal=PhotoLocal(),
        color=color.portableColor44(),
        meta=meta.copy(displayName=name,createdAt=now))

internal fun FinishRecipe.sameStudioEffect(other: FinishRecipe) =
    copy(export = other.export, meta = other.meta) == other

/** A photo-specific selection may only identify a face in its source frame. */
internal fun ColorLayer.portableColor44()=copy(
    reshape=reshape?.let(ReshapeHistory48::forAuto),
    portrait=portrait?.portableAuto282(),skinGuard=skinGuard?.forAuto(),staticBase=staticBase?.forOtherPhoto()
)
