package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap

/** First exact, point-only RAW detail path. Input is an already oriented, verified, full-size
 * LINEAR raster. The neutral "original" action must continue to call the neutral reader.
 * Excludes even partially unsupported recipes, including inactive external references. */
internal class RawPoint138 private constructor(
    private val width:Int, private val height:Int, color:ColorLayer,
    private val lut139:com.nikonlink.app.camera.gallery.export.CubeLut?
) {
    private val linear=color.adjust.basic.let {
        BasicAdjust(temperature=it.temperature,tint=it.tint,sample=it.sample,exposure=it.exposure)
    }
    private val display=color.afterRawExposureAndBalance().let {
        if(lut139==null)it else it.copy(source=ColorSource.NONE,cubePath=null,cubeSha256="")
    }

    companion object {
        fun accepts(recipe:FinishRecipe):Boolean=acceptsTail139(recipe,false)
        internal fun acceptsTail139(recipe:FinishRecipe,hasAes:Boolean):Boolean {
            val c=recipe.color
            val e=recipe.export
            if(recipe!=FinishRecipe(color=c,export=e,meta=recipe.meta) ||
                e.sizeMode!=SizeMode.SOURCE || e.ultraHdr || e.hdrHighlights!=0f) return false
            val a=c.adjust
            if(c.source==ColorSource.CUBE) {
                if(!RawCube139.supported(c) ||
                    c!=ColorLayer(source=c.source,cubePath=c.cubePath,cubeSha256=c.cubeSha256,adjust=a))return false
            }else if(c!=ColorLayer(source=c.source,filter=c.filter,filterIntensity=c.filterIntensity,adjust=a))return false
            when(c.source) {
                ColorSource.NONE -> if(c.filter!=BuiltinFilter.NONE||c.filterIntensity!=1f||(a.isNeutral&&!hasAes))return false
                ColorSource.BUILTIN -> if(c.filterIntensity !in 0f..1f ||
                    ((c.filter==BuiltinFilter.NONE||c.filterIntensity==0f)&&a.isNeutral&&!hasAes))return false
                ColorSource.CUBE -> Unit
                else -> return false
            }
            val b=a.basic
            if(a!=Adjust(a.brightness,a.contrast,a.saturation,b) ||
                listOf(a.brightness,a.contrast,a.saturation).any { it !in -1f..1f } ||
                b.exposure !in -5f..5f || BasicTone.needsGuide(b))return false
            if(b!=BasicAdjust(temperature=b.temperature,tint=b.tint,sample=b.sample,exposure=b.exposure,
                contrast=b.contrast,whites=b.whites,blacks=b.blacks,saturation=b.saturation,vibrance=b.vibrance))return false
            return listOf(b.temperature,b.tint,b.contrast,b.whites,b.blacks,b.saturation,b.vibrance).all { it in -100f..100f } &&
                listOf(b.sample.red,b.sample.green,b.sample.blue).all { it in .125f..8f }
        }

        /** nativeFlip is LibRaw's original flip, not a second orientation to apply. */
        fun prepare(recipe:FinishRecipe,width:Int,height:Int,nativeFlip:Int,
                    cubes:RawCube139?=null,checkpoint:()->Unit={}):RawPoint138? =
            prepareTail139(recipe,width,height,nativeFlip,cubes,checkpoint,false)

        internal fun prepareTail139(recipe:FinishRecipe,width:Int,height:Int,nativeFlip:Int,
                    cubes:RawCube139?,checkpoint:()->Unit,hasAes:Boolean):RawPoint138? {
            if(nativeFlip!=0&&nativeFlip!=3&&nativeFlip!=5&&nativeFlip!=6)return null
            if(width !in 22..12000 || height !in 22..12000 || ExportRaster.beyondRaw(width,height) ||
                !acceptsTail139(recipe,hasAes))return null
            val lut=if(recipe.color.source==ColorSource.CUBE)
                (cubes?:return null).resolve(recipe.color,checkpoint) else null
            return RawPoint138(width,height,recipe.color,lut)
        }
    }

    /** Caller supplies readLinear138 for exactly this window, rechecks source/version before
     * showing the result, and owns the returned tile. No bitmap is retained by this object. */
    fun render(view:EditorRegionGeometry.Box,halo:Int,checkpoint:()->Unit,
               reader:(BasicAdjust)->EditorJpegOriginal.Tile):EditorJpegOriginal.Tile {
        checkpoint()
        val plan=EditorRegionGeometry.plan(width,height,1,view,halo)
        val box=plan.uprightHalo
        require(box.width.toLong()*box.height<=4L*1024*1024)
        val tile=reader(linear)
        val raw=tile.bitmap
        var out:Bitmap?=null
        var success=false
        try {
            checkpoint()
            require(tile.plan==plan && tile.fullWidth==width && tile.fullHeight==height &&
                !raw.isRecycled && raw.width==box.width && raw.height==box.height &&
                raw.config==Bitmap.Config.ARGB_8888 && !raw.hasAlpha() && raw.colorSpace?.isSrgb==true)
            if(lut139!=null)RawCube139.applyOwned(lut139,raw,checkpoint)
            val adjusted=ColorPipeline.baseTransformAt(display)(raw,box.l,box.t,width,height)
            out=adjusted
            checkpoint()
            val result=if(adjusted===raw)tile else tile.copy(bitmap=adjusted)
            success=true
            return result
        } finally {
            if((!success||out!==raw)&&!raw.isRecycled)tile.close()
            if(!success && out!=null && out!==raw && !out.isRecycled)out.recycle()
        }
    }
}
