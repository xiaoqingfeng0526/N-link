package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.export.CubeLut

/**
 * A single editor worker may borrow the two quantized sRGB stages within one drag.
 * No source/owner map, cross-worker sharing, export path or process cache.
 * Release/trim disposes both bitmaps. All adjusted outputs remain privately owned.
 */
internal class SkinPrefix45(private val available:()->Long = { RenderMemory.remainingHeap() }) {
    private data class Key(
        val neutral: Bitmap, val generation:Int, val skin:SkinGrade44, val epoch:Long,
        val pose:ColorLayer, val prediction:AesCoefficients?, val cube:CubeLut?
    )
    internal class Pair45(val before:Bitmap, private val after:Bitmap) {
        fun thaw()=requireNotNull(after.copy(Bitmap.Config.ARGB_8888,true))
        fun close(){before.recycle();after.recycle()}
    }
    private var sub:Key?=null
    private var saved:Pair45?=null

    fun clear(){
        saved?.close()
        saved=null
        sub=null
    }

    /** Call only from PreviewLayers. The reference is the unmodified input to portrait.
     * A pointwise change of the mask weight cannot affect either cached stage. */
    fun bind(source:Bitmap,color:ColorLayer,p:BaseColorRuntime.Prepared,cube:CubeLut?):Boolean {
        val cost = 8L*source.width*source.height
        val skin=p.skin44
        val eligible=skin!=null && !p.exportRoute.gpu && !p.exportRoute.bitmapExport &&
            color.skinGuard?.active==true && !source.isRecycled && source.colorSpace?.isSrgb==true &&
            color.staticBase?.active!=true && cost <= (13L shl 20) && available()>=cost + (56L shl 20) &&
            when(color.source){
                ColorSource.CUBE -> cube!=null && color.cubeSha256.length==64
                ColorSource.BUILTIN -> color.filter!=BuiltinFilter.NONE && color.filterIntensity>0f
                ColorSource.NP3 -> color.np3?.hasCurve==true && color.np3.sha256.length==64
                else -> false
            }
        if(!eligible){clear();return false}
        val frozen=color.portrait?.let { layer ->
            layer.copy(selected=layer.selected.toList(),
                additional=layer.additional.map { it.copy(selected=it.selected.toList()) })
        }
        val key=Key(source,source.generationId,requireNotNull(skin),PortraitHost.exportModelGeneration12(),
            color.copy(skinGuard=null,portrait=frozen),p.prediction,cube)
        if(sub!=key){clear();sub=key}
        return true
    }
    fun current():Pair45?=saved

    fun capture(before:Bitmap, after:Bitmap) {
        val key=sub?:return
        if(saved!=null || before===after || key.neutral.isRecycled ||
            key.generation!=key.neutral.generationId || key.epoch!=PortraitHost.exportModelGeneration12() ||
            before.width!=key.neutral.width || before.height!=key.neutral.height ||
            before.width!=after.width || before.height!=after.height ||
            before.config!=Bitmap.Config.ARGB_8888 || after.config!=Bitmap.Config.ARGB_8888 ||
            before.colorSpace?.isSrgb!=true || after.colorSpace?.isSrgb!=true) return
        var a:Bitmap?=null
        var b:Bitmap?=null
        try {
            a=before.copy(Bitmap.Config.ARGB_8888,false)?:return
            b=after.copy(Bitmap.Config.ARGB_8888,false)?:return
            saved=Pair45(a,b)
        } catch (_:OutOfMemoryError) {
            clear()
        } finally {
            if(saved==null){a?.recycle();b?.recycle()}
        }
    }
}
