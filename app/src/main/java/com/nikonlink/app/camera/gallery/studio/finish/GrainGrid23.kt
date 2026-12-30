package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import com.nikonlink.app.BuildConfig
import kotlin.math.abs
import kotlin.math.round

/** Debug trial only. Match the export lattice, keeping the raster's own sample centres. */
internal class GrainGrid23 private constructor(val width:Int,val height:Int) {
    companion object {
        // Explicit instrumentation opt-in, never persisted or read from a file.
        @Volatile var probe=false
        fun enabled(c:Context)=probe && BuildConfig.DEBUG && BuildConfig.NLINK_HTP14 &&
            c.packageName=="com.nikonlink.app.p12raw42051" && Build.MODEL=="TB324ZC" &&
            Build.VERSION.SDK_INT>=31 && Build.SOC_MODEL.equals("SM8850",true)

        fun eligible(r:FinishRecipe):Boolean = r.export.sizeMode==SizeMode.SOURCE &&
            !r.export.ultraHdr && r.color.finishing.grain>0f && !r.color.finishing.optical &&
            r.layout==LayoutLayer() && r.marks==MarksLayer() && r.photoCrop.isIdentity &&
            r.color.portrait==null && r.color.aes==null && r.color.staticBase==null &&
            r.automaticMasks.isEmpty() && r.photoLocal.optics.neutral &&
            r.photoLocal.repairs.isEmpty() && r.photoLocal.masks.all{it.kind==LocalMaskKind.LINEAR}

        fun select(input:FinishIo.Decoded,recipe:FinishRecipe,layer:Bitmap):GrainGrid23? {
            if(!eligible(recipe) || input.sourceUri?.scheme!="content" || input.editorOffline ||
                input.editorSourceSha==null || input.originalOrientation!=1 || input.limit!=1280 ||
                input.rawPreview!=null || input.editorRawInfo!=null || input.rawDeveloped) return null
            val name=input.photo.filename
            if(!name.endsWith(".jpg",true) && !name.endsWith(".jpeg",true))return null
            val src=input.bitmap
            if(src.config!=Bitmap.Config.ARGB_8888 || src.colorSpace?.isSrgb!=true ||
                (Build.VERSION.SDK_INT>=34 && src.hasGainmap()))return null
            if(maxOf(src.width,src.height)!=1280)return null
            return forRaster(input.sourceWidth,input.sourceHeight,layer.width,layer.height,
                recipe.color.finishing.grainSize)
        }

        fun forRaster(sw:Int,sh:Int,w:Int,h:Int,size:Float):GrainGrid23? {
            val source=maxOf(sw,sh)
            val proxy=maxOf(w,h)
            if(size !in 0f..100f || source !in 2561..8256 || minOf(sw,sh)<32 ||
                (proxy!=1280 && proxy!=720) || minOf(w,h)<32)return null
            // The draft has a second rounding step (1280 -> 720).
            val tolerance=if(proxy==1280).50001 else .78126
            if(abs(w-sw.toDouble()*proxy/source)>tolerance ||
                abs(h-sh.toDouble()*proxy/source)>tolerance)return null
            val cells=(1600/(1+size/20)).toInt()
            fun count(n:Int,m:Int)=round(cells*n.toDouble()/m).toInt().coerceAtLeast(4)
            val gw=count(sw,source)
            val gh=count(sh,source)
            if(gw==count(w,proxy) && gh==count(h,proxy))return null
            return GrainGrid23(gw,gh)
        }
    }
}
