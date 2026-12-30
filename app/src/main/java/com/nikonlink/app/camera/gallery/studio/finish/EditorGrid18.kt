package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import com.nikonlink.app.BuildConfig
import com.nikonlink.app.camera.gallery.PhotoOrientation
import java.io.File

/** One gallery-open call only. Neither the original proxy nor an analysis source is replaced. */
internal class EditorGrid18 {
    var fromCache=false
    var display:Bitmap?=null
        private set
    fun discard(){ display?.recycle();display=null }
    class Reject:Exception()

    fun restore(record:FinishIo.Decoded,withDisplay:Boolean=true):FinishIo.Decoded {
        val src=record.bitmap
        val o=record.originalOrientation
        val w=if(o>=5)record.sourceHeight else record.sourceWidth
        val h=if(o>=5)record.sourceWidth else record.sourceHeight
        check(record.limit==EDGE && record.sourceDescription==ID && record.rawPreview==null &&
            record.editorRawInfo==null && !record.rawDeveloped && compatible(src,w,h,o))
        val scale=EDGE.toFloat()/maxOf(src.width,src.height)
        val prior=PhotoOrientation.apply(src,o,scale)
        try {
            check(prior!==src && maxOf(prior.width,prior.height)==EDGE)
            if(!withDisplay)return record.copy(bitmap=prior,sourceDescription="")
            val shown=PhotoOrientation.alignedPreview(src,o,scale)
            if(shown===src || shown.width!=prior.width || shown.height!=prior.height){
                if(shown!==src)shown.recycle()
                throw Reject()
            }
            display=shown
            return record.copy(bitmap=prior,sourceDescription="")
        }catch(t:Throwable){prior.recycle();throw t}
    }

    companion object {
        @Volatile var probe=false
        const val EDGE=1280
        const val ID="jpeg-grid18-v1-unrotated-1280"
        fun enabled(c:Context)=BuildConfig.DEBUG && BuildConfig.NLINK_HTP14 &&
            c.packageName=="com.nikonlink.app.p12raw42051" && Build.MODEL=="TB324ZC" &&
            Build.VERSION.SDK_INT>=31 && Build.SOC_MODEL.equals("SM8850",true) &&
            (probe || File(c.cacheDir,"grid18").isFile)

        // Matches the three tested SDR recipes. Do not cross a model, local analysis or geometry boundary.
        fun eligible(r:FinishRecipe)=r.photoCrop.isIdentity && r.layout==LayoutLayer() &&
            r.marks==MarksLayer() && !r.export.ultraHdr && r.color.portrait==null && r.color.reshape==null && r.color.skinGuard==null &&
            r.color.aes==null && r.color.staticBase==null && r.photoLocal.optics.neutral &&
            r.automaticMasks.isEmpty() && r.photoLocal.repairs.isEmpty() && r.photoLocal.masks.all{it.kind==LocalMaskKind.LINEAR}

        // Conservative first experiment: exact integer subsampling and original orientation only.
        fun geometry(w:Int,h:Int,rw:Int,rh:Int,o:Int):Boolean {
            if(w !in 1..65535 || h !in 1..65535 || o!=1)return false
            var n=1
            while(maxOf(w,h)/(2*n)>=EDGE)n*=2
            return w%n==0 && h%n==0 && rw==w/n && rh==h/n && minOf(rw,rh)>=32 &&
                maxOf(rw,rh) in (EDGE+1) until EDGE*2
        }
        fun compatible(b:Bitmap,w:Int,h:Int,o:Int)=geometry(w,h,b.width,b.height,o) &&
            !b.hasAlpha() && b.config==Bitmap.Config.ARGB_8888 && b.colorSpace?.isSrgb==true &&
            (Build.VERSION.SDK_INT<34 || !b.hasGainmap())
    }
}
