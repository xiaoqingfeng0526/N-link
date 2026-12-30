package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.os.Build
import com.nikonlink.app.BuildConfig
import java.io.File
import kotlin.math.roundToInt

/** Isolated final sampling experiment. No additional decoded raster or disk representation. */
internal object EditorFit18 {
    @Volatile var probe=false
    fun enabled(c:Context)=BuildConfig.DEBUG && BuildConfig.NLINK_HTP14 &&
        c.packageName=="com.nikonlink.app.p12raw42051" && Build.MODEL=="TB324ZC" &&
        Build.VERSION.SDK_INT>=31 && Build.SOC_MODEL.equals("SM8850",true) &&
        (probe || File(c.cacheDir,"grid18-fit").isFile)

    fun mapping(d:FinishIo.Decoded):Pair<Float,Float>? {
        val b=d.bitmap
        if(d.editorOffline || d.editorSourceSha==null || d.rawPreview!=null || d.rawDeveloped ||
            d.limit!=1280 || d.sourceDescription.isNotEmpty() || d.originalOrientation!=1 ||
            d.photo.filename.substringAfterLast('.', "").lowercase() !in setOf("jpg","jpeg"))return null
        val w=d.sourceWidth
        val h=d.sourceHeight
        var n=1
        while(maxOf(w,h)/(n*2)>=1280)n*=2
        if(!EditorGrid18.geometry(w,h,w/n,h/n,d.originalOrientation) ||
            b.hasAlpha() || b.colorSpace?.isSrgb!=true || (Build.VERSION.SDK_INT>=34 && b.hasGainmap()))return null
        return uv(w,h,b.width,b.height)
    }

    fun uv(w:Int,h:Int,x:Int,y:Int):Pair<Float,Float>? {
        if(minOf(w,h,x,y)<=0 || maxOf(x,y)!=1280)return null
        val s=1280.0/maxOf(w,h)
        if(x!=(w*s).roundToInt() || y!=(h*s).roundToInt())return null
        val sx=(w*s/x).toFloat()
        val sy=(h*s/y).toFloat()
        if(sx==1f && sy==1f)return null
        return sx to sy
    }
}
