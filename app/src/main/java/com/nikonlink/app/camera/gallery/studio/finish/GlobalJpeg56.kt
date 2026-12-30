package com.nikonlink.app.camera.gallery.studio.finish

/** Unified JPEG guide. Eligibility depends on operations, never on a sample, URI
 * or diagnostic storage. Keep unsupported combinations on their existing renderer.
 * JpegStreaming still validates the actual dimensions, EXIF and memory reservation.
 */
internal object GlobalJpeg56 {
    fun active(r:FinishRecipe):Boolean {
        val c=r.color
        val b=c.adjust.basic
        return BasicTone.needsGuide(b) && BasicTone.SelectiveScalar12.supports(b) &&
            (c.source==ColorSource.NONE || c.source==ColorSource.CUBE) &&
            c.adjust.copy(basic=BasicAdjust()).isLegacyNeutral &&
            r.export.sizeMode==SizeMode.SOURCE && !r.export.ultraHdr && r.photoCrop.isIdentity &&
            r.layout==LayoutLayer() && r.marks==MarksLayer() && r.automaticMasks.isEmpty() &&
            c.reshape==null && c.skinGuard?.active!=true && c.portrait?.active!=true &&
            !BaseColorRuntime.needs(c) && c.detail.dehaze==0f && !c.finishing.optical &&
            r.photoLocal.masks.none{it.spatial || it.kind.requiresRaster} &&
            JpegStreaming.unsupported(r)==null
    }

    // Idempotent even when the wrapper and writer share an export trace.
    // The independent memory, codec and GPU admission checks are retained.
    fun schedule(trace:ExportPerf.Trace?,recipe:FinishRecipe) {
        if (trace==null || !active(recipe)) return
        fun enable(key:String,value:Long=1L) {
            if(trace.value(key)==0L) trace.count(key,value)
        }
        enable("jpegPersisted56")
        enable("globalGuide15")
        enable("jpegGuide27")
        if(trace.variant!="F" || recipe.color.source!=ColorSource.CUBE || recipe.color.detail.clarity==0f) return
        enable("guideWindow46")
        enable("guideSchedule51")
        enable("gamut43")
        enable("jpegLookSpool17")
        enable("jpegRepair20")
        enable("jpegPrefeed21")
        enable("jpegAhead16")
        enable("pair49Depth",2L)
        enable("pair50Prepare")
    }
}
