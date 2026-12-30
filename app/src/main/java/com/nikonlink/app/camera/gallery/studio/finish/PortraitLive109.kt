package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import org.nlink.portrait.StrengthRaster

/**
 * One settled preview's immutable sparse coefficients. No engine/session handles, no transfer
 * of mutable strength caches. Not a ticket, not a source or model identity cache.
 */
internal class PortraitLive109 private constructor(
    private val owner:FinishIo.Decoded, private val stamp:Int, private val epoch:Long,
    private val template:FinishRecipe, private val sha:String,
    val counts:IntArray, val words:IntArray,
) {
    internal fun accepts(source:Bitmap,recipe:FinishRecipe):Boolean =
        owner.bitmap===source && !source.isRecycled && source.generationId==stamp &&
            PortraitHost.modelGeneration.value==epoch && equalExceptStrength(template,recipe) &&
            (owner.editorSourceSha==null || owner.editorSourceSha==sha)

    internal fun gains(layer:PortraitLayer)=FloatArray(counts.size).also { v->
        val all=layer.steps
        check(all.size==counts.size)
        for(i in v.indices)v[i]=all[i].strength
    }

    companion object {
        internal const val MAX_PIXELS=524288 // RGBA32UI, <= 8 MiB including texture padding.
        private fun key(r:FinishRecipe):FinishRecipe? {
            val p=r.color.portrait?.takeIf { it.active } ?:return null
            if(p.steps.any { it.nativeTexture || org.nlink.portrait.Body46.isBody(it.algorithm) })return null
            return r.copy(color=r.color.copy(portrait=p.analysisKey()))
        }
        internal fun equalExceptStrength(a:FinishRecipe,b:FinishRecipe):Boolean =
            key(a)?.let { it==key(b) }==true

        internal fun without(r:FinishRecipe)=r.copy(color=r.color.copy(portrait=null))
        internal fun supports(d:FinishIo.Decoded,r:FinishRecipe):Boolean =
            key(r)!=null && d.sourceUri!=null && !d.editorOffline && StrengthRaster.supported(d.bitmap) &&
                r.color.aes?.active!=true && !BasicTone.needsGuide(r.color.adjust.basic) &&
                r.photoLocal.neutral && r.color.detail==DevelopDetail() &&
                LiveColorPreview.supported(d,without(r))

        internal fun prepare(d:FinishIo.Decoded, recipe:FinishRecipe, active:PortraitHost.Session,
                            model:Long, checkpoint:()->Unit):PortraitLive109? {
            val frame=active.frame
            if(model!=PortraitHost.modelGeneration.value || !supports(d,recipe) ||
                frame.width!=d.sourceWidth || frame.height!=d.sourceHeight ||
                frame.originalExifOrientation!=d.originalOrientation ||
                (d.editorSourceSha!=null && d.editorSourceSha!=frame.sourceSha256))return null
            val stamp=d.bitmap.generationId
            val rasters=active.cachedRasters109(d.bitmap,requireNotNull(recipe.color.portrait))?:return null
            if(rasters.size !in 1..4)return null
            val counts=IntArray(rasters.size){rasters[it].affectedPixels}
            val n=counts.sum()
            if(n !in 1..MAX_PIXELS || RenderMemory.remainingHeap()< (48L shl 20)+n*16L)return null
            val packet=IntArray(n*4)
            var off=0
            for(raster in rasters){
                checkpoint()
                raster.put109(packet,off)
                off+=raster.affectedPixels
            }
            checkpoint()
            if(model!=PortraitHost.modelGeneration.value || d.bitmap.isRecycled||stamp!=d.bitmap.generationId)return null
            return PortraitLive109(d,stamp,model,requireNotNull(key(recipe)),frame.sourceSha256,counts,packet)
        }
    }
}
