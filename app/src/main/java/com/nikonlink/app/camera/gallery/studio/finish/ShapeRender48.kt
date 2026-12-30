package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.graphics.Bitmap
import com.nikonlink.portrait.api.Outcome
import com.nikonlink.portrait.api.RectPx
import org.nlink.portrait.OrtOps
import java.io.FileNotFoundException
import java.io.IOException

internal object ShapeRender48 {
    fun validate(r:FinishRecipe):String {
        val record=requireNotNull(r.color.reshape)
        require(!ReshapeHistory48.decode(record).blocked){"多人塑形与美体需逐张选择，不能同步选区"}
        if(r.color.skinGuard?.active==true)SkinProtection.reason(r)?.let { throw IllegalArgumentException(it) }
        require(ReshapeJpeg31.acceptsColor54(r.color,r.export.sizeMode) &&
            (r.color.portrait?.nativeTexture!=true || ReshapeJpeg31.acceptsNative54(r)) &&
            ReshapeBitmap24.acceptsLocal(r.photoLocal) &&
            r.photoCrop.isIdentity && r.automaticMasks.isEmpty() &&
            r.layout==LayoutLayer() && r.marks==MarksLayer() && !r.export.ultraHdr){
            "塑形可配合普通 SDR JPEG 精修、摄影 LUT 和智能底色。肤色保护需搭配摄影 LUT 或智能底色。原尺度磨皮须选原图尺寸。请关闭其他调色、裁剪、空间细节及版式。"
        }
        return record
    }

    fun preflight(context:Context,r:FinishRecipe) {
        val value=validate(r)
        val detectorRoot=PortraitHost.root(context)
        try { OrtOps.verify(detectorRoot,org.nlink.portrait.YuNet185.preferred(detectorRoot)) }
        catch(_:FileNotFoundException){throw PortraitHost.Unavailable(Outcome.MODEL_MISSING,"请导入 face_detection_yunet_2026may.onnx 或 yunet_2023mar.onnx")}
        catch(_:IOException){throw PortraitHost.Unavailable(Outcome.MODEL_CORRUPT,"请重新导入 "+org.nlink.portrait.YuNet185.preferred(detectorRoot)+".onnx")}
        if(ReshapeHistory48.needsPerson(value)){
            val state=MaskModels.state(context,MaskModel.PERSON,true)
            if(state!=ModelState.INSTALLED)throw PortraitHost.Unavailable(
                if(state==ModelState.CORRUPT)Outcome.MODEL_CORRUPT else Outcome.MODEL_MISSING,
                "美体需在 AI 模型管理中安装人物模型后重试")
        }
    }

    fun mesh(context:Context,d:FinishIo.Decoded,r:FinishRecipe,check:()->Unit):Reshape24.Mesh {
        require(!d.editorOffline && d.rawPreview==null && !d.rawDeveloped && d.editorRawInfo==null &&
            d.photo.filename.substringAfterLast('.').lowercase() in setOf("jpg","jpeg")){"请使用本地 SDR JPEG 原片"}
        preflight(context,r)
        val sha=d.editorSourceSha?:PortraitHost.digest(context,requireNotNull(d.sourceUri),check)
        return ReshapeBitmap24.resolve(context,d.bitmap,requireNotNull(r.color.reshape),sha,check)
    }

    fun apply(b:Bitmap,mesh:Reshape24.Mesh,session:PortraitHost.Session?,r:FinishRecipe,check:()->Unit):Bitmap {
        validate(r)
        require((r.color.portrait?.active==true)==(session!=null)){"塑形精修会话不匹配"}
        val grade=ColorPipeline.baseTransformAt(r.color)
        val posed=session?.render(b,session.frame.bounds,requireNotNull(r.color.portrait),check)?:b
        return try {
            // Evaluate masks on the original grid. The same inverse map samples the
            // complete composite once, including fractional coverage at its edges.
            check()
            val graded=grade(posed,0,0,b.width,b.height)
            try {
                val masked=LocalDevelop.mask(graded,posed,r.photoLocal.masks)
                try { ReshapeBitmap24.apply(masked,mesh,check) }
                finally { if(masked!==graded)masked.recycle() }
            } finally { if(graded!==posed)graded.recycle() }
        } finally { if(posed!==b)posed.recycle() }
    }

    // The input rows are still in the full, upright source coordinate system.
    fun stripes(session:PortraitHost.Session?,r:FinishRecipe,w:Int,h:Int,check:()->Unit)=
        stripes(session,r,w,h,null,check)

    fun stripes(session:PortraitHost.Session?,r:FinishRecipe,w:Int,h:Int,native:OriginalPortrait.Band?,check:()->Unit):(IntArray,Int,Int)->Unit {
        validate(r)
        val layer=r.color.portrait?.takeIf{it.active}
        require((layer?.nativeTexture==true)==(native!=null) &&
            (layer!=null && !layer.nativeTexture)==(session!=null)){"塑形精修会话或原尺度图带不匹配"}
        if(session!=null)require(session.frame.width==w && session.frame.height==h){"塑形与精修坐标不一致"}
        // Prepare the verified table and Aes coefficients once per output, never per stripe.
        val grade=ColorPipeline.baseTransformAt(r.color)
        val masks=r.photoLocal.masks.takeIf{list->list.any{it.affectsPixels}}?.let{LocalDevelop.maskRows(it,w,h)}
        return { pixels,top,rows ->
            check()
            require(top>=0 && rows>0 && top<=h-rows && pixels.size.toLong()==w.toLong()*rows)
            val src=Bitmap.createBitmap(pixels,w,rows,Bitmap.Config.ARGB_8888)
            try {
                val result=native?.render(src,top,requireNotNull(layer).strength,check)
                    ?:session?.render(src,RectPx(0,top,w,rows),requireNotNull(layer),check)?:src
                try {
                    val graded=grade(result,0,top,w,h)
                    try {
                        check()
                        if(graded!==src || native!=null)graded.getPixels(pixels,0,w,0,0,w,rows)
                        masks?.invoke(pixels,result,top)
                        check()
                    } finally { if(graded!==result)graded.recycle() }
                } finally { if(result!==src)result.recycle() }
            } finally { src.recycle() }
        }
    }
}
